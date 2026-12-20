package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.camera.TempHistoryPoint
import com.indigo.mobileobservatory.ui.components.PreviewFocusReading
import com.indigo.mobileobservatory.ui.components.PreviewFocusSelection
import com.indigo.mobileobservatory.ui.components.PreviewFocusTarget
import com.indigo.mobileobservatory.ui.model.ObservatoryVirtualObservationUi

/** Render state passed to the platform frame renderer. Overlays and menus stay in the shared page. */
data class CapturePreviewHostState(
    val flipH: Boolean,
    val flipV: Boolean,
    val rotation: Int,
    val showCenterMarker: Boolean,
    val proposedRoi: Roi?,
    val sourceRoi: Roi,
    val focusWindow: Roi?,
    val focusAssistEnabled: Boolean,
    val actualPixels: Boolean,
    val fitTrigger: Int,
    val actualPixelsTrigger: Int,
    val preferFullWidth: Boolean,
    val onFocusPosition: ((Float, Float) -> Unit)?
)

/**
 * Optional native focus data source. Remote sessions leave this null and use
 * LocalPreviewFocusMeter with PreviewFocusAssistSession inside the shared page.
 */
data class CaptureFocusHost(
    val enabled: Boolean,
    val available: Boolean,
    val target: PreviewFocusTarget,
    val plannedRegion: Roi?,
    val selection: PreviewFocusSelection?,
    val samples: List<PreviewFocusReading>,
    val autoExposure: Boolean,
    val onToggle: () -> Unit,
    val onTargetChange: (PreviewFocusTarget) -> Unit,
    val onApply: () -> Unit,
    val onReselect: () -> Unit,
    val onResetScale: () -> Unit,
    val onDismiss: () -> Unit,
    val onChangeSize: (() -> Unit)?,
    val onFocusPosition: ((Float, Float) -> Unit)? = null,
    val onPanelSizeChanged: (IntSize) -> Unit = {}
)

/**
 * Small platform slots only: frame rendering, charts, device picker, Android-only
 * dialogs and session hooks. Control bars, menus, record controls and their state
 * orchestration remain in [ObservatoryCapturePage].
 */
data class CapturePagePlatform(
    val previewImage: ImageBitmap? = null,
    val previewAvailable: Boolean = previewImage != null,
    val notice: String? = null,
    val histogram: (@Composable (Modifier, Boolean) -> Unit)? = null,
    val coolingChart: (@Composable () -> Unit)? = null,
    val tempHistory: List<TempHistoryPoint> = emptyList(),
    val roiBudgetControls: (@Composable () -> Unit)? = null,
    val cameraPicker: (@Composable () -> Unit)? = null,
    val extras: (@Composable () -> Unit)? = null,
    val focus: CaptureFocusHost? = null,
    val cfaDialog: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    val onOpenCfaSettings: (() -> Unit)? = null,
    val onOpenFullscreen: ((ImageBitmap) -> Unit)? = null,
    val onChooseTarget: (() -> Unit)? = null,
    val onSolveCurrentFrame: (() -> Unit)? = null,
    val solveCurrentFrameBusy: Boolean = false,
    val onRequestConnect: (() -> Unit)? = null,
    val onPanelVisibilityChanged: (Boolean) -> Unit = {},
    val dismissPanelOnBack: Boolean = false,
    val onFlipH: (() -> Unit)? = null,
    val onFlipV: (() -> Unit)? = null,
    val onRotation: ((Int) -> Unit)? = null,
    val charts: (@Composable (Boolean, Boolean) -> Unit)? = null,
    val virtualObservationOverride: ObservatoryVirtualObservationUi? = null,
    val solarPixelFormat: String? = null,
    val showInlineCameraCandidates: Boolean = false,
    val showPreviewReadout: Boolean = false
)
