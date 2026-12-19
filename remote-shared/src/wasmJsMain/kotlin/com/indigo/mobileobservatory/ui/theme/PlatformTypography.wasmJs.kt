package com.indigo.mobileobservatory.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.noto_sans_sc
import org.jetbrains.compose.resources.Font

@Composable
actual fun platformObservatoryTypography(): Typography {
    val family = FontFamily(
        Font(Res.font.noto_sans_sc, FontWeight.Normal),
        Font(Res.font.noto_sans_sc, FontWeight.Medium),
        Font(Res.font.noto_sans_sc, FontWeight.SemiBold),
        Font(Res.font.noto_sans_sc, FontWeight.Bold)
    )
    return ObservatoryTypography.withFontFamily(family)
}
