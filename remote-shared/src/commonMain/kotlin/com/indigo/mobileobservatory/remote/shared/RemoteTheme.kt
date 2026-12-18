package com.indigo.mobileobservatory.remote.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.noto_sans_sc
import org.jetbrains.compose.resources.Font

object RemoteColors {
    val Background = Color(0xFF050C12)
    val BackgroundDeep = Color(0xFF02070B)
    val Surface = Color(0xFF0B1720)
    val SurfaceRaised = Color(0xFF102430)
    val SurfaceSoft = Color(0xFF0D1D27)
    val Line = Color(0xFF203B49)
    val LineStrong = Color(0xFF2D5668)
    val Text = Color(0xFFEDF7FA)
    val Muted = Color(0xFF91AAB7)
    val Faint = Color(0xFF627B88)
    val Accent = Color(0xFF57C9F4)
    val AccentStrong = Color(0xFF1B94C5)
    val Good = Color(0xFF69DDB3)
    val Warn = Color(0xFFF5BC68)
    val Danger = Color(0xFFFF7279)

    val ColorScheme = darkColorScheme(
        primary = Accent,
        onPrimary = Color(0xFF04151E),
        primaryContainer = Color(0xFF103B4D),
        onPrimaryContainer = Text,
        secondary = Good,
        onSecondary = Color(0xFF051C15),
        secondaryContainer = Color(0xFF123B32),
        onSecondaryContainer = Text,
        tertiary = Warn,
        onTertiary = Color(0xFF241504),
        background = Background,
        onBackground = Text,
        surface = Surface,
        onSurface = Text,
        surfaceVariant = SurfaceRaised,
        onSurfaceVariant = Muted,
        outline = Line,
        outlineVariant = LineStrong,
        error = Danger,
        onError = Color(0xFF250306)
    )
}

@Composable
fun RemoteMaterialTheme(content: @Composable () -> Unit) {
    val family = FontFamily(
        Font(Res.font.noto_sans_sc, FontWeight.Normal),
        Font(Res.font.noto_sans_sc, FontWeight.Medium),
        Font(Res.font.noto_sans_sc, FontWeight.SemiBold),
        Font(Res.font.noto_sans_sc, FontWeight.Bold)
    )
    val base = Typography()
    val typography = base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family),
        titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family)
    )
    MaterialTheme(
        colorScheme = RemoteColors.ColorScheme,
        typography = typography,
        content = content
    )
}
