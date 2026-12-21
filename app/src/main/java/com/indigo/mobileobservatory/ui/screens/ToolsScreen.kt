package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun ToolsScreen(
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
    plateSolveStatus: String? = null,
    polarStatus: String? = null,
    guideStatus: String? = null,
    playerStatus: String? = null,
    sequenceStatus: String? = null,
    horizonStatus: String? = null,
) {
    ObservatoryToolsScreen(
        onOpenPlateSolve = onOpenPlateSolve,
        onOpenPolarAlignment = onOpenPolarAlignment,
        onOpenGuide = onOpenGuide,
        onOpenPlayer = onOpenPlayer,
        showSequenceEntry = showSequenceEntry,
        onOpenSequence = onOpenSequence,
        onOpenStacking = onOpenStacking,
        onOpenLiveStacking = onOpenLiveStacking,
        onOpenSolarScan = onOpenSolarScan,
        onOpenHorizonProfile = onOpenHorizonProfile,
        modifier = modifier,
        wideLayout = wideLayout,
        plateSolveStatus = plateSolveStatus,
        polarStatus = polarStatus,
        guideStatus = guideStatus,
        playerStatus = playerStatus,
        sequenceStatus = sequenceStatus,
        horizonStatus = horizonStatus
    )
}
