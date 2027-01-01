package com.indigo.mobileobservatory.accessories.focuser

import android.content.Context
import android.hardware.usb.UsbDevice
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.indigo.mobileobservatory.accessories.oasis.OasisFocuserProtocol
import com.indigo.mobileobservatory.accessories.oasis.OasisHidMessage
import com.indigo.mobileobservatory.accessories.oasis.OasisHidPort
import com.indigo.mobileobservatory.accessories.oasis.OasisHidProtocol
import java.io.InterruptedIOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FocuserStopPreemptionTest {
    @Test fun efucoserPollDoesNotCountDequeuedStopsAsFailures() = exerciseSerial(gemini = false)
    @Test fun geminiPollDoesNotCountDequeuedStopsAsFailures() = exerciseSerial(gemini = true)

    private fun exerciseSerial(gemini: Boolean) = runTest {
        val controller = if (gemini) GeminiEafSerialFocuserController(backgroundScope)
            else EFucoserSerialFocuserController(backgroundScope)
        val lastError = when (controller) {
            is GeminiEafSerialFocuserController -> controller.lastError
            is EFucoserSerialFocuserController -> controller.lastError
            else -> error("unexpected serial controller")
        }
        val poll = if (gemini) ":01#" else "G#"
        val stop = if (gemini) ":27#" else "S#"
        val writes = mutableListOf<String>()
        var drained = 0
        var fail = false
        val port = Proxy.newProxyInstance(
            UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java)
        ) { _, method, args ->
            when (method.name) {
                "write" -> {
                    writes += (args!![0] as ByteArray).toString(Charsets.US_ASCII)
                    null
                }
                "read" -> {
                    if (writes.last() == stop) {
                        if (gemini) 0 else {
                            val reply = "OK#".toByteArray()
                            reply.copyInto(args!![0] as ByteArray)
                            reply.size
                        }
                    } else {
                        assertEquals(poll, writes.last())
                        if (fail) throw InterruptedIOException("transport timeout")
                        controller.halt()
                        0
                    }
                }
                "purgeHwBuffers" -> {
                    // Re-enter the same monitor on the test thread so the writer
                    // deterministically dequeues STOP before the poll's catch.
                    testScheduler.runCurrent()
                    if (writes.last() == stop) drained++
                    null
                }
                else -> null
            }
        } as UsbSerialPort
        // Bypass Android USB setup only. Use the real poll loop, queue and wire commands.
        val link = controller.javaClass.getDeclaredField("link").apply { isAccessible = true }
            .get(controller) as FocuserConnection
        assertTrue(link.open(1) {
            controller.javaClass.getDeclaredField("serialPort").apply {
                isAccessible = true
                set(controller, port)
            }
            true
        })
        controller.halt()
        runCurrent()
        assertEquals(listOf(stop), writes) // No status write in front of an already queued STOP.
        repeat(5) {
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(it + 1, drained)
            assertEquals(listOf(poll, stop), writes.takeLast(2))
            assertNull(lastError.value)
            assertTrue(controller.isConnected.value)
        }

        fail = true
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals("transport timeout", lastError.value)
        assertFalse(controller.isConnected.value)
    }

    @Test fun oasisPollAndSettingsReleaseTransportBeforeRetryingAndReconcileConfig() = runTest {
        val usb = FakeHid()
        val controller = OasisHidFocuserController(usb, backgroundScope)
        assertNotNull(controller.connect(1, { true }) { true })
        runCurrent()

        usb.interrupt = { controller.halt() }
        repeat(5) {
            advanceTimeBy(500)
            runCurrent()
            assertTrue(controller.isConnected.value)
            assertEquals(it + 1, usb.stops)
        }
        controller.setMaxStep(12_345)
        runCurrent()
        assertEquals(6, usb.stops)
        assertEquals(10_000, controller.eafInfo.value?.maxStep)
        usb.interrupt = null
        advanceTimeBy(500)
        runCurrent()
        assertEquals(12_345, controller.eafInfo.value?.maxStep)
        assertEquals(1, usb.configWrites)
        assertEquals(List(6) { 100 }, usb.stopLatencyMs)

        usb.silent = true
        advanceTimeBy(1_500)
        runCurrent()
        assertFalse(controller.isConnected.value)
    }

    private class FakeHid : OasisHidPort {
        var interrupt: (() -> Unit)? = null
        var silent = false
        var configWrites = 0
        var stops = 0
        private var maxStep = 10_000
        private var simulatedMs = 0
        val stopLatencyMs = mutableListOf<Int>()

        override fun open(context: Context, device: UsbDevice) = error("No hardware")
        override fun close() = Unit

        // Each HID timeout costs 100 ms. A pending STOP must cut the ten-attempt
        // exchange short, even when a local configuration write already landed.
        private fun stall(current: () -> Boolean): Boolean {
            val stop = interrupt ?: return false
            assertTrue(current())
            stop()
            repeat(10) {
                simulatedMs += 100
                if (!current()) return true
            }
            return true
        }

        override fun query(command: Int, payload: ByteArray, current: () -> Boolean): OasisHidMessage? {
            if (silent || stall(current)) return null
            val reply = ByteArray(40)
            if (command == OasisFocuserProtocol.commandGetConfigRose) OasisHidProtocol.int32(maxStep).copyInto(reply, 4)
            return OasisHidMessage(command, reply)
        }

        override fun command(
            command: Int,
            payload: ByteArray,
            current: () -> Boolean,
            onUnconfirmedWrite: (() -> Unit)?
        ): Boolean {
            assertTrue(current())
            when (command) {
                OasisFocuserProtocol.commandStop -> {
                    stops++
                    stopLatencyMs += simulatedMs
                    simulatedMs = 0
                }
                OasisFocuserProtocol.commandSetConfigRose -> {
                    configWrites++
                    maxStep = requireNotNull(OasisHidProtocol.int32(payload, 4))
                    return !stall(current)
                }
                else -> error("Unexpected command $command")
            }
            return true
        }
    }
}
