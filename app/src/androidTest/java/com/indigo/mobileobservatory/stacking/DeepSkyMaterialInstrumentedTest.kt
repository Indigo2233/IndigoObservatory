package com.indigo.mobileobservatory.stacking

import android.app.ActivityManager
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class DeepSkyMaterialInstrumentedTest {
    @Test
    fun xiaolanjing2LightsRunFullResolutionWithoutCalibration() {
        val root = requireNotNull(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("Xiaolanjing2")
        )
        val lights = root.listFiles()
            .orEmpty()
            .filter { it.extension.equals("fits", ignoreCase = true) }
            .sortedBy { it.name }
        assumeTrue(lights.size == 10)

        val memory = MemorySampler().start()
        val heapLimit = Runtime.getRuntime().maxMemory()
        val budget = StackMemoryBudget.forHeap(heapLimit)
        val check = {}
        val source = FitsSequenceStackSource(
            lights.first(),
            lights,
            "xiaolanjing2-l-date-20261215",
            DemosaicAlgorithm.DDFAPD,
            null,
            1,
            StackTarget.DEEP_SKY,
            CalibrationSelection(),
            check
        )
        val result = source.use {
            OfflineDeepSkyStacker().stack(
                it,
                DeepSkyConfig(
                    minimumStars = 6,
                    maxElongation = 2.5,
                    minimumTransparency = 0.20,
                    memoryBudgetBytes = budget
                ),
                checkCancelled = check,
                decoderWorkingBytes = source.processingOverheadBytes - source.calibration.heapBytes,
                retainedCalibrationBytes = source.calibration.heapBytes
            )
        }
        assertEquals(9576, result.image.width)
        assertEquals(6388, result.image.height)
        assertEquals(DeepSkyAccumulatorBackend.PWS_SHIFT_ADD.algorithmId,
            result.stats.stack.accumulatorBackend)
        assertTrue("accepted=${result.stats.stack.accepted}", result.stats.stack.accepted >= 5)
        assertTrue(result.image.pixels.all { it.isFinite() })

        val background = BackgroundGradient.estimate(
            result.image,
            BackgroundParameters(enabled = true, gridSize = 8)
        )
        val recipe = StackProcessingParameters(
            autoWhiteBalance = false,
            sharpening = 0.0,
            localContrast = 0.0,
            background = BackgroundParameters(enabled = true, gridSize = 8)
        )
        val checksum = StackPostProcessor.prepare(result.image, recipe).use { prepared ->
            val row = FloatArray(prepared.width * prepared.channels)
            var hash = 1125899906842597L
            for (y in 0 until prepared.height step 32) {
                prepared.writePreviewRow(y, row)
                for (value in row) {
                    assertTrue("display value at row $y", value.isFinite())
                    hash = (hash xor value.toRawBits().toLong()) * 1099511628211L
                }
            }
            hash
        }
        memory.stop()
        Log.i(
            TAG,
            "xiaolanjing2 accepted=${result.stats.stack.accepted} " +
                "rejected=${result.stats.stack.rejectedPixelSamples} " +
                "coverage=${result.weights.maximum} display=$checksum " +
                "background=${background.reason}/${background.acceptedSamples} " +
                "size=${result.image.width}x${result.image.height} " +
                "algorithm=${result.stats.stack.accumulatorBackend} " +
                "heapLimit=$heapLimit budget=$budget javaPeak=${memory.javaPeak} " +
                "nativePeak=${memory.nativePeak}"
        )
    }

    @Test
    fun qhy268mCalibrationFullResolutionShiftAddAndDisplayPipeline() {
        val root = requireNotNull(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("P0DeepSky")
        )
        val biasFile = File(root, "masterBias.fits")
        val darkFile = File(root, "masterDark600.fits")
        val flatFile = File(root, "masterFlatO.fits")
        val lights = (0..3).map { File(root, "lights/O_$it.fits") }
        Log.i(TAG, "materialRoot=$root files=" + (listOf(biasFile, darkFile, flatFile) + lights)
            .joinToString { "${it.absolutePath}:${it.isFile}:${it.length()}" })
        assumeTrue((listOf(biasFile, darkFile, flatFile) + lights).all { it.isFile })
        val memory = MemorySampler().start()

        val check = {}
        val progress = { _: Long, _: Long -> }
        val heapLimit = Runtime.getRuntime().maxMemory()
        val budget = StackMemoryBudget.forHeap(heapLimit)
        val library = CalibrationLibrary(File(root, "masters-${System.nanoTime()}"))
        fun buildAndSave(type: CalibrationType, file: File, name: String): String {
            var master: CalibrationMaster? = FitsCalibrationInput.build(
                type, listOf(file), name, null, budget, check, progress
            )
            val descriptor = library.save(checkNotNull(master))
            master = null
            System.gc()
            Thread.sleep(100)
            return descriptor.id
        }
        val biasId = buildAndSave(CalibrationType.BIAS, biasFile, "material-bias")
        val darkId = buildAndSave(CalibrationType.DARK, darkFile, "material-dark")
        val flatId = buildAndSave(CalibrationType.FLAT, flatFile, "material-flat-o")
        val bias = library.load(biasId, budget, check)
        val dark = library.load(darkId, budget, check)
        val flat = library.load(flatId, budget, check)
        val calibration = CalibrationSelection(bias = bias, dark = dark, flat = flat)
        val region: PixelRoi? = null
        val source = FitsSequenceStackSource(
            lights.first(),
            lights,
            "p0-qhy268m-heart-o",
            DemosaicAlgorithm.DDFAPD,
            region,
            1,
            StackTarget.DEEP_SKY,
            calibration,
            check
        )
        val result = source.use {
            OfflineDeepSkyStacker().stack(
                it,
                DeepSkyConfig(
                    minimumStars = 3,
                    maxElongation = 3.0,
                    minimumTransparency = 0.15,
                    memoryBudgetBytes = budget
                ),
                checkCancelled = check,
                progress = { _, _, _, _ -> },
                decoderWorkingBytes = source.processingOverheadBytes - source.calibration.heapBytes,
                retainedCalibrationBytes = source.calibration.heapBytes
            )
        }
        assertEquals(4, result.stats.inputFrames)
        assertEquals(source.width, result.image.width)
        assertEquals(source.height, result.image.height)
        assertEquals(DeepSkyAccumulatorBackend.PWS_SHIFT_ADD.algorithmId,
            result.stats.stack.accumulatorBackend)
        assertTrue("accepted=${result.stats.stack.accepted}", result.stats.stack.accepted >= 2)
        assertTrue(result.weights.maximum > 0)
        assertTrue(result.image.pixels.all { it.isFinite() })

        val background = BackgroundGradient.estimate(
            result.image,
            BackgroundParameters(enabled = true, gridSize = 8)
        )
        assertNotNull(background.reason)
        val recipe = StackProcessingParameters(
            autoWhiteBalance = true,
            sharpening = .5,
            localContrast = .2,
            background = BackgroundParameters(enabled = true, gridSize = 8)
        )
        val checksum = StackPostProcessor.prepare(result.image, recipe).use { prepared ->
            val row = FloatArray(prepared.width * prepared.channels)
            var hash = 1125899906842597L
            for (y in 0 until prepared.height step 16) {
                prepared.writePreviewRow(y, row)
                for (value in row) {
                    assertTrue("display value at row $y", value.isFinite())
                    hash = (hash xor value.toRawBits().toLong()) * 1099511628211L
                }
            }
            hash
        }
        val stackHash = sha256(result.image.pixels)
        memory.stop()
        val memoryInfo = ActivityManager.MemoryInfo()
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(ActivityManager::class.java)
            .getMemoryInfo(memoryInfo)
        Log.i(
            TAG,
            "accepted=${result.stats.stack.accepted} rejected=${result.stats.stack.rejectedPixelSamples} " +
                "coverage=${result.weights.maximum} stack=$stackHash display=$checksum " +
                "background=${background.reason}/${background.acceptedSamples} " +
                "size=${result.image.width}x${result.image.height} " +
                "algorithm=${result.stats.stack.accumulatorBackend} " +
                "heapLimit=$heapLimit budget=$budget javaPeak=${memory.javaPeak} " +
                "nativePeak=${memory.nativePeak} systemAvail=${memoryInfo.availMem} " +
                "lowMemory=${memoryInfo.lowMemory}"
        )
        assertTrue(stackHash.matches(Regex("[0-9a-f]{64}")))
    }

    private fun sha256(values: FloatArray): String {
        val buffer = ByteBuffer.allocate(values.size * 4)
        values.forEach { buffer.putInt(it.toRawBits()) }
        return MessageDigest.getInstance("SHA-256").digest(buffer.array())
            .joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "DeepSkyMaterialTest"
    }

    private class MemorySampler {
        private val running = AtomicBoolean(true)
        val javaPeak = AtomicLong()
        val nativePeak = AtomicLong()
        private val samplerThread = Thread({
            while (running.get()) {
                val runtime = Runtime.getRuntime()
                javaPeak.accumulateAndGet(runtime.totalMemory() - runtime.freeMemory()) { current, next ->
                    maxOf(current, next)
                }
                nativePeak.accumulateAndGet(Debug.getNativeHeapAllocatedSize()) { current, next ->
                    maxOf(current, next)
                }
                Thread.sleep(50)
            }
        }, "deep-sky-memory-sampler")

        fun start(): MemorySampler {
            samplerThread.start()
            return this
        }

        fun stop() {
            running.set(false)
            samplerThread.join(1_000)
        }
    }
}
