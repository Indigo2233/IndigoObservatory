package com.indigo.mobileobservatory.quality

import android.graphics.Bitmap
import android.graphics.Canvas
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.media.CameraImagePreview
import com.indigo.mobileobservatory.media.CameraRegionSource
import com.indigo.mobileobservatory.media.MediaImageEditing
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.MediaImageRegion
import com.indigo.mobileobservatory.util.FitsHeader
import org.json.JSONObject

/** One fixed display recipe for the overview, all tiles and all original sampling windows. */
internal class InspectionImage(
    val preview: CameraRegionSource,
    initialBitmap: Bitmap?,
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false
) {
    companion object {
        fun prepare(
            source: InspectionFile, locked: CameraRegionSource?,
            header: FitsHeader? = if (locked == null) null else StarQualityReader.header(source.file),
            cancelled: () -> Boolean
        ): InspectionImage {
            // Only raw integer planes have a header-only range. For other
            // formats keep the overview produced while finding the range.
            if (locked != null && header != null && header.intValue("NAXIS") == 2 &&
                header.intValue("BITPIX") in setOf(8, 16) && header["EDITED"] != "T" &&
                header["BUNIT"]?.contains("display", ignoreCase = true) != true) {
                val recipe = CameraImagePreview.lockedFits(source.file, locked, cancelled)
                return InspectionImage(recipe, null, source.rotation, source.flipH, source.flipV)
            }
            val prepared = CameraImagePreview.prepare(source.file, locked?.settings ?: source.settings, 1024, locked, cancelled)
            return InspectionImage(prepared.regions, prepared.bitmap, source.rotation, source.flipH, source.flipV)
        }
    }

    var cachedOverview: Bitmap? = initialBitmap
        private set

    fun releaseOverview() {
        // The platform may still be drawing the old surface.
        cachedOverview = null
    }

    /** Serialized by StarInspectionService. A locked mosaic reads just the requested
     * windows, even when paging through an entire night of large frames. */
    fun overview(cancelled: () -> Boolean): Bitmap {
        cachedOverview?.let {
            require(preview.fingerprint == MediaImageEditing.fingerprint(preview.source)) { "source_changed" }
            return it
        }
        val next = CameraImagePreview.prepare(preview.source, preview.settings, 1024, preview, cancelled)
        if (next.fingerprint != preview.fingerprint) {
            next.bitmap.recycle()
            error("source_changed")
        }
        return next.bitmap.also { cachedOverview = it }
    }

    private var lastLayout: Pair<LayoutRequest, JSONObject>? = null

    private data class LayoutRequest(val blockSize: Int, val x: Int?, val y: Int?)

    /** The layout is shared by the display and hit targets. Never accept arbitrary rectangle sizes. */
    fun layout(q: Map<String, String>): JSONObject {
        val request = LayoutRequest(
            q["block"]?.toIntOrNull()?.also { require(it == 128 || it == 256 || it == 512) } ?: 256,
            q["x"]?.toIntOrNull()?.also { require(it in 0 until preview.originalWidth) },
            q["y"]?.toIntOrNull()?.also { require(it in 0 until preview.originalHeight) }
        )
        lastLayout?.let { if (it.first == request) return it.second }
        val args = JSONObject().put("width", preview.originalWidth).put("height", preview.originalHeight)
            .put("blockSize", request.blockSize).put("rotation", rotation)
            .put("flipH", flipH).put("flipV", flipV).put("centerX", request.x).put("centerY", request.y)
        val layout = callObservatoryDomain("starQuality.layout", args) as JSONObject
        lastLayout = request to layout
        return layout
    }

    private fun JSONObject.region() =
        MediaImageRegion(getInt("left"), getInt("top"), getInt("width"), getInt("height"))

    fun window(q: Map<String, String>, cancelled: () -> Boolean): Bitmap =
        CameraImagePreview.renderRegion(preview, layout(q).getJSONObject("window").region(), cancelled)

    /** Composite only the nine small regions. Android Canvas is used purely as a display surface. */
    fun atlas(q: Map<String, String>, cancelled: () -> Boolean): Bitmap {
        val plan = layout(q)
        val side = plan.getInt("blockSize")
        require(side in 1..512)
        val tiles = plan.getJSONArray("tiles")
        require(tiles.length() == 9)
        val pixels = side.toLong() * side
        MediaImageMemory.check(12L * pixels, 44L * pixels)
        val atlas = Bitmap.createBitmap(side * 3, side * 3, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(atlas)
            for (index in 0 until tiles.length()) {
                check(!cancelled())
                val tile = tiles.getJSONObject(index)
                val bitmap = CameraImagePreview.renderRegion(preview, tile.region(), cancelled)
                try {
                    val slot = tile.getInt("index")
                    canvas.drawBitmap(bitmap, (slot % 3 * side).toFloat(), (slot / 3 * side).toFloat(), null)
                } finally {
                    bitmap.recycle()
                }
            }
            return atlas
        } catch (error: Throwable) {
            atlas.recycle()
            throw error
        }
    }
}
