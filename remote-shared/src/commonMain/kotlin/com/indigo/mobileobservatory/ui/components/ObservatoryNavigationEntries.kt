package com.indigo.mobileobservatory.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_capture
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_capture_short
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_equipment
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_equipment_short
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_media
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_media_short
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_star_map
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_star_map_short
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_tools
import com.indigo.mobileobservatory.remote.shared.resources.observatory_nav_tools_short
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import org.jetbrains.compose.resources.stringResource

@Composable
fun observatoryNavigationEntries(): List<ObservatoryNavEntry> = listOf(
    ObservatoryNavEntry(
        key = ObservatoryWorkspace.STAR_MAP.name,
        label = stringResource(Res.string.observatory_nav_star_map),
        icon = Icons.Default.Star,
        shortLabel = stringResource(Res.string.observatory_nav_star_map_short)
    ),
    ObservatoryNavEntry(
        key = ObservatoryWorkspace.CAPTURE.name,
        label = stringResource(Res.string.observatory_nav_capture),
        icon = Icons.Default.CameraAlt,
        shortLabel = stringResource(Res.string.observatory_nav_capture_short)
    ),
    ObservatoryNavEntry(
        key = ObservatoryWorkspace.MEDIA.name,
        label = stringResource(Res.string.observatory_nav_media),
        icon = Icons.Default.PhotoLibrary,
        shortLabel = stringResource(Res.string.observatory_nav_media_short)
    ),
    ObservatoryNavEntry(
        key = ObservatoryWorkspace.EQUIPMENT.name,
        label = stringResource(Res.string.observatory_nav_equipment),
        icon = Icons.Default.Build,
        shortLabel = stringResource(Res.string.observatory_nav_equipment_short)
    ),
    ObservatoryNavEntry(
        key = ObservatoryWorkspace.TOOLS.name,
        label = stringResource(Res.string.observatory_nav_tools),
        icon = Icons.Default.Widgets,
        shortLabel = stringResource(Res.string.observatory_nav_tools_short)
    )
)
