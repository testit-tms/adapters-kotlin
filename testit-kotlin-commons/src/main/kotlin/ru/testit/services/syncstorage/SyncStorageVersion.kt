package ru.testit.services.syncstorage

/** Parsed Sync Storage release tag: `vMAJOR.MINOR.PATCH` or `…-tms-CHANNEL`. */
data class SyncStorageVersionConstraint(
    val major: Int,
    val minor: Int,
    val patch: Int,
    /** Empty = numeric-only channel (excludes `-tms-*` tags). */
    val tmsChannel: String,
    val raw: String,
)

object SyncStorageVersion {
    private val TAG = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-tms-([\d.]+))?$""")

    fun parse(tag: String): SyncStorageVersionConstraint {
        val trimmed = tag.trim()
        require(trimmed.isNotEmpty()) { "Sync Storage version is empty" }
        val match = TAG.matchEntire(trimmed)
            ?: throw IllegalArgumentException("Unsupported Sync Storage version: $trimmed")
        val raw = if (trimmed.startsWith("v")) trimmed else "v$trimmed"
        return SyncStorageVersionConstraint(
            major = match.groupValues[1].toInt(),
            minor = match.groupValues[2].toInt(),
            patch = match.groupValues[3].toInt(),
            tmsChannel = match.groupValues[4],
            raw = raw,
        )
    }

    fun normalizedTag(v: SyncStorageVersionConstraint): String {
        val base = "v${v.major}.${v.minor}.${v.patch}"
        return if (v.tmsChannel.isEmpty()) base else "$base-tms-${v.tmsChannel}"
    }

    fun matchesChannel(a: SyncStorageVersionConstraint, b: SyncStorageVersionConstraint): Boolean =
        a.tmsChannel == b.tmsChannel

    fun sameMinorLine(a: SyncStorageVersionConstraint, b: SyncStorageVersionConstraint): Boolean =
        a.major == b.major && a.minor == b.minor

    fun compareSemver(a: SyncStorageVersionConstraint, b: SyncStorageVersionConstraint): Int {
        if (a.major != b.major) return a.major - b.major
        if (a.minor != b.minor) return a.minor - b.minor
        return a.patch - b.patch
    }
}
