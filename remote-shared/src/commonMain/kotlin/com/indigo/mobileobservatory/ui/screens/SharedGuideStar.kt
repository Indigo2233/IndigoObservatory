package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.guide.GuideStar
import com.indigo.mobileobservatory.guide.GuideStarProfile
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.max

private fun number(value: Float, places: Int = 2) = formatDecimal(value.toDouble(), places)

typealias GuideThumbnail = @Composable (GuideStarProfile, Modifier, Boolean, () -> Unit) -> Unit

@Composable
fun GuideStarSummary(profile: GuideStarProfile?, primary: GuideStar?, raw: Boolean, onToggleRaw: (Boolean) -> Unit, thumbnail: GuideThumbnail, onDetails: () -> Unit) {
    val description = stringResource(Res.string.gw_star_details)
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
        .testTag("guide-star-summary").padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (profile != null) thumbnail(profile, Modifier.size(40.dp).testTag("guide-star-view"), raw) { onToggleRaw(!raw) }
        else Box(Modifier.size(40.dp).background(Color.Black), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.StarOutline, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // The star view owns its own click, so the details entry stays on the text.
        Column(Modifier.weight(1f).clickable(onClickLabel = description, onClick = onDetails)) {
            Text(stringResource(Res.string.guide_star), fontSize = 13.sp, lineHeight = 18.sp)
            val summary = when {
                profile != null -> "HFR ${number(profile.hfrPx)} px · SNR ${number(primary?.snr ?: 0f)}"
                primary != null -> "SNR ${number(primary.snr)}"
                else -> null
            }
            Text(summary ?: stringResource(Res.string.no_star_detected),
                fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("guide-hfr"))
        }
        Icon(Icons.Default.ChevronRight, description, Modifier.size(20.dp).clickable(onClick = onDetails))
    }
}

@Composable
fun GuideStarPanel(profile: GuideStarProfile?, primary: GuideStar?, raw: Boolean, onToggleRaw: (Boolean) -> Unit, modifier: Modifier, thumbnail: GuideThumbnail) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceVariant).verticalScroll(rememberScrollState())
        .testTag("guide-star-details").padding(8.dp)) {
        Text(stringResource(Res.string.guide_star), style = MaterialTheme.typography.labelMedium)
        if (profile == null) {
            Text(stringResource(Res.string.no_star_detected), fontSize = 11.sp)
        } else {
            GuideStarDetails(profile, primary, raw, onToggleRaw, thumbnail)
        }
    }
}

