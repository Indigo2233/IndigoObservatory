package com.indigo.mobileobservatory.mount

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SkyWatcherMotorAdapterTest {
    @Test fun trackingReadsMotorStatusAndActualPeriodIncludingTrackingEnabledBeforeConnection() {
        val queue = motorReplies()
        var status = "=111\r"
        // 12,960,000 counts/revolution; timer 16 MHz; sidereal period from board geometry.
        val geometry = SkyWatcherAxisGeometry(12_960_000, 16_000_000, 16)
        var period = SkyWatcherEquatorialMath.rateCode(SkyWatcherEquatorialMath.SIDEREAL_ARCSEC_PER_SEC, geometry).second
        val sent = mutableListOf<String>()
        val adapter = SkyWatcherMotorAdapter(exchange = { payload ->
            val command = payload.toString(Charsets.US_ASCII)
            sent += command
            when {
                queue.isNotEmpty() -> queue.removeFirst()
                command == ":f1\r" -> status
                command == ":f2\r" -> "=101\r"
                command == ":i1\r" -> "=${SkyWatcherMotorCodec.intToHex(period, 6)}\r"
                else -> error("Unexpected tracking write/query: $command")
            }.toByteArray()
        }).also { it.open() }
        sent.clear()
        assertEquals(MountTrackingState(true, MountTrackingRate.SIDEREAL), adapter.readTracking())
        assertEquals(listOf(":f1\r", ":f2\r", ":i1\r"), sent)
        period /= 8 // A slow manual slew is not evidence of astronomical tracking.
        assertEquals(MountTrackingState(), adapter.readTracking())
        status = "=011\r" // Active GOTO.
        assertEquals(MountTrackingState(), adapter.readTracking())
        status = "=101\r" // Idle board retains the speed-mode bit.
        assertEquals(MountTrackingState(false, MountTrackingRate.OFF), adapter.readTracking())
    }

    @Test
    fun openReadsGeometryAndCoordinatesFromMotorReplies() {
        val queue = motorReplies()
        val sent = mutableListOf<String>()
        val adapter = SkyWatcherMotorAdapter(
            exchange = { payload ->
                sent += payload.toString(Charsets.US_ASCII)
                queue.removeFirst().toByteArray()
            },
            site = MountSite(31.0, 121.0),
            now = { Instant.parse("2026-01-01T00:00:00Z") }
        )
        val coordinates = adapter.open()
        assertTrue(adapter.supportsSync)
        assertTrue(sent.first().startsWith(":e1"))
        assertEquals(90.0, coordinates.decDeg, 1e-4)
    }

    @Test
    fun syncWritesEncoderTargets() {
        val sent = mutableListOf<String>()
        val adapter = openedAdapter(sent)
        adapter.syncTo(MountCoordinates(5.0, 40.0))
        assertTrue(sent.any { it.startsWith(":E1") })
        assertTrue(sent.any { it.startsWith(":E2") })
    }

    @Test
    fun usbMotorSessionDetectsHeq5AndRejectsNonMotorDevices() {
        val sent = mutableListOf<String>()
        val adapter = openSkyWatcherMotorSession(
            exchange = motorExchange(firmware = 0x010000L, sent = sent),
            site = MountSite(31.0, 121.0),
            mode = SkyWatcherMountMode.EQUATORIAL,
            initializeMotors = true
        )

        assertEquals("HEQ5 GOTO", adapter.modelName)
        assertEquals(":e1\r", sent.first())
        assertTrue(sent.none { it.startsWith(":F") })

        val rejected = assertThrows(IllegalArgumentException::class.java) {
            openSkyWatcherMotorSession(
                exchange = { "x#".toByteArray() },
                site = MountSite(31.0, 121.0)
            )
        }
        assertTrue(rejected.message.orEmpty().contains("No Sky-Watcher motor"))
        assertFalse(sent.any { it.startsWith(":F") })
    }

    @Test
    fun usbMotorReadOnlyOpenDoesNotSendInitializeWrites() {
        val sent = mutableListOf<String>()
        openSkyWatcherMotorSession(
            exchange = motorExchange(firmware = 0x010000L, status = "=100\r", sent = sent),
            site = MountSite(31.0, 121.0),
            initializeMotors = false
        )
        assertFalse(sent.any { it.startsWith(":F") })
    }

    @Test
    fun usbMotorWritableOpenInitializesUninitializedAxes() {
        val sent = mutableListOf<String>()
        openSkyWatcherMotorSession(
            exchange = motorExchange(firmware = 0x010000L, status = "=100\r", sent = sent),
            site = MountSite(31.0, 121.0),
            initializeMotors = true
        )
        assertEquals(listOf(":F1\r", ":F2\r"), sent.filter { it.startsWith(":F") })
    }

    @Test
    fun usbMotorProbeCoversEqdirAt9600AndMountHeadUsbAt115200() {
        assertEquals(listOf(9600, 115200), skyWatcherMotorBaudCandidates(9600))
        assertEquals(listOf(115200, 9600), skyWatcherMotorBaudCandidates(115200))
        assertEquals(listOf(57600, 115200, 9600), skyWatcherMotorBaudCandidates(57600))
    }

    private fun openedAdapter(sent: MutableList<String> = mutableListOf()): SkyWatcherMotorAdapter {
        val queue = motorReplies()
        val idle = "=101\r"
        return SkyWatcherMotorAdapter(
            exchange = { payload ->
                val command = payload.toString(Charsets.US_ASCII)
                sent += command
                when {
                    queue.isNotEmpty() -> queue.removeFirst().toByteArray()
                    command.startsWith(":j") -> positionReply(0x800000).toByteArray()
                    command.startsWith(":f") -> idle.toByteArray()
                    else -> "=\r".toByteArray()
                }
            },
            site = MountSite(31.0, 121.0),
            now = { Instant.parse("2026-01-01T00:00:00Z") }
        ).also { it.open() }
    }

    private fun motorReplies(firmware: Long = 0x040000L): ArrayDeque<String> {
        val cpr = SkyWatcherMotorCodec.intToHex(12_960_000, 6)
        val timer = SkyWatcherMotorCodec.intToHex(16_000_000, 6)
        val ratio = SkyWatcherMotorCodec.intToHex(16, 6)
        return ArrayDeque(
            listOf(
                "=${SkyWatcherMotorCodec.intToHex(firmware, 6)}\r",
                "=$cpr\r",
                "=$cpr\r",
                "=$timer\r",
                "=$ratio\r",
                "=$timer\r",
                "=$ratio\r",
                "=101\r",
                "=101\r",
                positionReply(0x800000),
                positionReply(0x800000 + 12_960_000 / 4)
            )
        )
    }

    private fun motorExchange(
        firmware: Long,
        status: String = "=101\r",
        sent: MutableList<String> = mutableListOf()
    ): (ByteArray) -> ByteArray = { payload ->
        val command = payload.toString(Charsets.US_ASCII)
        sent += command
        when {
            command == ":e1\r" ->
                "=${SkyWatcherMotorCodec.intToHex(firmware, 6)}\r"
            command == ":a1\r" || command == ":a2\r" ->
                "=${SkyWatcherMotorCodec.intToHex(12_960_000, 6)}\r"
            command == ":b1\r" || command == ":b2\r" ->
                "=${SkyWatcherMotorCodec.intToHex(16_000_000, 6)}\r"
            command == ":g1\r" || command == ":g2\r" ->
                "=${SkyWatcherMotorCodec.intToHex(16, 6)}\r"
            command == ":f1\r" || command == ":f2\r" -> status
            command == ":j1\r" -> positionReply(0x800000)
            command == ":j2\r" -> positionReply(0x800000 + 12_960_000 / 4)
            command.startsWith(":F") -> "=\r"
            else -> "=\r"
        }.toByteArray()
    }

    private fun positionReply(steps: Long): String =
        "=${SkyWatcherMotorCodec.intToHex(steps, 6)}\r"
}
