package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.indigo.mobileobservatory.camera.FocusIssue
import com.indigo.mobileobservatory.camera.FocusTarget
import com.indigo.mobileobservatory.camera.PreviewFrame
import com.indigo.mobileobservatory.ui.components.LivePreview
import com.indigo.mobileobservatory.ui.components.PreviewFocusIssue
import com.indigo.mobileobservatory.ui.components.PreviewFocusReading
import com.indigo.mobileobservatory.ui.components.PreviewFocusSelection
import com.indigo.mobileobservatory.ui.components.PreviewFocusTarget
import com.indigo.mobileobservatory.ui.components.focusSelectionBox
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.ui.viewmodel.PlanetCaptureUi

internal data class AndroidCaptureFocusBinding(
    val host: CaptureFocusHost,
    val panelSize: IntSize
)

/** Native focus data source and preview gestures mapped into the shared capture page. */
@Composable
internal fun rememberAndroidCaptureFocus(
    viewModel: CameraViewModel,
    frame: PreviewFrame?,
    autoExposure: Boolean
): AndroidCaptureFocusBinding {
    val focusAssistEnabled by viewModel.focusAssistEnabled.collectAsStateWithPageLifecycle()
    val trace by viewModel.focusTrace.collectAsStateWithPageLifecycle()
    val width = frame?.sourceWidth ?: 0
    val height = frame?.sourceHeight ?: 0
    val selected = trace.selection?.takeIf {
        it.sourceWidth == width && it.sourceHeight == height
    }
    var centerX by rememberSaveable(focusAssistEnabled, width, height) { mutableFloatStateOf(.5f) }
    var centerY by rememberSaveable(focusAssistEnabled, width, height) { mutableFloatStateOf(.5f) }
    var boxSize by rememberSaveable(focusAssistEnabled, width, height) { mutableIntStateOf(1) }
    var target by rememberSaveable(focusAssistEnabled) { mutableStateOf(FocusTarget.STAR) }
    var focusPanelSize by remember { mutableStateOf(IntSize.Zero) }
    val focusBox = if (focusAssistEnabled) {
        selected?.region ?: focusSelectionBox(width, height, centerX, centerY, boxSize)
    } else null
    val effectiveTarget = selected?.target ?: target
    val sharedTarget = if (effectiveTarget == FocusTarget.STAR) PreviewFocusTarget.STAR
    else PreviewFocusTarget.PLANET
    val selection = selected?.let {
        PreviewFocusSelection(it.sourceWidth, it.sourceHeight, it.region, sharedTarget)
    }
    val samples = trace.samples.map {
        PreviewFocusReading(it.detail, it.brightnessPercent, it.issue?.toPreviewIssue())
    }
    val onFocusPosition: ((Float, Float) -> Unit)? = if (focusAssistEnabled && selected == null) {
        { x, y ->
            centerX = x
            centerY = y
        }
    } else null
    val host = CaptureFocusHost(
        enabled = focusAssistEnabled,
        available = true,
        target = sharedTarget,
        plannedRegion = focusBox,
        selection = selection,
        samples = samples,
        autoExposure = autoExposure,
        onToggle = viewModel::toggleFocusAssist,
        onTargetChange = { shared ->
            target = if (shared == PreviewFocusTarget.STAR) FocusTarget.STAR else FocusTarget.PLANET
        },
        onApply = {
            if (focusBox != null) viewModel.applyFocusTarget(width, height, focusBox, target)
        },
        onReselect = viewModel::reselectFocusTarget,
        onResetScale = viewModel::resetFocusScale,
        onDismiss = viewModel::closeFocusAssist,
        onChangeSize = if (selected == null) ({ boxSize = (boxSize + 1) % 3 }) else null,
        onFocusPosition = onFocusPosition,
        onPanelSizeChanged = { focusPanelSize = it }
    )
    return AndroidCaptureFocusBinding(host, focusPanelSize)
}

/** Native frame renderer: LivePreview owns Android frame decoding gestures and native zoom tiles. */
@Composable
internal fun AndroidCapturePreview(
    viewModel: CameraViewModel,
    frame: PreviewFrame?,
    tracking: PlanetCaptureUi,
    view: CapturePreviewHostState,
    focusPanelSize: IntSize,
    modifier: Modifier = Modifier
) {
    val geometryMatches = frame?.sourceWidth == tracking.width && frame?.sourceHeight == tracking.height
    LivePreview(
        bitmap = frame?.bitmap,
        flipH = view.flipH,
        flipV = view.flipV,
        rotationDeg = view.rotation,
        resetTrigger = view.fitTrigger,
        nativeTrigger = view.actualPixelsTrigger,
        nativeSourceSize = frame?.let { IntSize(it.sourceWidth, it.sourceHeight) },
        nativeTile = frame?.nativeTile,
        onNativeRegionChanged = viewModel::setNativePreviewRegion,
        showCenterMarker = view.showCenterMarker,
        trackingWindow = tracking.crop.takeIf { geometryMatches && !view.focusAssistEnabled },
        trackingCenter = tracking.target?.takeIf { geometryMatches }?.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        },
        proposedRoi = view.proposedRoi.takeUnless { view.focusAssistEnabled },
        sourceRoi = view.sourceRoi,
        preferFullWidth = view.preferFullWidth && !view.focusAssistEnabled,
        focusWindow = view.focusWindow,
        focusPanelSize = focusPanelSize,
        onFocusPosition = view.onFocusPosition,
        modifier = modifier
    )
}

private fun FocusIssue.toPreviewIssue(): PreviewFocusIssue = when (this) {
    FocusIssue.NO_SIGNAL -> PreviewFocusIssue.NO_SIGNAL
    FocusIssue.SATURATED -> PreviewFocusIssue.SATURATED
    FocusIssue.INVALID_FRAME -> PreviewFocusIssue.INVALID_FRAME
}
