package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.CapturePreviewLayout
import org.jetbrains.compose.resources.stringResource

/**
 * Shared capture page composition used by Android local, Android remote and Web.
 * Platform preview, charts and state adapters enter through slots; layout order,
 * simulation banner, preview aspect and record-bar placement stay identical.
 */
@Composable
fun ObservatoryCapturePage(
    portrait: Boolean,
    simulated: Boolean,
    connected: Boolean,
    showControls: Boolean,
    previewAspectRatio: Float?,
    simulateStopEnabled: Boolean,
    onStopSimulated: () -> Unit,
    preview: @Composable () -> Unit,
    quickControls: @Composable () -> Unit,
    fullControls: @Composable () -> Unit,
    landscapeCapture: (@Composable () -> Unit)?,
    portraitCapture: (@Composable () -> Unit)?,
    feedback: @Composable () -> Unit = {},
    extras: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxSize()) {
        if (simulated && portrait) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(Res.string.observatory_sim_camera_badge),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium
                    )
                    TextButton(enabled = simulateStopEnabled, onClick = onStopSimulated) {
                        Text(stringResource(Res.string.observatory_sim_camera_stop))
                    }
                }
            }
        }
        CapturePreviewLayout(
            portrait = portrait,
            showControls = connected && showControls,
            previewAspectRatio = previewAspectRatio,
            modifier = Modifier.weight(1f),
            preview = preview,
            quickControls = quickControls,
            fullControls = fullControls,
            landscapeCapture = landscapeCapture
        )
        feedback()
        if (portrait && connected) portraitCapture?.invoke()
        extras?.invoke()
    }
}
