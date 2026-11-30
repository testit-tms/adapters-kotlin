package ru.testit.services.syncstorage

import okhttp3.OkHttpClient
import okhttp3.Request
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit

/**
 * Resolves the newest Sync Storage patch on the floor's major.minor + channel.
 */
object SyncStorageReleaseResolver {
    private val logger = LoggerFactory.getLogger(SyncStorageReleaseResolver::class.java)
    private const val RELEASES_URL =
        "https://api.github.com/repos/testit-tms/sync-storage-public/releases?per_page=100"

    /** Newest matching tag, or the normalized floor on API/list failure. */
    fun resolveLatest(floorConstraint: String): String {
        val floor = SyncStorageVersion.parse(floorConstraint)
        return try {
            val tags = fetchReleaseTags()
            val selected = selectLatest(floor, tags)
            if (selected != null) {
                val channel = if (floor.tmsChannel.isEmpty()) "numeric" else "tms-${floor.tmsChannel}"
                logger.info(
                    "Sync Storage: resolved ${SyncStorageVersion.normalizedTag(floor)} → $selected (channel=$channel)"
                )
                selected
            } else {
                logger.warn(
                    "Sync Storage: no matching release for ${SyncStorageVersion.normalizedTag(floor)}, using floor"
                )
                SyncStorageVersion.normalizedTag(floor)
            }
        } catch (e: Exception) {
            logger.warn(
                "Sync Storage: failed to resolve latest for ${SyncStorageVersion.normalizedTag(floor)}, using floor: ${e.message}"
            )
            SyncStorageVersion.normalizedTag(floor)
        }
    }

    /** Pure selection for unit tests. */
    fun selectLatest(floor: SyncStorageVersionConstraint, tags: List<String>): String? {
        var best: SyncStorageVersionConstraint? = null
        for (tag in tags) {
            val candidate = try {
                SyncStorageVersion.parse(tag)
            } catch (_: Exception) {
                continue
            }
            if (!SyncStorageVersion.matchesChannel(floor, candidate)) continue
            if (!SyncStorageVersion.sameMinorLine(floor, candidate)) continue
            if (SyncStorageVersion.compareSemver(candidate, floor) < 0) continue
            if (best == null || SyncStorageVersion.compareSemver(candidate, best) > 0) {
                best = candidate
            }
        }
        return best?.let { SyncStorageVersion.normalizedTag(it) }
    }

    private fun fetchReleaseTags(): List<String> {
        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val requestBuilder = Request.Builder()
            .url(RELEASES_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "testit-adapter-kotlin")
        val token = System.getenv("GITHUB_TOKEN") ?: System.getenv("GH_TOKEN")
        if (!token.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }
        client.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("GitHub releases API HTTP ${response.code}")
            }
            return extractTagNames(body)
        }
    }

    internal fun extractTagNames(jsonBody: String): List<String> {
        val tags = mutableListOf<String>()
        val tagRegex = Regex(""""tag_name"\s*:\s*"([^"]+)"""")
        val draftRegex = Regex(""""draft"\s*:\s*(true|false)""")
        val prereleaseRegex = Regex(""""prerelease"\s*:\s*(true|false)""")
        // Split roughly by release objects; keep it tolerant of formatting.
        val chunks = jsonBody.split("""\{""").drop(1)
        for (chunk in chunks) {
            val tag = tagRegex.find(chunk)?.groupValues?.get(1) ?: continue
            val draft = draftRegex.find(chunk)?.groupValues?.get(1) == "true"
            val prerelease = prereleaseRegex.find(chunk)?.groupValues?.get(1) == "true"
            if (!draft && !prerelease) {
                tags.add(tag)
            }
        }
        return tags
    }
}
