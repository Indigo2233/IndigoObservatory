package com.indigo.mobileobservatory.remote

import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.indigo.mobileobservatory.camera.FocusTarget
import com.indigo.mobileobservatory.camera.RemoteFocusAssist
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.ui.components.PreviewFocusAssistSession
import org.json.JSONObject

/** Decode only the selected region of the exact JPEG delivered to the controlling instance. */
@Suppress("DEPRECATION")
internal fun focusPreview(frame: EncodedRemoteFrame, region: Roi, target: FocusTarget): String? {
    val decoder = BitmapRegionDecoder.newInstance(frame.jpeg, 0, frame.jpeg.size, false) ?: return null
    val assist = RemoteFocusAssist()
    try {
        val width = decoder.width
        val height = decoder.height
        if (!PreviewFocusAssistSession.validSelection(width, height, region)) return null
        val pixels = IntArray(region.width * region.height)
        val bitmap = decoder.decodeRegion(
            Rect(region.x, region.y, region.x + region.width, region.y + region.height), null
        ) ?: return null
        try {
            bitmap.getPixels(pixels, 0, region.width, 0, 0, region.width, region.height)
        } finally {
            bitmap.recycle()
        }
        assist.apply(width, height, region, target)
        val reading = assist.measure(pixels, assist.currentSelection() ?: return null, width, height,
            frame.sequence, System.nanoTime()) ?: return null
        return JSONObject().put("detail", reading.detail).put("brightness", reading.brightnessPercent)
            .put("issue", reading.issue?.name).toString()
    } finally {
        decoder.recycle()
        assist.clear()
    }
}
