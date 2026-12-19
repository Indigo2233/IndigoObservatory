package com.indigo.mobileobservatory.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import com.indigo.mobileobservatory.R

@Composable
fun FullscreenImageViewer(
    bitmap: Bitmap,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialRotationDeg: Int = 0
) {
    BackHandler(onBack = onDismiss)
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    ObservatoryFullscreenImageViewer(
        image = image,
        onDismiss = onDismiss,
        rotateDescription = stringResource(R.string.stack_fullscreen_rotate),
        closeDescription = stringResource(R.string.close),
        modifier = modifier,
        initialRotationDeg = initialRotationDeg
    )
}
