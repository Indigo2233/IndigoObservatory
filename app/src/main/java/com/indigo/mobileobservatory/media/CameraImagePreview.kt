package com.indigo.mobileobservatory.media

import android.graphics.Bitmap
import com.indigo.mobileobservatory.camera.CameraPreviewSettings
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.FrameProcessor
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.PreviewWindow
import com.indigo.mobileobservatory.util.Lp700PreviewMapping
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.ceil

/** A region request owns no earlier frame or cached bitmap. */
data class CameraRegionSource(
    val source: File, val fingerprint: String, val originalWidth: Int, val originalHeight: Int,
    val settings: CameraPreviewSettings, val window: PreviewWindow,
    val lpRecipe: Lp700PreviewMapping.ArgbRecipe?, val sourceRange: MediaImageWindow?
)

data class PreparedCameraPreview(val source: File, val fingerprint: String, val originalWidth: Int,
    val originalHeight: Int, val bitmap: Bitmap, val settings: CameraPreviewSettings, val window: PreviewWindow,
    val lpRecipe: Lp700PreviewMapping.ArgbRecipe?, val sourceRange: MediaImageWindow? = null) {
    val regions get() = CameraRegionSource(source, fingerprint, originalWidth, originalHeight,
        settings, window, lpRecipe, sourceRange)
}

/** Saved camera images use the live renderer and its existing display recipe. */
object CameraImagePreview {
    /**
     * JPEG/PNG imports and edited display FITS arrive as already-rendered RGB24. The camera's
     * white-balance gains belong to raw sensor data; applying them again would tint the image.
     */
    private fun settingsFor(frame: FrameData, settings: CameraPreviewSettings): CameraPreviewSettings =
        if (frame.pixelFormat == PixelFormat.RGB24) settings.copy(redGain = 1f, greenGain = 1f, blueGain = 1f) else settings

    private fun read(file: File, maximumSide: Int = 1600, region: MediaImageRegion? = null,
                     rangeHint: MediaImageWindow? = null, check: () -> Unit): MediaImageFitsCodec.CameraImage {
        if (file.extension.lowercase() in listOf("fit", "fits", "fts")) {
            return MediaImageFitsCodec.readCameraImage(file, maximumSide, region, includeHalo = region != null,
                rangeHint = rangeHint, check = check)
        }
        return openMediaSource(file, check = check).use { source ->
            val step = ceil(maxOf(source.width, source.height).toDouble() / maximumSide).toInt().coerceAtLeast(1)
            val selected = region ?: MediaImageRegion(0, 0, source.width, source.height, step)
            MediaImageFitsCodec.CameraImage(source.read(selected, check).cameraFrame(displayNormalized = source.displayNormalized,
                check = check), source.width, source.height, selected)
        }
    }

    fun prepare(file: File, settings: CameraPreviewSettings, maximumSide: Int = 1600,
                locked: CameraRegionSource? = null,
                cancelled: () -> Boolean = { false }): PreparedCameraPreview {
        require(maximumSide > 0)
        val key = MediaImageEditing.fingerprint(file)
        MediaImageEditing.checkCancelled(cancelled)
        // Thumbnails share the overview's statistics; only their final display bitmap is smaller.
        // Reopening the same pin can reuse its floating-point range. Adjacent
        // frames share a display stretch, never another file's physical range.
        val range = locked?.takeIf { it.source == file && it.fingerprint == key }?.sourceRange
        val decoded = read(file, maxOf(1600, maximumSide), rangeHint = range) { MediaImageEditing.checkCancelled(cancelled) }
        val frame = decoded.snapshot.frame
        MediaImageMemory.check(frame.width.toLong() * frame.height * 8, frame.width.toLong() * frame.height * 4)
        val processor = FrameProcessor(bitmapBufferCount = 1, downsample = false).apply {
            applyPreviewSettings(settingsFor(frame, settings))
            if (locked != null) {
                fixedWindow = locked.window
                fixedLpRecipe = locked.lpRecipe
            }
        }
        var image = processor.frameToBitmap(frame, decoded.snapshot.traits)
        try {
            require(image.width == frame.width && image.height == frame.height) { "memory_budget" }
            val size = maxOf(image.width, image.height)
            if (size > maximumSide) {
                val reduced = Bitmap.createScaledBitmap(image, (image.width.toDouble() * maximumSide / size).roundToInt().coerceAtLeast(1),
                    (image.height.toDouble() * maximumSide / size).roundToInt().coerceAtLeast(1), true)
                if (reduced !== image) image.recycle()
                image = reduced
            }
            MediaImageEditing.checkCancelled(cancelled)
            require(key == MediaImageEditing.fingerprint(file)) { "source_changed" }
            return PreparedCameraPreview(file, key, decoded.originalWidth, decoded.originalHeight, image, settings,
                processor.renderedWindow, processor.renderedLpRecipe, decoded.range)
        } catch (failure: Throwable) { image.recycle(); throw failure }
    }

