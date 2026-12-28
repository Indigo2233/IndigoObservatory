@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun GuideWorkbench(
    connected: Boolean, exposing: Boolean, exposureRequested: Boolean, running: Boolean,
    calibrating: Boolean, autoStarting: Boolean, writing: Boolean, hasStars: Boolean,
    selected: Boolean, writable: Boolean = true, settingsEnabled: Boolean = true,
    onBack: () -> Unit, onDevices: () -> Unit, onSettings: () -> Unit,
    setExposureRunning: (Boolean) -> Unit, autoSelect: () -> Unit, onGuiding: (Boolean) -> Unit,
    preview: @Composable (Modifier) -> Unit, diagnostics: @Composable (Dp) -> Unit
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 480.dp
            val busy = running || calibrating || autoStarting
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp).testTag("guide-toolbar"),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val button = Modifier.align(Alignment.CenterVertically)
                ObservatoryBackButton(onBack = onBack, modifier = button)
                GuideAction(Res.string.gw_devices, Icons.Default.Link, true, button, stacked) { onDevices() }
                GuideAction(if (exposing || exposureRequested) Res.string.gw_stop_exposure else Res.string.gw_start_exposure,
                    if (exposing || exposureRequested) Icons.Default.Stop else Icons.Default.Loop, writable && connected,
                    button.testTag("guide-exposure"), stacked) {
                    setExposureRunning(!(exposing || exposureRequested))
                }
                GuideAction(Res.string.gw_auto_select, Icons.Default.StarBorder,
                    writable && connected && !busy && !writing && hasStars,
                    button.testTag("guide-auto-select"), stacked, autoSelect)
                GuideAction(when {
                    calibrating -> Res.string.gw_stop_calibration
                    busy -> Res.string.gw_stop_guiding
                    else -> Res.string.gw_start_guiding
                }, if (busy) Icons.Default.Stop else Icons.Default.GpsFixed,
                    writable && (busy || connected && exposing && selected && !writing),
                    button.testTag("guide-start-stop"), stacked) {
                    onGuiding(!busy)
                }
                // Settings remain usable when only guide camera settings are available.
                GuideAction(Res.string.observatory_settings, Icons.Default.Settings,
                    settingsEnabled, button, stacked) { onSettings() }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val landscape = maxWidth >= 480.dp && maxWidth > maxHeight
            val diagnosticsWidth = (maxWidth * .36f).coerceIn(228.dp, 320.dp)
            val plotHeight = (maxHeight * if (landscape) .3f else .14f).coerceIn(64.dp, 96.dp)
            if (landscape) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(diagnosticsWidth).fillMaxHeight()
                        .verticalScroll(rememberScrollState())) {
                        diagnostics(plotHeight)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxWidth())
                    diagnostics(plotHeight)
                }
            }
        }
    }
}

@Composable
private fun GuideAction(label: StringResource, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean,
    modifier: Modifier, stacked: Boolean, action: () -> Unit) {
    TextButton(
        onClick = action, enabled = enabled, modifier = modifier.widthIn(min = 48.dp),
        // A pill can clip the lower corners of the label under the icon.
        shape = RoundedCornerShape(6.dp),
        contentPadding = if (stacked) PaddingValues(0.dp) else ButtonDefaults.TextButtonContentPadding,
    ) {
        if (stacked) {
            Column(
                Modifier.width(IntrinsicSize.Max).padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(icon, null, Modifier.size(18.dp))
                Text(stringResource(label), fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, softWrap = false)
            }
        } else {
            Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
            Text(stringResource(label), fontSize = 13.sp, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
fun GuidePreviewFrame(width: Int?, height: Int?, status: String, modifier: Modifier,
    portrait: Boolean, content: @Composable (Int) -> Unit) {
    var extraTurns by rememberSaveable(portrait) { mutableIntStateOf(0) }
    BoxWithConstraints(modifier) {
        val turnToFit = portrait && width != null && height != null && maxWidth != maxHeight && width != height &&
            (maxWidth > maxHeight) != (width > height)
        val turns = ((if (turnToFit) 1 else 0) + extraTurns) % 4
        content(turns)
        if (status.isNotBlank()) Text(status,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp).widthIn(max = 320.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .84f), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp).testTag("guide-status"),
            color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, lineHeight = 18.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (width != null && height != null) {
            IconButton(onClick = { extraTurns = (extraTurns + 1) % 4 },
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .84f), MaterialTheme.shapes.small)
                    .testTag("guide-rotate-preview").semantics { stateDescription = "${turns * 90}°" }) {
                Icon(Icons.Default.RotateRight, stringResource(Res.string.gw_rotate_preview),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
