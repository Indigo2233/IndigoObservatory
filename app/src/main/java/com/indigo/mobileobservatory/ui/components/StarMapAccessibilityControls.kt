package com.indigo.mobileobservatory.ui.components

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.screens.MainCenterConfirmation
import com.indigo.mobileobservatory.ui.screens.MainCenterSettings

@Composable
fun StarMapBackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(
            Icons.Default.ArrowBack,
            contentDescription = stringResource(R.string.back_to_mount)
        )
    }
}

@Composable
fun StarMapPrecisionGotoConfirmation(
    targetName: String,
    coordinates: String,
    toleranceArcmin: Double,
    onConfirm: (MainCenterSettings?) -> Unit,
    onDismiss: () -> Unit,
    sync: Boolean,
    enabled: Boolean,
    hostDefaultsOnly: Boolean = false
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE) }
    val initial = remember(prefs) {
        MainCenterSettings(
            prefs.getFloat("precision_exposure_us", 5_000_000f),
            prefs.getFloat("precision_search_radius_deg", 30f),
            prefs.getFloat("precision_gain", 0f).takeIf { prefs.contains("precision_gain") },
            prefs.getFloat("plate_focal_length_mm", 0f).takeIf { it > 0f },
            prefs.getBoolean("precision_blind_fallback", true)
        )
    }
    MainCenterConfirmation(targetName, coordinates, toleranceArcmin, initial, sync, enabled,
        hostDefaultsOnly = hostDefaultsOnly,
        onConfirm = { settings ->
            if (!hostDefaultsOnly) prefs.edit().putFloat("precision_exposure_us", settings.exposureUs)
                .putFloat("precision_search_radius_deg", settings.searchRadius)
                .putFloat("plate_focal_length_mm", requireNotNull(settings.focal))
                .putBoolean("precision_blind_fallback", settings.blindFallback).apply {
                    val gain = settings.gain
                    if (gain == null) remove("precision_gain") else putFloat("precision_gain", gain)
                }.apply()
            onConfirm(settings.takeUnless { hostDefaultsOnly })
        }, onDismiss = onDismiss)
}
