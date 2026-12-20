package com.indigo.mobileobservatory.ui.components

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.indigo.mobileobservatory.camera.FocusIssue
import com.indigo.mobileobservatory.camera.FocusReading
import com.indigo.mobileobservatory.camera.FocusTarget
import com.indigo.mobileobservatory.camera.Roi

/**
 * Android adapter for the shared preview focus assist. Native capture still
 * owns raw-frame sampling, gestures and focuser-bound decisions; the overlay
 * UI and curve layout come from remote-shared.
 */
@Composable
internal fun FocusAssistOverlay(
    bitmap: Bitmap?,
    sourceWidth: Int,
    sourceHeight: Int,
    region: Roi?,
    target: FocusTarget,
    measuring: Boolean,
    samples: List<FocusReading>,
    onTargetChange: (FocusTarget) -> Unit,
    onApply: () -> Unit,
    onReselect: () -> Unit,
    onResetScale: () -> Unit,
    onDismiss: () -> Unit,
    onChangeSize: () -> Unit,
    modifier: Modifier = Modifier,
    autoExposure: Boolean = false
) {
    val sharedTarget = target.toPreviewFocusTarget()
    val selection = if (measuring && region != null && sourceWidth > 0 && sourceHeight > 0) {
        PreviewFocusSelection(sourceWidth, sourceHeight, region, sharedTarget)
    } else null
    SharedFocusAssistOverlay(
        bitmap = bitmap?.asImageBitmap(),
        selection = selection,
        planned = region,
        target = sharedTarget,
        samples = samples.map {
            PreviewFocusReading(it.detail, it.brightnessPercent, it.issue?.toPreviewIssue())
        },
        available = true,
        autoExposure = autoExposure,
        onTargetChange = { onTargetChange(it.toFocusTarget()) },
        onApply = onApply,
        onReselect = onReselect,
        onResetScale = onResetScale,
        onDismiss = onDismiss,
        onChangeSize = onChangeSize,
        modifier = modifier
    )
}

private fun FocusTarget.toPreviewFocusTarget(): PreviewFocusTarget =
    if (this == FocusTarget.STAR) PreviewFocusTarget.STAR else PreviewFocusTarget.PLANET

private fun PreviewFocusTarget.toFocusTarget(): FocusTarget =
    if (this == PreviewFocusTarget.STAR) FocusTarget.STAR else FocusTarget.PLANET

private fun FocusIssue.toPreviewIssue(): PreviewFocusIssue = when (this) {
    FocusIssue.NO_SIGNAL -> PreviewFocusIssue.NO_SIGNAL
    FocusIssue.SATURATED -> PreviewFocusIssue.SATURATED
    FocusIssue.INVALID_FRAME -> PreviewFocusIssue.INVALID_FRAME
}
