package ru.testit.services.syncstorage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncStorageVersionTest {

    @Test
    fun parseNumericAndChannel() {
        val numeric = SyncStorageVersion.parse("v0.4.3")
        assertEquals(0, numeric.major)
        assertEquals(4, numeric.minor)
        assertEquals(3, numeric.patch)
        assertEquals("", numeric.tmsChannel)
        assertEquals("v0.4.3", SyncStorageVersion.normalizedTag(numeric))

        val channel = SyncStorageVersion.parse("0.4.3-tms-6.0")
        assertEquals("6.0", channel.tmsChannel)
        assertEquals("v0.4.3-tms-6.0", SyncStorageVersion.normalizedTag(channel))
    }

    @Test
    fun selectLatestNumericChannel() {
        val floor = SyncStorageVersion.parse("v0.4.0")
        val selected = SyncStorageReleaseResolver.selectLatest(
            floor,
            listOf("v0.4.1", "v0.4.3", "v0.5.0", "v0.4.2-tms-6.0"),
        )
        assertEquals("v0.4.3", selected)
    }

    @Test
    fun selectLatestTmsChannel() {
        val floor = SyncStorageVersion.parse("v0.4.0-tms-6.0")
        val selected = SyncStorageReleaseResolver.selectLatest(
            floor,
            listOf("v0.4.3", "v0.4.1-tms-6.0", "v0.4.3-tms-6.0", "v0.4.2-tms-5.8"),
        )
        assertEquals("v0.4.3-tms-6.0", selected)
    }

    @Test
    fun selectLatestBelowFloorIgnored() {
        val floor = SyncStorageVersion.parse("v0.4.2")
        val selected = SyncStorageReleaseResolver.selectLatest(
            floor,
            listOf("v0.4.1", "v0.3.9"),
        )
        assertNull(selected)
    }
}
