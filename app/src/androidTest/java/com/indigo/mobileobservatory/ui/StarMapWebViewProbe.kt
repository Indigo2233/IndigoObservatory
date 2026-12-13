package com.indigo.mobileobservatory.ui

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A continuously rendering WebView can starve ActivityScenario.close()'s idle barrier
 * on API 26. Detach this test's Compose host on the UI thread after all assertions. */
internal fun AndroidComposeTestRule<*, *>.releaseTestMap() {
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        requireNotNull(activity.findViewById<ViewGroup>(android.R.id.content)).removeAllViews()
    }
}

internal class StarMapWebViewProbe(root: View) {
    private val web = requireNotNull(findWeb(root))

    fun evaluate(script: String): String {
        val value = AtomicReference<String>()
        val done = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web.evaluateJavascript(script) { value.set(it); done.countDown() }
        }
        assertTrue("WebView evaluation timed out", done.await(10, TimeUnit.SECONDS))
        return value.get()
    }

    /** WebView processes touches on its own clock. Send two paced fingers through
     * Android's input dispatcher so Chromium sees moves across multiple real frames. */
    fun pinchOut() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bounds = Rect()
        instrumentation.runOnMainSync {
            check(web.hasWindowFocus() && web.getGlobalVisibleRect(bounds))
            val location = IntArray(2)
            web.getLocationOnScreen(location)
            bounds.offsetTo(location[0], location[1])
        }
        val span = minOf(bounds.width(), bounds.height()).toFloat()
        val pointers = Array(2) { index -> MotionEvent.PointerProperties().apply {
            id = index
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, count: Int, radius: Float) {
            val positions = Array(count) { index -> MotionEvent.PointerCoords().apply {
                x = bounds.exactCenterX() + (if (index == 0) -radius else radius) * span
                y = bounds.exactCenterY()
                pressure = 1f
                size = 0.1f
            } }
            val motion = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, count,
                pointers, positions, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(instrumentation.uiAutomation.injectInputEvent(motion, true)) }
            finally { motion.recycle() }
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 0.10f)
        send(MotionEvent.ACTION_POINTER_DOWN or second, 2, 0.10f)
        for (step in 1..10) {
            SystemClock.sleep(45)
            send(MotionEvent.ACTION_MOVE, 2, 0.10f + step * 0.015f)
        }
        send(MotionEvent.ACTION_POINTER_UP or second, 2, 0.25f)
        send(MotionEvent.ACTION_UP, 1, 0.25f)
    }

    /** Keep the JS source-age check on the same controlled clock as the native selector. */
    fun freezeUtcNow(utcMs: Long) { evaluate("Date.now = function () { return $utcMs; }; true;") }

    private fun findWeb(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findWeb(view.getChildAt(index))?.let { return it }
        return null
    }
}
