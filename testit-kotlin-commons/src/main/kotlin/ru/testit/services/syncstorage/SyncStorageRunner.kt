package ru.testit.services.syncstorage

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.slf4j.LoggerFactory
import ru.testit.services.syncstorage.apis.CompletionApi
import ru.testit.services.syncstorage.apis.HealthApi
import ru.testit.services.syncstorage.apis.TestResultsApi
import ru.testit.services.syncstorage.apis.WorkersApi
import ru.testit.services.syncstorage.models.RegisterRequest
import ru.testit.services.syncstorage.models.SetWorkerStatusRequest
import ru.testit.services.syncstorage.models.TestResultCutApiModel
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Sync Storage lifecycle: port bump, keep-alive, wait-completion, resolve-latest.
 *
 * Final status is Work X / send-test-result — never `PUT /testResults/{id}`.
 */
class SyncStorageRunner(
    private var testRunId: String,
    port: String? = DEFAULT_PORT.toString(),
    private val baseUrl: String? = null,
    private val privateToken: String? = null,
    private val allowForeignAttach: Boolean = false,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    private val preferredPort: Int = SyncStoragePortPolicy.parsePreferredPort(port)
    var port: String = preferredPort.toString()
        private set

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private var healthApi: HealthApi = HealthApi(basePath(), okHttpClient)
    private var workersApi: WorkersApi = WorkersApi(basePath(), okHttpClient)
    private var testResultsApi: TestResultsApi = TestResultsApi(basePath(), okHttpClient)

    private var process: Process? = null
    private var workerPid: String = "worker-${Thread.currentThread().id}-${System.currentTimeMillis()}"
    private var resolvedVersion: String? = null

    private var keepAliveExecutor: ScheduledExecutorService? = null
    private var keepAliveFuture: ScheduledFuture<*>? = null

    var isMaster: Boolean = false
        private set
    var isAlreadyInProgress: Boolean = false
    var isRunning: Boolean = false
        private set
    var isExternal: Boolean = false
        private set

    /**
     * Start or attach. Foreign testRunId / bind-register race → port+1 .. +maxBump.
     */
    fun start(): Boolean {
        try {
            if (isRunning) {
                logger.info("SyncStorage already running")
                return true
            }

            val maxBump = SyncStoragePortPolicy.resolvePortMaxBump()
            for (offset in 0..maxBump) {
                val candidate = preferredPort + offset
                rebind(candidate)

                val healthOk = isHealthy()
                val runningId = if (healthOk) fetchHealthTestRunId() else null
                val action = SyncStoragePortPolicy.resolvePortAction(
                    healthOk = healthOk,
                    runningTestRunId = runningId,
                    myTestRunId = testRunId,
                    allowForeignAttach = allowForeignAttach,
                )

                if (action == SyncStoragePortAction.TRY_NEXT) {
                    logger.info(
                        "Port $candidate busy with testRunId=${runningId ?: "?"}; trying ${candidate + 1}"
                    )
                    continue
                }

                if (candidate != preferredPort) {
                    logger.info("syncStoragePort effective=$port (preferred=$preferredPort)")
                }

                if (action == SyncStoragePortAction.ATTACH) {
                    if (!runningId.isNullOrEmpty() && runningId != testRunId) {
                        logger.warn(
                            "Attaching to sync-storage on port $port with foreign " +
                                "testRunId=$runningId (mine=$testRunId)"
                        )
                    } else if (runningId == null) {
                        logger.warn(
                            "Existing sync-storage on port $port does not report testRunId in /health; " +
                                "compatibility cannot be verified. Current testRunId: $testRunId"
                        )
                    }
                    isExternal = true
                    if (tryRegister()) {
                        isRunning = true
                        return true
                    }
                    isExternal = false
                    logger.info(
                        "Attach/register failed on port $candidate (race or incompatible); trying next"
                    )
                    continue
                }

                if (tryStartOwnedProcess()) {
                    isExternal = false
                    if (tryRegister()) {
                        isRunning = true
                        return true
                    }
                    cleanupFailedSpawn()
                    logger.info(
                        "Could not claim port $candidate for testRunId=$testRunId; trying next"
                    )
                    continue
                }

                cleanupFailedSpawn()

                if (allowForeignAttach && isHealthy()) {
                    val foreignId = fetchHealthTestRunId()
                    logger.warn(
                        "Start race on port $candidate (health.testRunId=${foreignId ?: "?"}); " +
                            "attaching (allowForeignAttach)"
                    )
                    isExternal = true
                    if (tryRegister()) {
                        isRunning = true
                        return true
                    }
                    isExternal = false
                }

                logger.info("Could not start sync-storage on port $candidate; trying next")
            }

            logger.warn(
                "No free sync-storage port in $preferredPort..${preferredPort + maxBump} for testRunId $testRunId"
            )
            return false
        } catch (e: Exception) {
            logger.error("Error starting SyncStorage: ${e.message}", e)
            cleanupFailedSpawn()
            return false
        }
    }

    fun setWorkerStatus(status: String) {
        if (!isRunning) return
        try {
            workersApi.setWorkerStatusPost(
                SetWorkerStatusRequest(
                    pid = workerPid,
                    status = status,
                    testRunId = testRunId,
                )
            )
            logger.debug("Set worker status to $status")
            when (status) {
                "completed" -> stopKeepAlive()
                "in_progress" -> startKeepAlive()
            }
        } catch (e: Exception) {
            logger.warn("Error setting worker status: ${e.message}")
        }
    }

    fun sendInProgressTestResult(model: TestResultCutApiModel): Boolean {
        if (!isMaster) {
            logger.debug("Not master, skipping sendInProgressTestResult")
            return false
        }
        if (isAlreadyInProgress) {
            logger.debug("Already in progress, skipping duplicate send")
            return false
        }

        return try {
            testResultsApi.inProgressTestResultPost(testRunId, model)
            isAlreadyInProgress = true
            true
        } catch (e: Exception) {
            logger.warn("Error sending in-progress test result: ${e.message}")
            false
        }
    }

    fun updateTestRunId(newTestRunId: String) {
        this.testRunId = newTestRunId
    }

    /**
     * Master waits for Work X; then destroys owned child. Call once from project teardown.
     * External/CI SS and Mode 2 (`allowForeignAttach`): no wait — CI curl owns it.
     */
    fun completeProcessing() {
        stopKeepAlive()
        if (!isRunning) return
        if (isExternal || allowForeignAttach || !isMaster) {
            isRunning = false
            if (!isExternal && allowForeignAttach) {
                destroyOwnedProcess()
            }
            return
        }
        waitCompletion()
        isRunning = false
        isAlreadyInProgress = false
        destroyOwnedProcess()
    }

    fun stop() {
        stopKeepAlive()
        isRunning = false
        isAlreadyInProgress = false
        isMaster = false
        destroyOwnedProcess()
        okHttpClient.dispatcher.executorService.shutdown()
        okHttpClient.connectionPool.evictAll()
    }

    private fun rebind(candidatePort: Int) {
        port = candidatePort.toString()
        val base = basePath()
        healthApi = HealthApi(base, okHttpClient)
        workersApi = WorkersApi(base, okHttpClient)
        testResultsApi = TestResultsApi(base, okHttpClient)
    }

    private fun basePath(): String = "http://localhost:$port"

    private fun tryRegister(): Boolean {
        return try {
            val request = RegisterRequest(
                pid = workerPid,
                testRunId = testRunId,
                baseUrl = baseUrl,
                privateToken = privateToken,
            )
            val response = workersApi.registerPost(request)
            isMaster = response.isMaster ?: false
            logger.info("Worker registered (pid=$workerPid, master=$isMaster)")
            startKeepAlive()
            true
        } catch (e: Exception) {
            logger.warn("Error registering worker: ${e.message}")
            false
        }
    }

    private fun tryStartOwnedProcess(): Boolean {
        return try {
            val executablePath = prepareExecutable()
            val command = buildCommand(executablePath)
            logger.info("Starting SyncStorage: ${command.joinToString(" ")}")

            val processBuilder = ProcessBuilder(command)
                .directory(File(executablePath).parentFile)
                .redirectErrorStream(true)

            process = processBuilder.start()
            // Drain stdout so the process is not blocked on unread logs.
            Thread({
                try {
                    process?.inputStream?.bufferedReader()?.forEachLine { }
                } catch (_: Exception) {
                }
            }, "sync-storage-output-reader").apply { isDaemon = true }.start()

            if (!waitForStartup()) {
                logger.error("SyncStorage did not start within ${STARTUP_TIMEOUT_SECONDS}s")
                return false
            }

            val runningId = fetchHealthTestRunId()
            if (!runningId.isNullOrEmpty() && runningId != testRunId) {
                logger.info(
                    "Port $port became sync-storage for other testRunId=$runningId after start race"
                )
                return false
            }

            Thread.sleep(2000)
            true
        } catch (e: Exception) {
            logger.warn("Sync storage local process start failed: ${e.message}")
            false
        }
    }

    private fun cleanupFailedSpawn() {
        stopKeepAlive()
        destroyOwnedProcess()
        isRunning = false
        isMaster = false
        isExternal = false
    }

    private fun destroyOwnedProcess() {
        if (isExternal) return
        val owned = process ?: return
        process = null
        try {
            owned.destroyForcibly()
            logger.info("SyncStorage process stopped")
        } catch (e: Exception) {
            logger.warn("Error stopping SyncStorage: ${e.message}")
        }
    }

    private fun waitCompletion() {
        try {
            val waitClient = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            CompletionApi(basePath(), waitClient).waitCompletionGet(testRunId)
            logger.info("wait-completion finished for testRunId=$testRunId")
        } catch (e: Exception) {
            logger.warn("wait-completion failed, trying force-completion: ${e.message}")
            try {
                val forceClient = OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .build()
                CompletionApi(basePath(), forceClient).forceCompletionGet(testRunId)
            } catch (forceError: Exception) {
                logger.warn("force-completion failed: ${forceError.message}")
            }
        }
    }

    private fun startKeepAlive() {
        stopKeepAlive()
        val executor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "sync-storage-keep-alive").apply { isDaemon = true }
        }
        keepAliveExecutor = executor
        keepAliveFuture = executor.scheduleAtFixedRate(
            { sendKeepAlive() },
            KEEP_ALIVE_INTERVAL_SECONDS,
            KEEP_ALIVE_INTERVAL_SECONDS,
            TimeUnit.SECONDS,
        )
    }

    private fun stopKeepAlive() {
        keepAliveFuture?.cancel(false)
        keepAliveFuture = null
        keepAliveExecutor?.shutdownNow()
        keepAliveExecutor = null
    }

    private fun sendKeepAlive() {
        if (workerPid.isEmpty() || testRunId.isEmpty()) return
        try {
            val body = """{"pid":"${jsonEscape(workerPid)}","testRunId":"${jsonEscape(testRunId)}"}"""
                .toRequestBody(JSON_MEDIA)
            val request = Request.Builder()
                .url("${basePath()}/keep_alive")
                .post(body)
                .build()
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> logger.trace("keep_alive accepted for pid=$workerPid")
                    response.code == 404 -> {
                        val errorBody = response.body?.string().orEmpty()
                        if (errorBody.contains("Worker not found")) {
                            logger.warn("keep_alive: worker not found (pid=$workerPid)")
                        } else {
                            logger.debug("keep_alive endpoint unavailable (HTTP 404, pid=$workerPid)")
                        }
                    }
                    else -> logger.debug("keep_alive failed: HTTP ${response.code} (pid=$workerPid)")
                }
            }
        } catch (e: Exception) {
            logger.debug("keep_alive failed for pid=$workerPid: ${e.message}")
        }
    }

    private fun buildCommand(executablePath: String): List<String> {
        val cmd = mutableListOf(executablePath)
        cmd.addAll(listOf("--testRunId", testRunId))
        cmd.addAll(listOf("--port", port))
        baseUrl?.let { cmd.addAll(listOf("--baseURL", it)) }
        privateToken?.let { cmd.addAll(listOf("--privateToken", it)) }
        return cmd
    }

    private fun waitForStartup(): Boolean {
        val deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_SECONDS * 1000L
        while (System.currentTimeMillis() < deadline) {
            if (isHealthy()) return true
            Thread.sleep(1000)
        }
        return false
    }

    private fun isHealthy(): Boolean {
        return try {
            healthApi.healthGet()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchHealthTestRunId(): String? {
        return try {
            val client = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder().url("${basePath()}/health").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                extractJsonStringField(response.body?.string().orEmpty(), "testRunId")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun prepareExecutable(): String {
        val version = resolvedVersion ?: SyncStorageReleaseResolver.resolveLatest(VERSION_FLOOR)
        resolvedVersion = version

        val fileName = getFileNameForPlatform(version)
        val cachesDir = Paths.get(System.getProperty("user.dir"), "build", ".caches")
        Files.createDirectories(cachesDir)
        val targetPath = cachesDir.resolve(fileName)

        if (Files.exists(targetPath)) {
            logger.info("Using cached SyncStorage binary: $targetPath")
            targetPath.toFile().setExecutable(true)
            return targetPath.toString()
        }

        val downloadUrl = "$SYNC_STORAGE_REPO_URL$version/$fileName"
        logger.info("Downloading SyncStorage from $downloadUrl")

        URL(downloadUrl).openStream().use { input ->
            Files.copy(input, targetPath, StandardCopyOption.REPLACE_EXISTING)
        }

        targetPath.toFile().setExecutable(true)
        logger.info("Downloaded SyncStorage binary to $targetPath")
        return targetPath.toString()
    }

    private fun getFileNameForPlatform(version: String): String {
        val osName = System.getProperty("os.name").lowercase()
        val osArch = System.getProperty("os.arch").lowercase()

        val osPart = when {
            "win" in osName -> "windows"
            "mac" in osName || "darwin" in osName -> "darwin"
            "linux" in osName -> "linux"
            else -> throw RuntimeException("Unsupported OS: $osName")
        }

        val archPart = when {
            "amd64" in osArch || "x86_64" in osArch -> "amd64"
            "aarch64" in osArch || "arm64" in osArch -> "arm64"
            else -> throw RuntimeException("Unsupported architecture: $osArch")
        }

        val name = "syncstorage-$version-${osPart}_$archPart"
        return if (osPart == "windows") "$name.exe" else name
    }

    companion object {
        /** Floor pin; resolve-latest raises patch on the same major.minor + channel. */
        const val VERSION_FLOOR = "v0.4.3-tms-6.0"

        /** Alias for CI grep / scripts that still look for SYNC_STORAGE_VERSION. */
        const val SYNC_STORAGE_VERSION = VERSION_FLOOR

        const val SYNC_STORAGE_REPO_URL =
            "https://github.com/testit-tms/sync-storage-public/releases/download/"
        const val DEFAULT_PORT = SyncStoragePortPolicy.DEFAULT_PORT
        const val STARTUP_TIMEOUT_SECONDS = 30
        private const val KEEP_ALIVE_INTERVAL_SECONDS = 25L
        private val JSON_MEDIA = "application/json".toMediaType()

        internal fun extractJsonStringField(json: String, field: String): String? {
            val key = "\"$field\""
            val keyIdx = json.indexOf(key)
            if (keyIdx < 0) return null
            val colon = json.indexOf(':', keyIdx + key.length)
            if (colon < 0) return null
            val startQuote = json.indexOf('"', colon + 1)
            if (startQuote < 0) return null
            val endQuote = json.indexOf('"', startQuote + 1)
            if (endQuote < 0) return null
            return json.substring(startQuote + 1, endQuote)
        }

        private fun jsonEscape(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}
