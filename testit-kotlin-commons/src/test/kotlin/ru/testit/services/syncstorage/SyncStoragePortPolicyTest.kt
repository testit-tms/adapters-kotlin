package ru.testit.services.syncstorage

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncStoragePortPolicyTest {

    @Test
    fun resolvePortActionMatrix() {
        assertEquals(
            SyncStoragePortAction.START_NEW,
            SyncStoragePortPolicy.resolvePortAction(false, null, "a"),
        )
        assertEquals(
            SyncStoragePortAction.ATTACH,
            SyncStoragePortPolicy.resolvePortAction(true, null, "a"),
        )
        assertEquals(
            SyncStoragePortAction.ATTACH,
            SyncStoragePortPolicy.resolvePortAction(true, "a", "a"),
        )
        assertEquals(
            SyncStoragePortAction.TRY_NEXT,
            SyncStoragePortPolicy.resolvePortAction(true, "b", "a"),
        )
        assertEquals(
            SyncStoragePortAction.ATTACH,
            SyncStoragePortPolicy.resolvePortAction(true, "b", "a", allowForeignAttach = true),
        )
    }

    @Test
    fun parsePreferredPortAndMaxBump() {
        assertEquals(49152, SyncStoragePortPolicy.parsePreferredPort(null))
        assertEquals(49152, SyncStoragePortPolicy.parsePreferredPort("null"))
        assertEquals(50000, SyncStoragePortPolicy.parsePreferredPort("50000"))
        assertEquals(49152, SyncStoragePortPolicy.parsePreferredPort("bad"))

        assertEquals(10, SyncStoragePortPolicy.resolvePortMaxBump(emptyMap()))
        assertEquals(3, SyncStoragePortPolicy.resolvePortMaxBump(mapOf("SYNC_STORAGE_PORT_MAX_BUMP" to "3")))
        assertEquals(10, SyncStoragePortPolicy.resolvePortMaxBump(mapOf("SYNC_STORAGE_PORT_MAX_BUMP" to "-1")))
    }
}
