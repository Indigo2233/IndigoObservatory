package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.MountSlewRate
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.CaptureMountPad
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

enum class SolarTab {
    HARDWARE,
    RECONSTRUCT,
    HISTORY
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedSolarTabs(tab: SolarTab, visibleTabs: List<SolarTab>, locked: Boolean, selectTab: (SolarTab) -> Unit) {
    PrimaryTabRow(selectedTabIndex = visibleTabs.indexOf(tab).coerceAtLeast(0)) {
        visibleTabs.forEach { item ->
            Tab(
                selected = tab == item,
                enabled = tab == item || !locked,
                onClick = { selectTab(item) },
                text = { Text(stringResource(when (item) {
                    SolarTab.HARDWARE -> Res.string.solar_hardware_tab
                    SolarTab.RECONSTRUCT -> Res.string.solar_scan_reconstruct
                    SolarTab.HISTORY -> Res.string.solar_history
                })) }
            )
        }
    }
}

enum class SolarDemoPhase { READY, PREPARE, RECORD, TIMED }

/** All actions are local. The demo never receives a live device or a transport. */
@Composable
fun SharedSolarDemo(
    demoPhase: SolarDemoPhase,
    onDemoPhase: (SolarDemoPhase) -> Unit,
    onToggleDemo: () -> Unit,
    foreground: Boolean,
    preview: @Composable (Float, Float, Int) -> Unit = { x, y, _ -> DemoSpectrum(x, y) }
) {
    var demoRate by rememberSaveable { mutableStateOf(MountSlewRate.RATE_16X) }
    var demoDirection by remember { mutableStateOf<MountDirection?>(null) }
    var demoX by rememberSaveable { mutableStateOf(0.65f) }
    var demoY by rememberSaveable { mutableStateOf(0f) }
    LaunchedEffect(demoDirection, demoPhase, demoRate, foreground) {
        val direction = demoDirection ?: return@LaunchedEffect
        if (!foreground) return@LaunchedEffect
        val step = if (demoRate == MountSlewRate.RATE_24X) 0.055f else 0.026f
        while (isActive) {
            delay(40)
            when (direction) {
                MountDirection.EAST -> demoX = (demoX + step).coerceAtMost(1.3f)
                MountDirection.WEST -> demoX = (demoX - step).coerceAtLeast(-1.3f)
                MountDirection.NORTH -> demoY = (demoY + step).coerceAtMost(0.7f)
                MountDirection.SOUTH -> demoY = (demoY - step).coerceAtLeast(-0.7f)
            }
            if (demoPhase == SolarDemoPhase.TIMED && abs(demoX) >= 1.3f) break
        }
    }
    LaunchedEffect(demoPhase, foreground) {
        if (demoPhase != SolarDemoPhase.TIMED || !foreground) demoDirection = null
    }
    val manual = demoPhase == SolarDemoPhase.RECORD
    val ready = { onDemoPhase(SolarDemoPhase.READY) }
    SharedSolarHardwareTab(
        state = ObservatorySolarScanUi(
            hardwareActive = manual || demoPhase == SolarDemoPhase.TIMED,
            manualTrialRecording = manual,
            manualTrialPreparing = demoPhase == SolarDemoPhase.PREPARE
        ),
        actions = SolarHardwareActions(
            onSetTracking = {}, onRateChange = { demoRate = it }, onCancel = ready,
            onFinishTrial = ready, onStartManual = { onDemoPhase(SolarDemoPhase.RECORD) },
            onFinishManual = ready, onSlitMode = {},
            onTrial = { direction ->
                demoX = if (direction == MountDirection.WEST) 1.2f else -1.2f
                demoDirection = direction
                onDemoPhase(SolarDemoPhase.TIMED)
            },
            onPrepareManual = { onDemoPhase(SolarDemoPhase.PREPARE) },
            onTest = {}, onCenter = {}, onRepeat = { _, _ -> },
            onToggleDemo = onToggleDemo, onLeavePreparation = ready
        ),
        cameraConnected = true, paused = false, hasPreview = true, recording = false,
        finalizing = false, mountAvailable = true, trackingRate = "SOLAR", rate = demoRate,
        mountBusy = false, motionActive = false, stopping = false, canSync = false,
        foreground = foreground, demonstration = true, demoMoving = demoDirection != null,
        preview = { reset -> preview(demoX, demoY, reset) },
        positionMount = { _, raOnly, modifier ->
            CaptureMountPad(demoRate, enabled = true,
                onMoveStart = { demoDirection = it }, onMoveStop = { if (demoDirection == it) demoDirection = null },
                onRateChange = null, raOnly = raOnly, modifier = modifier)
        }
    )
}

// Draw the demo strip in the browser. Never produce or save a synthetic camera frame.
@Composable
private fun DemoSpectrum(ra: Float, dec: Float) {
    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
        Canvas(Modifier.aspectRatio(320f / 96f)) {
            val width = size.width * (1.35f - abs(ra)).coerceIn(0f, .8f)
            val start = size.width * (.5f + dec * .25f) - width / 2
            drawRect(Brush.verticalGradient(listOf(Color.Black, Color.LightGray, Color.Black)),
                Offset(start, 0f), Size(width, size.height))
            for (band in listOf(25f, 48f, 66f)) {
                drawRect(Color.Black.copy(alpha = if (band == 48f) .7f else .35f),
                    Offset(start, size.height * band / 96f), Size(width, size.height / 40f))
            }
        }
    }
}
