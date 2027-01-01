package com.indigo.mobileobservatory.camera

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.media.MediaImageMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreviewInspectionInstrumentedTest {
    @Test fun nativeAdmissionIsActiveBeforeOpeningAnyMediaScreen() {
        // No allocation. An unconfigured process would accept every native-only request.
        val rejected = runCatching { MediaImageMemory.check(nativeBytes = Long.MAX_VALUE) }.exceptionOrNull()
        assertEquals("memory_budget", rejected?.message)
    }

    @Test fun existingLiveViewYieldsOneFullSizeReadOnlyJpegAndContinuesToPreview() = runBlocking {
        val camera = SimulatedCamera("Inspection")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Default)
        val pipeline = PreviewPipeline(scope, FrameProcessor(), targetFps = 30, nativePixels = true)
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        try {
            val roi = Roi(5, 7, 164, 134)
            camera.setRoi(roi)
            val run = pipeline.start(recycleBuffer = camera::recycleBuffer)
            camera.startCapture(object : FrameCallback {
                override fun onFrame(frame: FrameData) {
                    pipeline.submit(frame, expectedGeneration = run, rejectedRecycler = camera::recycleBuffer)
                }
            })
            withTimeout(5_000) { pipeline.frame.first { it != null } }
            val pinned = requireNotNull(pipeline.acquireInspectionFrame(cacheDir, camera, 10_000) { true })
            pinned.use {
                assertTrue(it.cropped)
                assertTrue(it.previewOnly)
                assertFalse(it.file.canWrite())
                assertEquals("jpg", it.file.extension)
                val bitmap = requireNotNull(BitmapFactory.decodeFile(it.file.absolutePath))
                try {
                    assertEquals(roi.width, bitmap.width)
                    assertEquals(roi.height, bitmap.height)
                } finally {
                    bitmap.recycle()
                }
                val frozen = it.file.readBytes()
                val sequence = requireNotNull(pipeline.frame.value).sequence
                withTimeout(5_000) { pipeline.frame.first { frame -> frame != null && frame.sequence > sequence } }
                assertArrayEquals(frozen, it.file.readBytes())
                assertFalse(pipeline.needsNativeSource)
                assertTrue(camera.isCapturing.value)
                assertEquals(roi, camera.currentRoi)
            }
            assertFalse(pinned.file.exists())
        } finally {
            camera.close()
            pipeline.close()
            scope.cancel()
            job.children.toList().joinAll()
        }
    }
}
