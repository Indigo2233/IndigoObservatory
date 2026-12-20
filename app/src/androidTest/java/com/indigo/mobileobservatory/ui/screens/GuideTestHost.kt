package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.indigo.mobileobservatory.guide.GuideDisplayFrame
import com.indigo.mobileobservatory.guide.GuideStar

/**
 * Instrumentation-test hosts for the shared guide preview components. Production
 * GuideScreen composes GuidePage directly; these wrappers only adapt Android
 * bitmaps for existing pixel and gesture tests.
 */
@Composable
internal fun GuidePreview(
    frame: GuideDisplayFrame?,
    references: List<GuideStar>,
    onSelect: (Float, Float) -> Unit,
    status: String,
    modifier: Modifier,
    active: Boolean,
    portrait: Boolean
) {
    GuidePreviewFrame(frame?.width, frame?.height, status, modifier, portrait) { turns ->
        GuideImage(frame, references, onSelect, Modifier.fillMaxSize(), active, turns)
    }
}

@Composable
internal fun GuideImage(
    frame: GuideDisplayFrame?,
    references: List<GuideStar>,
    onSelect: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    quarterTurns: Int = 0
) {
    SharedGuideImage(
        frame?.let { GuideImageUi(it.bitmap.asImageBitmap(), it.width, it.height, it.stars, it.primary) },
        references,
        onSelect,
        modifier,
        active,
        quarterTurns
    ) { enabled, reset -> BackHandler(enabled, reset) }
}
