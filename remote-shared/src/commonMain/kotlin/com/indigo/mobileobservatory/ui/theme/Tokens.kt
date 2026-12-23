package com.indigo.mobileobservatory.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Semantic status colours; always paired with an icon or a label in the UI. */
@Immutable
data class ObservatoryStatusColors(
    val ready: Color,
    val active: Color,
    val danger: Color,
    val guide: Color,
    val neutral: Color,
)

@Immutable
data class ObservatoryColors(
    val status: ObservatoryStatusColors,
    val panel: Color,
    val card: Color,
    val hairline: Color,
    val scrim: Color,
    val onImage: Color,
    val readout: Color,
)

@Immutable
data class ObservatoryDimens(
    val touchTarget: Dp = 48.dp,
    val controlHeight: Dp = 44.dp,
    val headerHeight: Dp = 56.dp,
    val primaryButton: Dp = 56.dp,
    val statusBarHeight: Dp = 40.dp,
    val navBarHeight: Dp = 56.dp,
    val railWidthCompact: Dp = 56.dp,
    val railWidth: Dp = 72.dp,
    val radiusSmall: Dp = 8.dp,
    val radiusControl: Dp = 10.dp,
    val radiusMedium: Dp = 12.dp,
    val radiusLarge: Dp = 16.dp,
    val gapXs: Dp = 4.dp,
    val gapS: Dp = 8.dp,
    val gapM: Dp = 12.dp,
    val gapL: Dp = 16.dp,
    val gapXl: Dp = 24.dp,
    val dangerGap: Dp = 12.dp,
)

private val DeepSpaceStatus = ObservatoryStatusColors(
    ready = Color(0xFF37C8C3),
    active = Color(0xFFE8A33D),
    danger = Color(0xFFE5544B),
    guide = Color(0xFF9B8CFF),
    neutral = Color(0xFF7A8595),
)

private val RedNightStatus = ObservatoryStatusColors(
    ready = Color(0xFFE5655A),
    active = Color(0xFFB8423A),
    danger = Color(0xFFFF3B30),
    guide = Color(0xFFC74A40),
    neutral = Color(0xFF8A3A34),
)

private val DeepSpaceColors = ObservatoryColors(
    status = DeepSpaceStatus,
    panel = Color(0xFF11151C),
    card = Color(0xFF1A2029),
    hairline = Color(0xFF2A313C),
    scrim = Color(0x99000000),
    onImage = Color(0xFFD9DEE7),
    readout = Color(0xFFB9C7FF),
)

private val RedNightColors = ObservatoryColors(
    status = RedNightStatus,
    panel = Color(0xFF120202),
    card = Color(0xFF1C0505),
    hairline = Color(0xFF3A0A08),
    scrim = Color(0xAA1A0000),
    onImage = Color(0xFFDE6255),
    readout = Color(0xFFFF8A7D),
)

object ObservatoryTokens {
    fun colors(redNight: Boolean): ObservatoryColors =
        if (redNight) RedNightColors else DeepSpaceColors

    val dimens: ObservatoryDimens = ObservatoryDimens()
}

val LocalObservatoryColors = staticCompositionLocalOf { DeepSpaceColors }
val LocalObservatoryDimens = staticCompositionLocalOf { ObservatoryDimens() }
val LocalRedNightMode = staticCompositionLocalOf { false }

val ObservatoryShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)
