package ru.testit.services.syncstorage

enum class SyncStoragePortAction {
    START_NEW,
    ATTACH,
    TRY_NEXT,
}

object SyncStoragePortPolicy {
    const val DEFAULT_PORT = 49152
    const val DEFAULT_PORT_MAX_BUMP = 10

    fun resolvePortAction(
        healthOk: Boolean,
        runningTestRunId: String?,
        myTestRunId: String,
        allowForeignAttach: Boolean = false,
    ): SyncStoragePortAction {
        if (!healthOk) return SyncStoragePortAction.START_NEW
        if (runningTestRunId.isNullOrEmpty()) return SyncStoragePortAction.ATTACH
        if (runningTestRunId == myTestRunId) return SyncStoragePortAction.ATTACH
        if (allowForeignAttach) return SyncStoragePortAction.ATTACH
        return SyncStoragePortAction.TRY_NEXT
    }

    fun resolvePortMaxBump(environment: Map<String, String> = System.getenv()): Int {
        val raw = environment["SYNC_STORAGE_PORT_MAX_BUMP"]
            ?: environment["TMS_SYNC_STORAGE_PORT_MAX_BUMP"]
            ?: return DEFAULT_PORT_MAX_BUMP
        val value = raw.toIntOrNull()
        return if (value == null || value < 0) DEFAULT_PORT_MAX_BUMP else value
    }

    fun parsePreferredPort(raw: String?): Int {
        if (raw.isNullOrBlank() || raw.equals("null", ignoreCase = true)) {
            return DEFAULT_PORT
        }
        val value = raw.toIntOrNull()
        return if (value == null || value <= 0 || value > 65535) DEFAULT_PORT else value
    }
}
