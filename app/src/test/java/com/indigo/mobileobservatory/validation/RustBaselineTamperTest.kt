package com.indigo.mobileobservatory.validation

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.SoftwareBinning
import com.indigo.mobileobservatory.sequence.SequenceDevicePort
import com.indigo.mobileobservatory.sequence.SequenceEngine
import com.indigo.mobileobservatory.sequence.SequencePhase
import com.indigo.mobileobservatory.sequence.SimpleExposureRow
import com.indigo.mobileobservatory.sequence.SimpleSequenceDraft
import com.indigo.mobileobservatory.sequence.toNinaSequence
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RustBaselineTamperTest {
    @Test
    fun pixelComparatorRejectsAOneByteMutation() {
        val source = ByteArray(16) { it.toByte() }
        val binning = SoftwareBinning(4)
        val frame = FrameData(source, 4, 4, PixelFormat.BAYER_RG8, 90, 1_234)
        val actual = binning.apply(frame, bin = 2)
        val expected = byteArrayOf(5, 6, 9, 10)

        RustBaselineComparator.assertPixelsEqual(expected, actual.data, "RGGB8 4x4 to 2x2")
        assertEquals(
            "e9434a7aa5d1b9d00a94a0c155da539876cd90d8cf37a80440bf2fb4161b70b0",
            RustBaselineComparator.sha256(actual.data)
        )

        val tampered = actual.data.copyOf().also { it[2] = (it[2].toInt() xor 1).toByte() }
        assertThrows(AssertionError::class.java) {
            RustBaselineComparator.assertPixelsEqual(expected, tampered, "intentional pixel tamper")
        }
        binning.release(actual.data)
    }

    @Test
    fun metadataComparatorRejectsAnAlgorithmOrSourceHashMutation() {
        val baseline = JSONObject()
            .put("schema", "indigo-rust-baseline-1")
            .put("demosaicAlgorithm", "BILINEAR")
            .put("frames", 4)
            .put(
                "sourceSha256",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
            )
        RustBaselineComparator.assertMetadataEqual(
            baseline,
            JSONObject(baseline.toString()),
            "metadata baseline"
        )
        assertEquals(
            "168814b93e3a619fa1a5a83b49c642b287050daeb1f290b94102aaaaa5cb0b8c",
            RustBaselineComparator.metadataDigest(baseline)
        )

        val changedAlgorithm = JSONObject(baseline.toString())
            .put("demosaicAlgorithm", "VNG")
        assertThrows(AssertionError::class.java) {
            RustBaselineComparator.assertMetadataEqual(
                baseline,
                changedAlgorithm,
                "intentional algorithm tamper"
            )
        }

        val changedSource = JSONObject(baseline.toString())
            .put("sourceSha256", "f".repeat(64))
        assertThrows(AssertionError::class.java) {
            RustBaselineComparator.assertMetadataEqual(
                baseline,
                changedSource,
                "intentional source tamper"
            )
        }
    }

    @Test
    fun actionComparatorRejectsReorderedDeviceCommands() {
        runBlocking {
            val port = RecordingPort()
            val root = SimpleSequenceDraft(
                title = "Rust action baseline",
                raHours = 1.0,
                decDegrees = 2.0,
                rows = listOf(
                    SimpleExposureRow("R", 0.2, 10, 0, 1),
                    SimpleExposureRow(null, 0.3, 10, 0, 1)
                )
            ).toNinaSequence()

            val state = SequenceEngine(port).run(root)
            assertEquals(SequencePhase.Completed, state.phase)
            val expected = listOf("SwitchFilter", "TakeExposure", "TakeExposure")
            RustBaselineComparator.assertActionsEqual(expected, port.calls, "sequence baseline")

            val tampered = port.calls.toMutableList().apply {
                val first = this[0]
                this[0] = this[1]
                this[1] = first
            }
            assertThrows(AssertionError::class.java) {
                RustBaselineComparator.assertActionsEqual(
                    expected,
                    tampered,
                    "intentional action tamper"
                )
            }
        }
    }

    private class RecordingPort : SequenceDevicePort {
        val calls = mutableListOf<String>()

        override suspend fun execute(instruction: com.indigo.mobileobservatory.sequence.NinaNode, className: String) {
            calls += className
        }
    }

}
