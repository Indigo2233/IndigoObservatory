package com.indigo.mobileobservatory.accessories.focuser

import android.content.Context
import android.hardware.usb.UsbDevice
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafPort
import com.indigo.mobileobservatory.accessories.zwo.ZwoEafProtocol
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ZwoEafFocuserTest {
    @Test
    fun stopAndLeaseLossNeverRequireAnotherReadAndUseOnlyThisConnectionsSettings() = runTest {
        val usb = FakePort()
        val adapter = ZwoEafFocuserController(usb, backgroundScope)
        assertTrue(adapter.connect(1, { true }) { true })
        runCurrent()
        adapter.moveTo(40_000, RemoteFocuserGrant(3) { true })
        runCurrent()
        assertTrue(adapter.isMoving.value)
        val reads = usb.queries
        usb.available = false
        usb.failNextStop = true
        adapter.releaseRemoteMotion(2)
        runCurrent()
        assertEquals(1, usb.writes.size)
        adapter.releaseRemoteMotion(3)
        runCurrent()
        adapter.halt()
        runCurrent()
        assertEquals(reads, usb.queries)
        assertEquals(listOf(1, 0, 0, 0), usb.writes.map { it[4].toInt() })
        usb.writes.drop(1).forEach { assertArrayEquals(usb.expectedStop(), it) }
        assertTrue(adapter.isMoving.value)

        usb.available = true
        usb.status[5] = 11
        val old = adapter.connectionId
        adapter.close()
        assertTrue(adapter.connect(1, { true }) { true })
        adapter.halt(old)
        adapter.halt()
        runCurrent()
        assertEquals(5, usb.writes.size)
        assertArrayEquals(usb.expectedStop(), usb.writes.last())
    }

    @Test
    fun unrelatedLeaseCleanupCannotCancelAnotherOwnersPreflight() = runTest {
        val usb = FakePort()
        val adapter = ZwoEafFocuserController(usb, backgroundScope)
        assertTrue(adapter.connect(1, { true }) { true })
        runCurrent()
        usb.duringQuery = { adapter.releaseRemoteMotion(2) }
        adapter.moveTo(40_000, RemoteFocuserGrant(3) { true })
        runCurrent()
        assertEquals(listOf(1), usb.writes.map { it[4].toInt() })
        assertTrue(adapter.isMoving.value)
    }

    @Test
    fun stopPreemptsAnInFlightPollAndSkippedPollDoesNotCountAsAnIoFailure() = runTest {
        val usb = FakePort()
        val adapter = ZwoEafFocuserController(usb, backgroundScope)
        assertTrue(adapter.connect(1, { true }) { true })
        runCurrent()
        repeat(5) {
            usb.duringQuery = { current ->
                assertTrue(current())
                adapter.halt()
                assertFalse(current())
            }
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertTrue(adapter.isConnected.value)
        assertEquals(5, usb.writes.size)
        usb.writes.forEach { assertArrayEquals(usb.expectedStop(), it) }
    }

    @Test
    fun explicitHaltStillWritesWhenLastReportHadHandControl() = runTest {
        val usb = FakePort().apply { status[13] = 5 }
        val adapter = ZwoEafFocuserController(usb, backgroundScope)
        assertTrue(adapter.connect(1, { true }) { true })
        runCurrent()
        usb.available = false
        adapter.halt()
        runCurrent()
        assertArrayEquals(usb.expectedStop(), usb.writes.single())
    }

    private class FakePort : ZwoEafPort {
        var status = byteArrayOf(
            1, 126, 90, 3, 0, 7, 0, 0, 155.toByte(), 149.toByte(), 0, 128.toByte(), 82, 1, 234.toByte(), 96
        )
        var available = true
        var queries = 0
        var failNextStop = false
        val writes = mutableListOf<ByteArray>()
        var duringQuery: (() -> Boolean) -> Unit = {}

        fun expectedStop() = ZwoEafProtocol.stopCommand(requireNotNull(ZwoEafProtocol.parseStatus(status)))

        override fun open(context: Context, device: UsbDevice) = error("Never open hardware from tests")
        override fun close() = Unit
        override fun query(selector: Int, current: () -> Boolean): ByteArray? {
            queries++
            duringQuery(current)
            if (!available || !current()) return null
            return when (selector) {
                ZwoEafProtocol.selectorIdentity -> byteArrayOf(1, 126, 90, 4, 3, 3, 6, 0, 69, 65, 70, 78, 0, 0, 0, 0)
                ZwoEafProtocol.selectorSerial -> byteArrayOf(1, 126, 90, 12, 1, 2, 3, 4, 5, 6, 7, 8, 0, 0, 0, 0)
                ZwoEafProtocol.selectorStatus -> status
                else -> error("Unknown report")
            }
        }

        override fun command(report: ByteArray, description: String, current: () -> Boolean): Boolean {
            if (!current()) return false
            writes += report
            if (report[4].toInt() == 0 && failNextStop) {
                failNextStop = false
                return false
            }
            return true
        }
    }
}
