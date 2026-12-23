package com.indigo.mobileobservatory.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Red-night aware palette shared by the Android AR horizon scanner and profile summary. */
data class HorizonScanColors(
    val backdrop: Color,
    val overlaySurface: Color,
    val overlayStrongSurface: Color,
    val onOverlay: Color,
    val accent: Color,
    val accentMuted: Color,
    val selectedContainer: Color,
    val selectedContent: Color,
    val errorContainer: Color,
    val errorContent: Color,
    val cautionContainer: Color,
    val cautionContent: Color,
    val infoContainer: Color,
    val infoContent: Color,
    val successContainer: Color,
    val successContent: Color,
    val ready: Color,
    val warning: Color
)

@Composable
fun horizonScanColors(): HorizonScanColors {
    val scheme = MaterialTheme.colorScheme
    val status = ObservatoryTheme.colors.status
    return HorizonScanColors(
        backdrop = scheme.background,
        overlaySurface = scheme.background.copy(alpha = 0.70f),
        overlayStrongSurface = scheme.surfaceVariant.copy(alpha = 0.88f),
        onOverlay = scheme.onBackground,
        accent = scheme.primary,
        accentMuted = scheme.onSurfaceVariant,
        selectedContainer = scheme.primaryContainer,
        selectedContent = scheme.onPrimaryContainer,
        errorContainer = scheme.errorContainer,
        errorContent = scheme.onErrorContainer,
        cautionContainer = scheme.tertiaryContainer,
        cautionContent = scheme.onTertiaryContainer,
        infoContainer = scheme.secondaryContainer,
        infoContent = scheme.onSecondaryContainer,
        successContainer = scheme.primaryContainer,
        successContent = scheme.onPrimaryContainer,
        ready = status.ready,
        warning = status.active
    )
}
