package com.indigo.mobileobservatory.ui.screens

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asImageBitmap
import com.indigo.mobileobservatory.stacking.BackgroundParameters

@Composable
internal fun BackgroundEditor(bitmap: Bitmap?, initial: BackgroundParameters,
    onDismiss: () -> Unit, onApply: (BackgroundParameters) -> Unit) {
    SharedBackgroundEditor(bitmap?.asImageBitmap(), initial, onDismiss, onApply)
}
