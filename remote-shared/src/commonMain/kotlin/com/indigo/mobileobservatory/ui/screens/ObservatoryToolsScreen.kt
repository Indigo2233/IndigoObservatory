package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_guiding
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_live_stack
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_media
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_plate_solve
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_plate_solve_hint
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_polar_alignment
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_post_stack
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_sequence
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_horizon_profile
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_horizon_profile_hint
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_solar_scan
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_solar_scan_hint
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tool_unavailable
import com.indigo.mobileobservatory.remote.shared.resources.observatory_tools_title
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryToolsScreen(
    onOpenPlateSolve: () -> Unit,
    onOpenPolarAlignment: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenPlayer: () -> Unit,
    showSequenceEntry: Boolean,
    onOpenSequence: () -> Unit,
    onOpenStacking: () -> Unit = {},
    onOpenLiveStacking: () -> Unit = {},
    onOpenSolarScan: () -> Unit = {},
    onOpenHorizonProfile: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    wideLayout: Boolean = false,
    showTitle: Boolean = true,
    scrollable: Boolean = true,
    unavailableKeys: Set<String> = emptySet(),
    plateSolveStatus: String? = null,
    polarStatus: String? = null,
    guideStatus: String? = null,
    playerStatus: String? = null,
    sequenceStatus: String? = null,
    horizonStatus: String? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (scrollable) Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                else Modifier
            )
            .padding(vertical = 8.dp)
    ) {
        if (showTitle) {
            Text(
                text = stringResource(Res.string.observatory_tools_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        val unavailable = stringResource(Res.string.observatory_tool_unavailable)
        val entries = buildList {
            add(
                ToolEntry(
                    key = "live_stack",
                    title = stringResource(Res.string.observatory_tool_live_stack),
                    detail = null,
                    icon = Icons.Default.Layers,
                    enabled = "live_stack" !in unavailableKeys,
                    onClick = onOpenLiveStacking
                )
            )
            add(
                ToolEntry(
                    key = "post_stack",
                    title = stringResource(Res.string.observatory_tool_post_stack),
                    detail = null,
                    icon = Icons.Default.Layers,
                    enabled = "post_stack" !in unavailableKeys,
                    onClick = onOpenStacking
                )
            )
            add(
                ToolEntry(
                    key = "solar_scan",
                    title = stringResource(Res.string.observatory_tool_solar_scan),
                    detail = stringResource(Res.string.observatory_tool_solar_scan_hint),
                    icon = Icons.Default.WbSunny,
                    enabled = "solar_scan" !in unavailableKeys,
                    onClick = onOpenSolarScan
                )
            )
            val horizonEnabled = onOpenHorizonProfile != null && "horizon_profile" !in unavailableKeys
            add(
                ToolEntry(
                    key = "horizon_profile",
                    title = stringResource(Res.string.observatory_tool_horizon_profile),
                    detail = horizonStatus ?: if (horizonEnabled) {
                        stringResource(Res.string.observatory_tool_horizon_profile_hint)
                    } else {
                        null
                    },
                    icon = Icons.Outlined.Landscape,
                    enabled = horizonEnabled,
                    onClick = { onOpenHorizonProfile?.invoke() }
                )
            )
            add(
                ToolEntry(
                    key = "plate_solve",
                    title = stringResource(Res.string.observatory_tool_plate_solve),
                    detail = plateSolveStatus
                        ?: stringResource(Res.string.observatory_tool_plate_solve_hint),
                    icon = Icons.Default.Search,
                    enabled = "plate_solve" !in unavailableKeys,
                    onClick = onOpenPlateSolve
                )
            )
            add(
                ToolEntry(
                    key = "polar",
                    title = stringResource(Res.string.observatory_tool_polar_alignment),
                    detail = polarStatus,
                    icon = Icons.Default.Explore,
                    enabled = "polar" !in unavailableKeys,
                    onClick = onOpenPolarAlignment
                )
            )
            add(
                ToolEntry(
                    key = "guide",
                    title = stringResource(Res.string.observatory_tool_guiding),
                    detail = guideStatus,
                    icon = Icons.Default.PlayCircle,
                    enabled = "guide" !in unavailableKeys,
                    onClick = onOpenGuide
                )
            )
            add(
                ToolEntry(
                    key = "player",
                    title = stringResource(Res.string.observatory_tool_media),
                    detail = playerStatus,
                    icon = Icons.Default.Movie,
                    enabled = "player" !in unavailableKeys,
                    onClick = onOpenPlayer
                )
            )
            if (showSequenceEntry) {
                add(
                    ToolEntry(
                        key = "sequence",
                        title = stringResource(Res.string.observatory_tool_sequence),
                        detail = sequenceStatus,
                        icon = Icons.Default.Description,
                        enabled = "sequence" !in unavailableKeys,
                        onClick = onOpenSequence
                    )
                )
            }
        }

        if (wideLayout) {
            entries.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { entry ->
                        ToolRow(
                            entry = entry,
                            unavailableText = unavailable,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (row.size == 1) {
                        Box(Modifier.weight(1f))
                    }
                }
            }
        } else {
            entries.forEach { entry ->
                ToolRow(entry = entry, unavailableText = unavailable)
            }
        }
    }
}

private data class ToolEntry(
    val key: String,
    val title: String,
    val detail: String?,
    val icon: ImageVector,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun ToolRow(
    entry: ToolEntry,
    unavailableText: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .testTag("tool-${entry.key}")
                .clickable(enabled = entry.enabled, onClick = entry.onClick)
                .semantics { contentDescription = entry.title }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = entry.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (entry.enabled) 1f else 0.4f
                ),
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(
                        alpha = if (entry.enabled) 1f else 0.5f
                    )
                )
                val detail = entry.detail ?: if (!entry.enabled) unavailableText else null
                detail?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        HorizontalDivider(Modifier.padding(start = 54.dp))
    }
}