    /** Only the stretch is reused. Integer FITS dimensions and physical range are in
     * the new file's header, so a locked mosaic need not downsample the full frame. */
    internal fun lockedFits(file: File, locked: CameraRegionSource, cancelled: () -> Boolean): CameraRegionSource {
        MediaImageEditing.checkCancelled(cancelled)
        val key = MediaImageEditing.fingerprint(file)
        val next = MediaImageFitsCodec.open(file) { MediaImageEditing.checkCancelled(cancelled) }.use {
            locked.copy(source = file, fingerprint = key, originalWidth = it.width, originalHeight = it.height,
                sourceRange = it.range)
        }
        MediaImageEditing.checkCancelled(cancelled)
        require(key == MediaImageEditing.fingerprint(file)) { "source_changed" }
        return next
    }

    fun renderRegion(prepared: PreparedCameraPreview, region: MediaImageRegion,
                     cancelled: () -> Boolean = { false }): Bitmap =
        renderRegion(prepared.regions, region, cancelled)

    internal fun renderRegion(prepared: CameraRegionSource, region: MediaImageRegion,
                              cancelled: () -> Boolean = { false }): Bitmap {
        require(prepared.fingerprint == MediaImageEditing.fingerprint(prepared.source)) { "source_changed" }
        // Reuse the full-image range. Never scan a floating FITS again for each small tile.
        val decoded = read(prepared.source, region = region, rangeHint = prepared.sourceRange) { MediaImageEditing.checkCancelled(cancelled) }
        val image = renderDecoded(prepared, region, decoded, cancelled)
        try {
            require(prepared.fingerprint == MediaImageEditing.fingerprint(prepared.source)) { "source_changed" }
            return image
        } catch (failure: Throwable) { image.recycle(); throw failure }
    }

    internal fun renderAtlas(prepared: CameraRegionSource, regions: List<MediaImageRegion>,
                             cancelled: () -> Boolean, accept: (Int, Bitmap) -> Unit) {
        val check = { MediaImageEditing.checkCancelled(cancelled) }
        fun render(index: Int, decoded: MediaImageFitsCodec.CameraImage) {
            val image = renderDecoded(prepared, regions[index], decoded, cancelled)
            try { accept(index, image) } finally { image.recycle() }
        }
        check()
        require(prepared.fingerprint == MediaImageEditing.fingerprint(prepared.source)) { "source_changed" }
        if (prepared.source.extension.lowercase() in listOf("fit", "fits", "fts")) {
            MediaImageFitsCodec.cameraRegions(prepared.source, prepared.sourceRange, regions, check, ::render)
        } else {
            openMediaSource(prepared.source, check = check).use { source ->
                regions.forEachIndexed { index, region ->
                    check()
                    val data = source.read(region, check).cameraFrame(displayNormalized = source.displayNormalized, check = check)
                    render(index, MediaImageFitsCodec.CameraImage(data, source.width, source.height, region))
                }
            }
        }
        check()
        require(prepared.fingerprint == MediaImageEditing.fingerprint(prepared.source)) { "source_changed" }
    }

    private fun renderDecoded(prepared: CameraRegionSource, region: MediaImageRegion,
                              decoded: MediaImageFitsCodec.CameraImage, cancelled: () -> Boolean): Bitmap {
        val frame = decoded.snapshot.frame
        MediaImageMemory.check(frame.width.toLong() * frame.height * 8, frame.width.toLong() * frame.height * 4)
        var image = FrameProcessor(bitmapBufferCount = 1, downsample = false).apply {
            applyPreviewSettings(settingsFor(frame, prepared.settings)); fixedWindow = prepared.window; fixedLpRecipe = prepared.lpRecipe
        }.frameToBitmap(decoded.snapshot.frame, decoded.snapshot.traits)
        try {
            require(image.width == frame.width && image.height == frame.height) { "memory_budget" }
            if (decoded.region != region) {
                val cropped = Bitmap.createBitmap(image, region.left - decoded.region.left, region.top - decoded.region.top,
                    region.outputWidth, region.outputHeight)
                if (cropped !== image) image.recycle()
                image = cropped
            }
            require(image.width == region.outputWidth && image.height == region.outputHeight) { "memory_budget" }
            MediaImageEditing.checkCancelled(cancelled)
            return image
        } catch (failure: Throwable) { image.recycle(); throw failure }
    }
}
