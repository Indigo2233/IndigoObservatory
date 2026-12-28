package com.indigo.mobileobservatory.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

private val AstroDarkColorScheme = darkColorScheme(
    primary = Color(0xFF1F4E9E),
    onPrimary = Color(0xFFE6EEFA),
    primaryContainer = Color(0xFF11223D),
    onPrimaryContainer = Color(0xFFA8C4E8),
    secondary = Color(0xFF3A6296),
    onSecondary = Color(0xFFE4ECF7),
    secondaryContainer = Color(0xFF14243B),
    onSecondaryContainer = Color(0xFFB3CAE6),
    tertiary = Color(0xFFE0A449),
    onTertiary = Color(0xFF2B1A00),
    tertiaryContainer = Color(0xFF3A2910),
    onTertiaryContainer = Color(0xFFFFE1B3),
    error = Color(0xFFE85D56),
    onError = Color(0xFF2E0504),
    background = Color(0xFF101620),
    onBackground = Color(0xFFDCE6F2),
    surface = Color(0xFF161F2D),
    onSurface = Color(0xFFDCE6F2),
    surfaceVariant = Color(0xFF1D283A),
    onSurfaceVariant = Color(0xFF8FA3BC),
    surfaceContainerLowest = Color(0xFF0D121B),
    surfaceContainerLow = Color(0xFF131B28),
    surfaceContainer = Color(0xFF161F2D),
    surfaceContainerHigh = Color(0xFF1B2638),
    surfaceContainerHighest = Color(0xFF1F2C40),
    outline = Color(0xFF4E627D),
    outlineVariant = Color(0xFF293850),
    inverseSurface = Color(0xFFE3E2E6),
    inverseOnSurface = Color(0xFF303034),
    inversePrimary = Color(0xFF1F6FEB),
)

private val AstroRedColorScheme = darkColorScheme(
    primary = Color(0xFFFF5242),
    onPrimary = Color(0xFF220000),
    primaryContainer = Color(0xFF5A0000),
    onPrimaryContainer = Color(0xFFFF9A92),
    secondary = Color(0xFFE06B5F),
    onSecondary = Color(0xFF220000),
    secondaryContainer = Color(0xFF3A0500),
    onSecondaryContainer = Color(0xFFFFB4AA),
    tertiary = Color(0xFFFF6A4A),
    onTertiary = Color(0xFF2A0400),
    tertiaryContainer = Color(0xFF4A0900),
    onTertiaryContainer = Color(0xFFFFB4A4),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF220000),
    errorContainer = Color(0xFF4A0000),
    onErrorContainer = Color(0xFFFFB4AB),
    background = Color(0xFF0A0000),
    onBackground = Color(0xFFE06055),
    surface = Color(0xFF140202),
    onSurface = Color(0xFFE06055),
    surfaceVariant = Color(0xFF1C0505),
    onSurfaceVariant = Color(0xFFC7524A),
    surfaceContainerLowest = Color(0xFF080000),
    surfaceContainerLow = Color(0xFF100101),
    surfaceContainer = Color(0xFF140202),
    surfaceContainerHigh = Color(0xFF190303),
    surfaceContainerHighest = Color(0xFF1F0505),
    outline = Color(0xFF8F2A24),
    outlineVariant = Color(0xFF3A0A08),
    inverseSurface = Color(0xFFE06055),
    inverseOnSurface = Color(0xFF180000),
    inversePrimary = Color(0xFFB00000),
)

@Composable
fun MobileObservatoryTheme(
    redNightMode: Boolean = false,
    typography: Typography? = null,
    content: @Composable () -> Unit
) {
    val effectiveTypography = typography ?: platformObservatoryTypography()
    val tabularTypography = effectiveTypography.copy(
        titleMedium = effectiveTypography.titleMedium.copy(fontFeatureSettings = "tnum"),
        titleSmall = effectiveTypography.titleSmall.copy(fontFeatureSettings = "tnum"),
        bodyMedium = effectiveTypography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        bodySmall = effectiveTypography.bodySmall.copy(fontFeatureSettings = "tnum"),
        labelLarge = effectiveTypography.labelLarge.copy(fontFeatureSettings = "tnum"),
        labelMedium = effectiveTypography.labelMedium.copy(fontFeatureSettings = "tnum"),
        labelSmall = effectiveTypography.labelSmall.copy(fontFeatureSettings = "tnum"),
    )
    CompositionLocalProvider(
        LocalObservatoryColors provides ObservatoryTokens.colors(redNightMode),
        LocalObservatoryDimens provides ObservatoryTokens.dimens,
        LocalRedNightMode provides redNightMode
    ) {
        MaterialTheme(
            colorScheme = if (redNightMode) AstroRedColorScheme else AstroDarkColorScheme,
            typography = tabularTypography,
            shapes = ObservatoryShapes,
            content = content
        )
    }
}

object ObservatoryTheme {
    val colors
        @Composable get() = LocalObservatoryColors.current

    val dimens
        @Composable get() = LocalObservatoryDimens.current

    val redNight
        @Composable get() = LocalRedNightMode.current
}
