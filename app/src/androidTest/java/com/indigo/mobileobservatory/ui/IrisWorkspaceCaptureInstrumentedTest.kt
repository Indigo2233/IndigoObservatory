package com.indigo.mobileobservatory.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.ui.components.captureIrisWorkspace
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class IrisWorkspaceCaptureInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()

    @Test fun repeatedSharesExcludeTheDismissedPanelAndRejectSecureWindows() {
        val complete = AtomicInteger()
        compose.setContent {
            val view = LocalView.current
            var sharing by remember { mutableStateOf(false) }
            var bounds by remember { mutableStateOf(Rect.Zero) }
            Box(Modifier.size(160.dp).background(Color.Green).onGloballyPositioned { bounds = it.boundsInWindow() }) {
                if (!sharing) {
                    Box(Modifier.fillMaxSize().background(Color.Red)) {
                        Button(onClick = { sharing = true }) { Text("Share") }
                    }
                } else {
                    LaunchedEffect(Unit) {
                        withFrameNanos {}
                        withFrameNanos {}
                        val url = withTimeout(4_000) { captureIrisWorkspace(view, bounds) }
                        if (complete.get() == 4) {
                            assertNull("A secure window must never be shared", url)
                        } else {
                            assertNotNull("A clean frame must be available", url)
                            val data = Base64.decode(requireNotNull(url).substringAfter(','), Base64.DEFAULT)
                            val frame = BitmapFactory.decodeByteArray(data, 0, data.size)
                            try {
                                val center = frame.getPixel(frame.width / 2, frame.height / 2)
                                assertTrue("Expected the workspace, not the panel",
                                    android.graphics.Color.green(center) > 230 && android.graphics.Color.red(center) < 30)
                            } finally {
                                frame.recycle()
                            }
                        }
                        sharing = false
                        complete.incrementAndGet()
                    }
                }
            }
        }
        repeat(5) { index ->
            if (index == 4) compose.runOnUiThread {
                compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            compose.onNodeWithText("Share").performClick()
            compose.waitUntil(8_000) { complete.get() == index + 1 }
        }
    }
}