@Composable
private fun GuideStarDetails(profile: GuideStarProfile, primary: GuideStar?, raw: Boolean, onToggleRaw: (Boolean) -> Unit, thumbnail: GuideThumbnail) {
        val redNight = ObservatoryTheme.redNight
        val horizontalColor = if (redNight) ObservatoryTheme.colors.status.ready else Color(0xFF42A5F5)
        val verticalColor = if (redNight) ObservatoryTheme.colors.status.active else Color(0xFFFFD54F)
        val saturationColor = if (redNight) ObservatoryTheme.colors.status.danger else Color(0xFFEF5350)
        val guideLineColor = ObservatoryTheme.colors.onImage
        val plotBg = if (redNight) MaterialTheme.colorScheme.background else Color(0xFF101318)
        Row(verticalAlignment = Alignment.CenterVertically) {
            thumbnail(profile, Modifier.size(64.dp).testTag("guide-star-view-detail"), raw) { onToggleRaw(!raw) }
            Column(Modifier.padding(start = 6.dp)) {
                Text("HFR ${number(profile.hfrPx)} px", fontSize = 11.sp, modifier = Modifier.testTag("guide-hfr-detail"))
                Text("SNR ${number(primary?.snr ?: 0f)}", fontSize = 11.sp)
                Text(stringResource(Res.string.gw_peak, number(profile.peak, 0)), fontSize = 11.sp)
            }
        }
        Text(stringResource(if (raw) Res.string.gw_star_view_raw else Res.string.gw_star_view_smooth),
            fontSize = 10.sp, modifier = Modifier.testTag("guide-star-view-mode"))
        Text(stringResource(Res.string.gw_flux, number(profile.flux, 0)), fontSize = 11.sp)
        Text(stringResource(if (profile.saturated) Res.string.gw_star_saturated else Res.string.gw_star_not_saturated),
            color = if (profile.saturated) saturationColor else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            modifier = Modifier.testTag("guide-star-saturation"))
        Text(stringResource(Res.string.gw_profile), fontSize = 11.sp)
        val radius = max(profile.horizontalOffsets.maxOfOrNull { abs(it) } ?: 12f,
            profile.verticalOffsets.maxOfOrNull { abs(it) } ?: 12f).coerceAtLeast(1f)
        Canvas(Modifier.fillMaxWidth().height(110.dp).background(plotBg).clipToBounds().testTag("guide-star-profile")) {
            val maxIntensity = (profile.peak * 1.08f).coerceAtLeast(1f)
            fun x(offset: Float) = (offset + radius) / (2 * radius) * size.width
            fun y(value: Float) = size.height * (1 - value / maxIntensity)
            fun series(offsets: List<Float>, values: List<Float>, color: Color) {
                for (i in 1 until values.size) drawLine(color,
                    Offset(x(offsets[i - 1]), y(values[i - 1])), Offset(x(offsets[i]), y(values[i])), 2f)
            }
            drawLine(guideLineColor.copy(alpha = .25f), Offset(x(0f), 0f), Offset(x(0f), size.height), 1f)
            drawLine(guideLineColor.copy(alpha = .2f), Offset(0f, y(profile.background)), Offset(size.width, y(profile.background)), 1f)
            series(profile.horizontalOffsets, profile.horizontalIntensity, horizontalColor)
            series(profile.verticalOffsets, profile.verticalIntensity, verticalColor)
            for (offset in listOf(-profile.hfrPx, profile.hfrPx))
                drawLine(guideLineColor.copy(alpha = .5f), Offset(x(offset), 0f), Offset(x(offset), size.height), 1f)
            if (profile.saturationLevel <= maxIntensity) drawLine(saturationColor,
                Offset(0f, y(profile.saturationLevel)), Offset(size.width, y(profile.saturationLevel)), 2f)
        }
        Row(Modifier.fillMaxWidth().testTag("guide-profile-axis"), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("−${number(radius, 1)} px", fontSize = 10.sp)
            Text("0", fontSize = 10.sp)
            Text("+${number(radius, 1)} px", fontSize = 10.sp)
        }
        Text(stringResource(Res.string.gw_profile_legend), fontSize = 10.sp)
}

/** Pixel grid prepared by the Host; the browser only changes texture sampling. */
@Composable
internal fun RemoteGuideThumbnail(profile: GuideStarProfile, modifier: Modifier, raw: Boolean, onToggle: () -> Unit) {
    val bitmap = remember(profile) {
        val image = ImageBitmap(profile.width, profile.height)
        val canvas = androidx.compose.ui.graphics.Canvas(image)
        val paint = Paint().apply { isAntiAlias = false }
        val peak = ((profile.pixels.maxOrNull() ?: profile.background) - profile.background).coerceAtLeast(1f)
        profile.pixels.forEachIndexed { i, pixel ->
            val level = ((pixel - profile.background) / peak).coerceIn(0f, 1f)
            paint.color = Color(level, level, level)
            val x = (i % profile.width).toFloat()
            val y = (i / profile.width).toFloat()
            canvas.drawRect(x, y, x + 1f, y + 1f, paint)
        }
        image
    }
    Image(bitmap, stringResource(if (raw) Res.string.gw_star_view_raw else Res.string.gw_star_view_smooth),
        modifier.background(Color.Black).clickable(onClick = onToggle),
        filterQuality = if (raw) FilterQuality.None else FilterQuality.High)
}
