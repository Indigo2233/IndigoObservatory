package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.ui.components.RemoteCaptureImage
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi

/**
 * Remote/Web session adapter for [ObservatoryCapturePage].
 *
 * Only the delivered frame renderer and Host chart/fullscreen hooks are bound here.
 * Control bars, preview tools, menus, record controls and capture state live in
 * the shared page.
 */
@Composable
fun ObservatoryCaptureScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    portrait: Boolean = false,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    extrasSlot: (@Composable () -> Unit)? = null,
    previewImage: ImageBitmap? = state.preview,
    previewImageSlot: (@Composable () -> ImageBitmap?)? = null,
    charts: @Composable (image: Boolean, device: Boolean) -> Unit = { _, _ -> },
    histogramSlot: (@Composable (Modifier, Boolean) -> Unit)? = null,
    coolingChartSlot: (@Composable () -> Unit)? = null,
    onOpenSolarReconstruction: () -> Unit = actions.navigation::openSolarScan,
    onOpenFullscreen: (ImageBitmap) -> Unit = {}
) {
    val image = if (previewImageSlot != null) previewImageSlot() else previewImage
    val platform = CapturePagePlatform(
        previewImage = image,
        previewAvailable = image != null,
        histogram = histogramSlot,
        coolingChart = coolingChartSlot,
        extras = extrasSlot,
        onOpenFullscreen = { bitmap -> onOpenFullscreen(bitmap) },
        charts = charts,
        showInlineCameraCandidates = true,
        showPreviewReadout = true
    )
    ObservatoryCapturePage(
        state = state,
        actions = actions,
        portrait = portrait,
        modifier = modifier,
        platform = platform,
        onOpenSolarReconstruction = onOpenSolarReconstruction,
        preview = { view, previewModifier ->
            if (previewSlot != null) {
                previewSlot(previewModifier, image)
            } else if (image != null) {
                RemoteCaptureImage(
                    image = image,
                    planet = state.camera.planet,
                    flipH = view.flipH,
                    flipV = view.flipV,
                    rotation = view.rotation,
                    actualPixels = view.actualPixels,
                    reset = view.fitTrigger + view.actualPixelsTrigger,
                    showCenterMarker = view.showCenterMarker,
                    roi = view.proposedRoi,
                    source = view.sourceRoi,
                    focusWindow = view.focusWindow,
                    modifier = previewModifier
                )
            } else {
                Box(previewModifier, contentAlignment = Alignment.Center) {
                    CaptureWaitingFrame()
                }
            }
        }
    )
}
