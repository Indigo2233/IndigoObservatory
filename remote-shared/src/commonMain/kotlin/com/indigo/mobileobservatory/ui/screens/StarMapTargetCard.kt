package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

/**
 * Shared target card moved from the Android star map. Platform-specific
 * controls and progress use the optional content slots without duplicating the
 * card shell or the GOTO/Sync/Precision actions.
 */
@Composable
fun StarMapTargetCard(
    target: ObservatoryTargetUi,
    mountConnected: Boolean,
    canGoto: Boolean,
    canSync: Boolean,
    showDetails: Boolean,
    onToggleDetails: () -> Unit,
    onDismiss: () -> Unit,
    onGoto: () -> Unit,
    onSync: () -> Unit,
    onPrecisionGoto: () -> Unit,
    supportsGoto: Boolean = canGoto,
    supportsSync: Boolean = canSync,
    coordinatesText: String? = null,
    showCatalogMeta: Boolean = true,
    showConnectMountHint: Boolean = false,
    onPushTo: (() -> Unit)? = null,
    pushToTonal: Boolean = false,
    onUseCapture: (() -> Unit)? = null,
    useCaptureEnabled: Boolean = false,
    onAddToSequence: (() -> Unit)? = null,
    sequenceEnabled: Boolean = false,
    detailsContent: (@Composable ColumnScope.() -> Unit)? = null,
    progressContent: (@Composable ColumnScope.() -> Unit)? = null,
    detailsFooterContent: (@Composable ColumnScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val expandDescription = stringResource(Res.string.expand_target_details)
    val coordinateLabel = coordinatesText ?: if (!target.hasPosition) "—" else
        "${formatRa(target.raHours)}  ${formatDec(target.decDegrees)}  ${target.frame}"
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(10.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    target.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onToggleDetails)
                        .semantics { contentDescription = expandDescription }
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, stringResource(Res.string.close))
                }
            }
            if (onPushTo != null) {
                if (pushToTonal) {
                    FilledTonalButton(
                        onClick = onPushTo,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(stringResource(Res.string.push_to_title))
                    }
                } else {
                    Button(
                        onClick = onPushTo,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(stringResource(Res.string.push_to_title))
                    }
                }
            }
            if (mountConnected && (supportsGoto || supportsSync)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (supportsGoto) {
                        Button(
                            enabled = canGoto,
                            onClick = onGoto,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minWidth = 0.dp),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                stringResource(Res.string.goto_label),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                        }
                    }
                    if (supportsSync) {
                        FilledTonalButton(
                            enabled = canSync,
                            onClick = onSync,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minWidth = 0.dp),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                stringResource(Res.string.sync_label),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                        }
                    }
                }
                if (supportsGoto) {
                    OutlinedButton(
                        enabled = canGoto,
                        onClick = onPrecisionGoto,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            stringResource(Res.string.precision_goto_label),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (onUseCapture != null) {
                FilledTonalButton(
                    onClick = onUseCapture,
                    enabled = useCaptureEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(Res.string.observatory_sky_use_capture))
                }
            }
            if (onAddToSequence != null) {
                TextButton(
                    onClick = onAddToSequence,
                    enabled = sequenceEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(Res.string.observatory_sky_add_sequence))
                }
            }
            if (showDetails) {
                detailsContent?.invoke(this)
            }
            TextButton(
                onClick = onToggleDetails,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(
                        if (showDetails) Res.string.wf_star_map_hide_details
                        else Res.string.wf_star_map_target_details
                    )
                )
            }
            progressContent?.invoke(this)
            if (mountConnected && supportsGoto && !supportsSync) {
                Text(
                    stringResource(Res.string.mount_sync_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            if (!mountConnected && (showDetails || showConnectMountHint)) {
                Text(
                    stringResource(Res.string.connect_mount_for_goto),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            if (showDetails) {
                if (showCatalogMeta) {
                    Text(
                        "${target.type} · ${target.id}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    coordinateLabel,
                    style = MaterialTheme.typography.bodySmall
                )
                detailsFooterContent?.invoke(this)
            }
        }
    }
}
