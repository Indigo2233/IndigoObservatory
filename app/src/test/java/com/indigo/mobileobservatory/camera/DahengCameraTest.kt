package com.indigo.mobileobservatory.camera

import galaxy.EnumDefineSet
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DahengCameraTest {
    @Test
    fun pixelFormatMapperRoundTripsEverySupportedUnpackedFormat() {
        for (format in PixelFormat.entries) {
            val entry = DahengPixelFormatMapper.toEntry(format)
            assertEquals("entry -> format for $format", format, DahengPixelFormatMapper.fromEntry(entry))
            assertEquals("value -> format for $format", format, DahengPixelFormatMapper.fromSdkValue(entry.value))
        }
        assertEquals(PixelFormat.MONO14, DahengPixelFormatMapper.fromEntry(EnumDefineSet.PixelFormatEntry.MONO14))
        assertEquals(PixelFormat.MONO16, DahengPixelFormatMapper.fromEntry(EnumDefineSet.PixelFormatEntry.MONO16))
        assertEquals(PixelFormat.BAYER_RG14, DahengPixelFormatMapper.fromEntry(EnumDefineSet.PixelFormatEntry.BAYER_RG14))
        assertEquals(PixelFormat.BAYER_BG16, DahengPixelFormatMapper.fromEntry(EnumDefineSet.PixelFormatEntry.BAYER_BG16))
        assertEquals(PixelFormat.RGB24, DahengPixelFormatMapper.fromEntry(EnumDefineSet.PixelFormatEntry.RGB8))
        assertEquals(PixelFormat.RGB48, DahengPixelFormatMapper.fromEntry(EnumDefineSet.PixelFormatEntry.RGB16))
    }

    @Test
    fun pixelFormatMapperRejectsPackedPlanarAndUnsupportedFormats() {
        val rejected = listOf(
            EnumDefineSet.PixelFormatEntry.UNDEFINED,
            EnumDefineSet.PixelFormatEntry.MONO8_SIGNED,
            EnumDefineSet.PixelFormatEntry.MONO10_P,
            EnumDefineSet.PixelFormatEntry.MONO10_PACKED,
            EnumDefineSet.PixelFormatEntry.MONO12_P,
            EnumDefineSet.PixelFormatEntry.MONO12_PACKED,
            EnumDefineSet.PixelFormatEntry.MONO14_P,
            EnumDefineSet.PixelFormatEntry.BAYER_RG10_P,
            EnumDefineSet.PixelFormatEntry.BAYER_RG10_PACKED,
            EnumDefineSet.PixelFormatEntry.BAYER_GR12_P,
            EnumDefineSet.PixelFormatEntry.BAYER_GR12_PACKED,
            EnumDefineSet.PixelFormatEntry.BAYER_GB14_P,
            EnumDefineSet.PixelFormatEntry.BAYER_BG12_PACKED,
            EnumDefineSet.PixelFormatEntry.BGR8,
            EnumDefineSet.PixelFormatEntry.RGB8_PLANAR,
            EnumDefineSet.PixelFormatEntry.RGBA8,
            EnumDefineSet.PixelFormatEntry.YUV422_8,
            EnumDefineSet.PixelFormatEntry.YCBCR422_8
        )
        for (entry in rejected) {
            assertNull("must reject $entry", DahengPixelFormatMapper.fromEntry(entry))
            assertNull("must reject value of $entry", DahengPixelFormatMapper.fromSdkValue(entry.value))
        }
        assertNull(DahengPixelFormatMapper.fromSdkValue(0x0110FFFF))
    }

    @Test
    fun deviceListIndexerSeparatesZeroBasedListPositionFromOneBasedSdkIndex() {
        val existing = listOf(
            DeviceEntry(index = 0, name = "ASI585MC", serialNumber = "ZWO-1", brand = CameraBrand.ZWO),
            DeviceEntry(index = 1, name = "ToupTek Camera", serialNumber = "TC-u3v", brand = CameraBrand.TOUPCAM)
        )
        val daheng = listOf(
            DahengDeviceDescriptor(sdkIndex = 1, name = "MER-230-168U3M", serialNumber = "DH-001"),
            DahengDeviceDescriptor(sdkIndex = 2, name = "MER2-502-79U3C", serialNumber = "DH-002")
        )
        val merged = CameraDeviceListIndexer.mergeDahengDevices(
            existing = existing,
            dahengDevices = daheng,
            isAmbiguousU3vToupcam = { it.serialNumber == "TC-u3v" }
        )

        assertEquals(3, merged.size)
        assertEquals(listOf(0, 1, 2), merged.map { it.index })
        assertEquals(listOf("ZWO-1", "DH-001", "DH-002"), merged.map { it.serialNumber })
        assertEquals(listOf(null, 1, 2), merged.map { it.sdkIndex })

        assertEquals("ZWO-1", CameraDeviceListIndexer.resolveForOpen(merged, 0)?.serialNumber)
        assertEquals("DH-001", CameraDeviceListIndexer.resolveForOpen(merged, 1)?.serialNumber)
        assertEquals("DH-002", CameraDeviceListIndexer.resolveForOpen(merged, 2)?.serialNumber)
        assertNull(CameraDeviceListIndexer.resolveForOpen(merged, 3))
    }

    @Test
    fun twoDahengOnlyDevicesDoNotSwapSelection() {
        val merged = CameraDeviceListIndexer.mergeDahengDevices(
            existing = emptyList(),
            dahengDevices = listOf(
                DahengDeviceDescriptor(sdkIndex = 1, name = "MER-230-168U3M", serialNumber = "DH-A"),
                DahengDeviceDescriptor(sdkIndex = 2, name = "MER-131-210U3M", serialNumber = "DH-B")
            ),
            isAmbiguousU3vToupcam = { false }
        )
        assertEquals(listOf(0, 1), merged.map { it.index })
        assertEquals(listOf(1, 2), merged.map { it.sdkIndex })
        assertEquals("DH-A", CameraDeviceListIndexer.resolveForOpen(merged, 0)?.serialNumber)
        assertEquals("DH-B", CameraDeviceListIndexer.resolveForOpen(merged, 1)?.serialNumber)
    }

    @Test
    fun nativeRustFrameCropAndAccumulatorResetWorkOverJni() {
        assertTrue("host imaging_codec_jni must be available in unit tests", DahengFrameNative.available)
        val src = byteArrayOf(
            1, 2, 3, 4, 0, 0,
            5, 6, 7, 8, 0, 0,
            9, 10, 11, 12, 0, 0
        )
        val cropped = ByteArray(4)
        assertEquals(
            DAHENG_FRAME_NATIVE_OK,
            DahengFrameNative.normalizeCrop(src, cropped, 4, 3, 18, 1, 1, 2, 2, 1)
        )
        assertArrayEquals(byteArrayOf(6, 7, 10, 11), cropped)

        val handle = DahengFrameNative.accumulatorCreate()
        assertTrue(handle != 0L)
        try {
            val frameA = byteArrayOf(10, 0, 20, 0)
            val frameB = byteArrayOf(30, 0, 40, 0)
            val out = ByteArray(4)
            assertEquals(1, DahengFrameNative.accumulatorAddFrame(handle, frameA, out, 2, 1, 4, 0, 0, 2, 1, 2, 2))
            // Reset simulates stopCapture() mid-long-exposure: frameA must not bleed into next run.
            DahengFrameNative.accumulatorReset(handle)
            assertEquals(1, DahengFrameNative.accumulatorAddFrame(handle, frameB, out, 2, 1, 4, 0, 0, 2, 1, 2, 2))
            assertEquals(0, DahengFrameNative.accumulatorAddFrame(handle, frameB, out, 2, 1, 4, 0, 0, 2, 1, 2, 2))
            assertArrayEquals(byteArrayOf(30, 0, 40, 0), out)
        } finally {
            DahengFrameNative.accumulatorRelease(handle)
        }
    }

    @Test
    fun openNormalizesFormatAndSamplingBeforeReadingSensorSizeAndExposureTimerPollsProgress() {
        fun readSource(relativeFromApp: String): String {
            val file = java.io.File(relativeFromApp).takeIf { it.isFile }
                ?: java.io.File("app/$relativeFromApp")
            return file.readText()
        }
        val daheng = readSource("src/main/java/com/indigo/mobileobservatory/camera/DahengCamera.kt")
        val vm = readSource("src/main/java/com/indigo/mobileobservatory/ui/viewmodel/CameraViewModel.kt")
        val formatIdx = daheng.indexOf("if (!initializePixelFormat(device))")
        val samplingIdx = daheng.indexOf("resetSamplingToNative(device)")
        val sensorWIdx = daheng.indexOf("readPositiveIntFeature(device, \"SensorWidth\")")
        val constraintsIdx = daheng.indexOf("readRoiConstraints(widthFeature, heightFeature, offsetXFeature, offsetYFeature)")
        assertTrue(formatIdx in 0 until samplingIdx)
        assertTrue(samplingIdx < sensorWIdx)
        assertTrue(sensorWIdx < constraintsIdx)
        assertTrue(daheng.contains("longExpoSubsDone.set(subCount)"))
        val timerSection = vm.substring(
            vm.indexOf("private fun startExposureTimer()"),
            vm.indexOf("private fun stopExposureTimer()")
        )
        assertTrue(timerSection.contains("updateSoftwareStackingProgress(activeCam)"))
    }
}
