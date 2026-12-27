package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme

/**
 * One primary destination of the app shell. The screen layer owns the mapping
 * between these entries and its own tab enum, so navigation stays testable and
 * the components stay free of screen-specific state.
 */
data class ObservatoryNavEntry(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val contentDescription: String = label,
    val shortLabel: String = label,
)

// Keep the destinations in the same positions at every text size. Prefer the full
// names, then concise labels. Screen readers always get the complete destination.
private data class NavLabel(val text: String, val style: TextStyle)

@Composable
private fun navLabels(entries: List<ObservatoryNavEntry>, width: Dp, rail: Boolean): List<NavLabel>? {
    val measurer = rememberTextMeasurer()
    val normal = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val available = with(density) { width.toPx().toInt() }
    val largeText = density.fontScale > 1.5f
    return remember(entries, available, rail, normal, measurer, density.fontScale) {
        fun fits(text: String, style: TextStyle) =
            measurer.measure(text, style, maxLines = 1, density = density).size.width <= available
        val compact = normal.copy(letterSpacing = 0.sp)
        if (largeText) {
            val largeCompact = normal.copy(fontSize = 10.sp, lineHeight = 16.sp, letterSpacing = 0.sp)
            val names = entries.map { it.shortLabel }
            if (names.all { fits(it, largeCompact) }) names.map { NavLabel(it, largeCompact) }
            else if (names.all { fits(it, compact) }) names.map { NavLabel(it, compact) }
            else null
        } else {
            val preferred = if (rail) normal.copy(fontSize = 13.sp, lineHeight = 16.sp) else normal
            val full = entries.map { it.label }
            when {
                full.all { fits(it, preferred) } -> full.map { NavLabel(it, preferred) }
                rail && full.all { fits(it, normal) } -> full.map { NavLabel(it, normal) }
                else -> {
                    val names = entries.map { if (fits(it.label, compact)) it.label else it.shortLabel }
                    if (names.all { fits(it, compact) }) names.map { NavLabel(it, compact) } else null
                }
            }
        }
    }
}

/** Thumb-reachable bottom navigation for phones in portrait. */
@Composable
fun ObservatoryBottomBar(
    entries: List<ObservatoryNavEntry>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
    ) {
        Column {
            DividerLine()
            val height = if (LocalDensity.current.fontScale > 1.5f) 64.dp else 56.dp
            BoxWithConstraints(Modifier.fillMaxWidth().height(height).padding(horizontal = 4.dp)) {
                val labels = navLabels(entries, maxWidth / entries.size.coerceAtLeast(1), rail = false)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    entries.forEachIndexed { index, entry ->
                        BottomBarItem(
                            entry = entry,
                            label = labels?.get(index),
                            selected = entry.key == selectedKey,
                            onClick = { onSelect(entry.key) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBarItem(
    entry: ObservatoryNavEntry,
    label: NavLabel?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(role = Role.Tab) { onClick() }
            .testTag("workspace-${entry.key}")
            .semantics(mergeDescendants = true) {
                contentDescription = entry.contentDescription.ifBlank { entry.label }
                this.selected = selected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = when {
                    label == null -> 36.dp
                    LocalDensity.current.fontScale > 1.6f -> 24.dp
                    else -> 28.dp
                })
                .background(
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(6.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = entry.icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        if (label != null) Text(
            text = label.text,
            modifier = Modifier.fillMaxWidth(),
            style = label.style,
            color = if (selected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

/**
 * Side rail for landscape phones and tablets. [showLabels] is false on compact
 * landscape phones where vertical space is precious, true on tablets.
 */
@Composable
fun ObservatoryNavRail(
    entries: List<ObservatoryNavEntry>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    showLabels: Boolean = true,
    contentInsets: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxHeight().testTag("observatory-nav-rail")
    ) {
        BoxWithConstraints(Modifier.windowInsetsPadding(contentInsets)) {
            // Keep the last workspace on screen on short phones, including at 2× text size.
            val tight = maxHeight < 84.dp * entries.size
            val labels = if (showLabels) navLabels(entries, ObservatoryTheme.dimens.railWidth - 8.dp, rail = true) else null
            Row {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(if (labels != null) ObservatoryTheme.dimens.railWidth else ObservatoryTheme.dimens.railWidthCompact)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = if (tight) 0.dp else 8.dp),
                    verticalArrangement = if (tight) Arrangement.SpaceEvenly else Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    entries.forEachIndexed { index, entry ->
                        RailItem(
                            entry = entry,
                            selected = entry.key == selectedKey,
                            label = labels?.get(index),
                            tight = tight,
                            onClick = { onSelect(entry.key) }
                        )
                    }
                }
                DividerLine(vertical = true)
            }
        }
    }
}

@Composable
private fun RailItem(
    entry: ObservatoryNavEntry,
    tight: Boolean,
    selected: Boolean,
    label: NavLabel?,
    onClick: () -> Unit,
) {
    val showLabel = label != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (showLabel) 64.dp else 52.dp)
            .padding(horizontal = 4.dp)
            .clickable(role = Role.Tab) { onClick() }
            .testTag("workspace-${entry.key}")
            .semantics(mergeDescendants = true) {
                contentDescription = entry.contentDescription.ifBlank { entry.label }
                this.selected = selected
            }
            .padding(vertical = if (tight) 0.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = if (showLabel) 48.dp else 44.dp,
                    // CJK glyph metrics can exceed the requested line height at 200%.
                    height = if (tight && showLabel) 26.dp else 30.dp)
                .background(
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(6.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = entry.icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        if (label != null) {
            Text(
                text = label.text,
                modifier = Modifier.fillMaxWidth(),
                style = label.style,
                color = if (selected) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DividerLine(vertical: Boolean = false) {
    val color = ObservatoryTheme.colors.hairline
    if (vertical) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .background(color)
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(color)
        )
    }
}
