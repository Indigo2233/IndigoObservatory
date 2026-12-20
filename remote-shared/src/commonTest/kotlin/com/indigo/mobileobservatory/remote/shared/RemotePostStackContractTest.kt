package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemotePostStackContractTest {
    @Test
    fun browserWithoutSlotIsExplicitlyUnsupported() {
        assertEquals(
            RemotePostStackBlock.PLATFORM_UNSUPPORTED,
            remotePostStackBlock(
                slotAvailable = false,
                connected = true,
                canControl = true,
                sourceFileId = "f-1"
            )
        )
    }

    @Test
    fun hostSourceRequiresConnectionBeforeControl() {
        assertEquals(
            RemotePostStackBlock.DISCONNECTED,
            remotePostStackBlock(
                slotAvailable = true,
                connected = false,
                canControl = false,
                sourceFileId = "f-1"
            )
        )
        assertEquals(
            RemotePostStackBlock.CONTROL_REQUIRED,
            remotePostStackBlock(
                slotAvailable = true,
                connected = true,
                canControl = false,
                sourceFileId = "f-1"
            )
        )
    }

    @Test
    fun localPostStackRemainsAvailableToAViewerWithASlot() {
        assertNull(
            remotePostStackBlock(
                slotAvailable = true,
                connected = false,
                canControl = false,
                sourceFileId = null
            )
        )
    }

    @Test
    fun blankSourceIdCannotReadHostFiles() {
        assertNull(
            remotePostStackBlock(
                slotAvailable = true,
                connected = true,
                canControl = true,
                sourceFileId = "   "
            )
        )
    }

    @Test
    fun controllingClientWithHostSourceIsAdmitted() {
        assertNull(
            remotePostStackBlock(
                slotAvailable = true,
                connected = true,
                canControl = true,
                sourceFileId = "f-1"
            )
        )
    }
}
