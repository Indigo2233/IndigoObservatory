package com.indigo.mobileobservatory.ui.components

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.FrameMetrics
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.ui.geometry.Rect
import com.indigo.mobileobservatory.ui.findActivityOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** One user-approved crop of the app window, in window coordinates. Nothing is written to disk. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun captureIrisWorkspace(view: View, bounds: Rect): String? {
    val window = view.context.findActivityOrNull()?.window ?: return null
    val decor = window.decorView
    if (!view.isAttachedToWindow || !view.hasWindowFocus() || view.windowVisibility != View.VISIBLE ||
        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) return null
    val crop = android.graphics.Rect(bounds.left.roundToInt(), bounds.top.roundToInt(),
        bounds.right.roundToInt(), bounds.bottom.roundToInt())
    if (!crop.intersect(0, 0, decor.width, decor.height)) return null
    val scale = minOf(1f, 960f / maxOf(crop.width(), crop.height()))
    // Wait for the clean app frame to reach the swap chain before copying its pixels.
    if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated) {
        suspendCancellableCoroutine<Unit> { ready ->
            val committed = Runnable { if (ready.isActive) ready.resume(Unit) }
            val observer = view.viewTreeObserver
            observer.registerFrameCommitCallback(committed)
            ready.invokeOnCancellation {
                view.post { if (observer.isAlive) observer.unregisterFrameCommitCallback(committed) }
            }
            view.invalidate()
        }
    } else if (view.isHardwareAccelerated) {
        // API 26–28: Compose can advance two frames before the window submits even one.
        // Ignore in-flight frames from before the chat closed. The caller's timeout
        // cancels the share if a fresh frame never arrives.
        val after = System.nanoTime()
        val drawn = CompletableDeferred<Unit>()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP) >= after) drawn.complete(Unit)
        }
        // A single invalidation can join the current traversal, whose vsync predates
        // 'after'. Ask for another traversal if that happened, without a render loop.
        val redraw = object : Runnable {
            private var remaining = 3
            override fun run() {
                if (drawn.isCompleted || !view.isAttachedToWindow) return
                view.invalidate()
                if (--remaining > 0) view.postOnAnimation(this)
            }
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
        try {
            view.postOnAnimation(redraw)
            drawn.await()
        } finally {
            view.removeCallbacks(redraw)
            window.removeOnFrameMetricsAvailableListener(listener)
        }
    } else {
        // Without RenderThread the UI traversal completes the draw synchronously.
        suspendCancellableCoroutine<Unit> { ready ->
            view.postOnAnimation {
                view.invalidate()
                view.postOnAnimation { if (ready.isActive) ready.resume(Unit) }
            }
        }
    }
    if (!view.hasWindowFocus() || !view.isAttachedToWindow || view.windowVisibility != View.VISIBLE ||
        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) return null
    val bitmap = suspendCancellableCoroutine<Bitmap?> { copied ->
        val pixels = Bitmap.createBitmap((scale * crop.width()).roundToInt().coerceAtLeast(1),
            (scale * crop.height()).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(window, crop, pixels, { result ->
                if (result == PixelCopy.SUCCESS && copied.isActive) {
                    copied.resume(pixels) { pixels.recycle() }
                } else {
                    pixels.recycle()
                    if (copied.isActive) copied.resume(null)
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            pixels.recycle()
            copied.resume(null)
        }
    } ?: return null
    return try {
        withContext(Dispatchers.Default) {
            val encoded = ByteArrayOutputStream()
            for (quality in intArrayOf(72, 45, 24)) {
                encoded.reset()
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, encoded) && encoded.size() <= 112 * 1024) {
                    return@withContext "data:image/jpeg;base64," + Base64.encodeToString(encoded.toByteArray(), Base64.NO_WRAP)
                }
            }
            null
        }
    } finally {
        bitmap.recycle()
    }
}
