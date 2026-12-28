package com.indigo.mobileobservatory.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.indigo.mobileobservatory.R
import java.util.Locale

/**
 * Independent Host settings panel for Live broadcast. It owns only UI state
 * and callbacks, so it can be wired after the Host API is available.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteLiveBroadcastSettingsPanel(
    state: RemoteLiveBroadcastUiState,
    callbacks: RemoteLiveBroadcastCallbacks = RemoteLiveBroadcastCallbacks(),
    modifier: Modifier = Modifier,
    qrSlot: (@Composable (url: String, contentDescription: String) -> Unit)? = null
) {
    fun edit(transform: (RemoteLiveBroadcastDraft) -> RemoteLiveBroadcastDraft) {
        if (state.configEditable) callbacks.onDraftChange(transform(state.draft).bounded())
    }

    Card(
        modifier = modifier.fillMaxWidth().testTag("remote-live-broadcast-panel")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.remote_live_broadcast_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                ViewersStatusBadge(state.status, state.busy)
            }

            if (state.permissionDenied) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            stringResource(R.string.remote_live_broadcast_permission),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        val openPermissionSettings = callbacks.onOpenPermissionSettings
                        if (openPermissionSettings != null) {
                            OutlinedButton(
                                onClick = openPermissionSettings,
                                modifier = Modifier.testTag("remote-live-open-settings"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(stringResource(R.string.remote_live_broadcast_open_settings))
                            }
                        }
                    }
                }
            }

            state.errorMessage?.takeIf(String::isNotBlank)?.let { message ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(message, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(
                            onClick = { callbacks.onDismissError() },
                            modifier = Modifier.testTag("remote-live-dismiss-error")
                        ) {
                            Text(stringResource(R.string.remote_live_broadcast_error_dismiss))
                        }
                    }
                }
            }

            Text(
                stringResource(R.string.remote_live_broadcast_source),
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                RemoteLiveBroadcastSourceMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.draft.sourceMode == mode,
                        enabled = state.configEditable,
                        onClick = { edit { it.copy(sourceMode = mode) } },
                        label = { Text(sourceLabel(mode)) },
                        modifier = Modifier.testTag("remote-live-source-${mode.name.lowercase()}"),
                        shape = MaterialTheme.shapes.small
                    )
                }
            }

            OutlinedTextField(
                value = state.draft.title,
                onValueChange = { value -> edit { it.copy(title = value) } },
                enabled = state.configEditable,
                singleLine = true,
                label = { Text(stringResource(R.string.remote_live_broadcast_title_label)) },
                supportingText = { Text("${state.draft.title.length}/$REMOTE_LIVE_TITLE_MAX") },
                modifier = Modifier.fillMaxWidth().testTag("remote-live-title")
            )
            OutlinedTextField(
                value = state.draft.objectType,
                onValueChange = { value -> edit { it.copy(objectType = value) } },
                enabled = state.configEditable,
                singleLine = true,
                label = { Text(stringResource(R.string.remote_live_broadcast_object_type)) },
                supportingText = { Text("${state.draft.objectType.length}/$REMOTE_LIVE_OBJECT_TYPE_MAX") },
                modifier = Modifier.fillMaxWidth().testTag("remote-live-object-type")
            )
            OutlinedTextField(
                value = state.draft.distance,
                onValueChange = { value -> edit { it.copy(distance = value) } },
                enabled = state.configEditable,
                singleLine = true,
                label = { Text(stringResource(R.string.remote_live_broadcast_distance)) },
                supportingText = { Text("${state.draft.distance.length}/$REMOTE_LIVE_DISTANCE_MAX") },
                modifier = Modifier.fillMaxWidth().testTag("remote-live-distance")
            )
            OutlinedTextField(
                value = state.draft.description,
                onValueChange = { value -> edit { it.copy(description = value) } },
                enabled = state.configEditable,
                maxLines = 5,
                label = { Text(stringResource(R.string.remote_live_broadcast_description)) },
                supportingText = { Text("${state.draft.description.length}/$REMOTE_LIVE_DESCRIPTION_MAX") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp).testTag("remote-live-description")
            )

            LiveBroadcastToggle(
                label = stringResource(R.string.remote_live_broadcast_show_viewers),
                checked = state.draft.showViewerCount,
                enabled = state.configEditable,
                onCheckedChange = { checked -> edit { it.copy(showViewerCount = checked) } },
                modifier = Modifier.testTag("remote-live-show-viewers")
            )
            LiveBroadcastToggle(
                label = stringResource(R.string.remote_live_broadcast_show_stats),
                checked = state.draft.showStackStats,
                enabled = state.configEditable,
                onCheckedChange = { checked -> edit { it.copy(showStackStats = checked) } },
                modifier = Modifier.testTag("remote-live-show-stats")
            )
            LiveBroadcastToggle(
                label = stringResource(R.string.remote_live_broadcast_allow_save),
                checked = state.draft.allowSavePreview,
                enabled = state.configEditable,
                onCheckedChange = { checked -> edit { it.copy(allowSavePreview = checked) } },
                modifier = Modifier.testTag("remote-live-allow-save")
            )
            if (state.configEditable) {
                Text(
                    stringResource(R.string.remote_live_broadcast_start_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            BroadcastControls(state, callbacks)

            if (state.active && (state.showsViewerCount || state.showsStackStats)) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("remote-live-stats")
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (state.showsViewerCount) {
                            Text(
                                stringResource(
                                    R.string.remote_live_broadcast_viewers,
                                    state.viewerCount?.coerceAtLeast(0) ?: 0
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (state.showsStackStats) {
                            Text(
                                stringResource(
                                    R.string.remote_live_broadcast_stack_count,
                                    state.stackCount?.coerceAtLeast(0) ?: 0
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                stringResource(
                                    R.string.remote_live_broadcast_exposure,
                                    formatLiveExposure(state.totalExposureSeconds)
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            LiveBroadcastWatchLink(state, callbacks, qrSlot)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BroadcastControls(
    state: RemoteLiveBroadcastUiState,
    callbacks: RemoteLiveBroadcastCallbacks
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (state.status) {
            RemoteLiveBroadcastUiStatus.STOPPED,
            RemoteLiveBroadcastUiStatus.ERROR -> Button(
                onClick = { callbacks.onStart(state.draft.normalized()) },
                enabled = state.canStart,
                modifier = Modifier.testTag("remote-live-start"),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(R.string.remote_live_broadcast_start))
            }
            RemoteLiveBroadcastUiStatus.LIVE -> Button(
                onClick = { callbacks.onPause() },
                enabled = state.canPause,
                modifier = Modifier.testTag("remote-live-pause"),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(R.string.remote_live_broadcast_pause))
            }
            RemoteLiveBroadcastUiStatus.PAUSED -> Button(
                onClick = { callbacks.onResume() },
                enabled = state.canResume,
                modifier = Modifier.testTag("remote-live-resume"),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(R.string.remote_live_broadcast_resume))
            }
            RemoteLiveBroadcastUiStatus.STARTING,
            RemoteLiveBroadcastUiStatus.STOPPING,
            RemoteLiveBroadcastUiStatus.ROTATING_CODE -> {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        if (state.status != RemoteLiveBroadcastUiStatus.STOPPED &&
            state.status != RemoteLiveBroadcastUiStatus.ERROR
        ) {
            OutlinedButton(
                onClick = { callbacks.onStop() },
                enabled = state.canStop,
                modifier = Modifier.testTag("remote-live-stop"),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(R.string.remote_live_broadcast_stop))
            }
            OutlinedButton(
                onClick = { callbacks.onRotateWatchCode() },
                enabled = state.canRotateCode,
                modifier = Modifier.testTag("remote-live-rotate-code"),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(R.string.remote_live_broadcast_rotate_code))
            }
        }
    }
}

@Composable
private fun LiveBroadcastWatchLink(
    state: RemoteLiveBroadcastUiState,
    callbacks: RemoteLiveBroadcastCallbacks,
    qrSlot: (@Composable (url: String, contentDescription: String) -> Unit)?
) {
    val url = state.visibleWatchUrl
    if (url == null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.remote_live_broadcast_watch_link),
                style = MaterialTheme.typography.labelLarge
            )
            Box(
                modifier = Modifier
                    .size(176.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .testTag("remote-live-qr-placeholder"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(R.string.remote_live_broadcast_qr_placeholder),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }
    val clipboard = LocalClipboardManager.current
    val description = stringResource(R.string.remote_live_broadcast_qr_description)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                stringResource(R.string.remote_live_broadcast_watch_link),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth()
            )
            if (qrSlot != null) {
                qrSlot(url, description)
            } else {
                LiveQrCode(url, description)
            }
            Text(
                text = url,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().testTag("remote-live-watch-url")
            )
            OutlinedButton(
                onClick = {
                    clipboard.setText(AnnotatedString(url))
                    callbacks.onWatchLinkCopied(url)
                },
                modifier = Modifier.testTag("remote-live-copy-link"),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(R.string.remote_live_broadcast_copy_link))
            }
        }
    }
}

@Composable
private fun LiveQrCode(url: String, contentDescription: String) {
    val bitmap = remember(url) { createLiveQrBitmap(url) }
    DisposableEffect(bitmap) {
        onDispose { bitmap?.recycle() }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = Modifier.size(176.dp).testTag("remote-live-qr")
        )
    } else {
        Box(
            modifier = Modifier
                .size(176.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .testTag("remote-live-qr-placeholder"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.remote_live_broadcast_qr_placeholder),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LiveBroadcastToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ViewersStatusBadge(status: RemoteLiveBroadcastUiStatus, busy: Boolean) {
    val text = stringResource(
        when (status) {
            RemoteLiveBroadcastUiStatus.STOPPED -> R.string.remote_live_broadcast_status_stopped
            RemoteLiveBroadcastUiStatus.STARTING -> R.string.remote_live_broadcast_status_starting
            RemoteLiveBroadcastUiStatus.LIVE -> R.string.remote_live_broadcast_status_live
            RemoteLiveBroadcastUiStatus.PAUSED -> R.string.remote_live_broadcast_status_paused
            RemoteLiveBroadcastUiStatus.STOPPING -> R.string.remote_live_broadcast_status_stopping
            RemoteLiveBroadcastUiStatus.ROTATING_CODE -> R.string.remote_live_broadcast_status_rotating
            RemoteLiveBroadcastUiStatus.ERROR -> R.string.remote_live_broadcast_status_error
        }
    )
    val color = when (status) {
        RemoteLiveBroadcastUiStatus.LIVE -> MaterialTheme.colorScheme.tertiaryContainer
        RemoteLiveBroadcastUiStatus.ERROR -> MaterialTheme.colorScheme.errorContainer
        RemoteLiveBroadcastUiStatus.PAUSED,
        RemoteLiveBroadcastUiStatus.STARTING,
        RemoteLiveBroadcastUiStatus.STOPPING,
        RemoteLiveBroadcastUiStatus.ROTATING_CODE -> MaterialTheme.colorScheme.secondaryContainer
        RemoteLiveBroadcastUiStatus.STOPPED -> MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(color = color, shape = RoundedCornerShape(8.dp)) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            }
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun sourceLabel(mode: RemoteLiveBroadcastSourceMode): String = stringResource(
    when (mode) {
        RemoteLiveBroadcastSourceMode.MAIN -> R.string.remote_live_broadcast_source_main
        RemoteLiveBroadcastSourceMode.STACK -> R.string.remote_live_broadcast_source_stack
        RemoteLiveBroadcastSourceMode.COMPARE -> R.string.remote_live_broadcast_source_compare
    }
)

private fun formatLiveExposure(seconds: Double?): String {
    val safe = seconds?.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    return String.format(Locale.US, "%.1f", safe)
}

private fun createLiveQrBitmap(value: String): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        value,
        BarcodeFormat.QR_CODE,
        512,
        512,
        mapOf(EncodeHintType.MARGIN to 2)
    )
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) {
        for (x in 0 until matrix.width) {
            pixels[y * matrix.width + x] =
                if (matrix[x, y]) 0xff000000.toInt() else 0xffffffff.toInt()
        }
    }
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }
}.getOrNull()
