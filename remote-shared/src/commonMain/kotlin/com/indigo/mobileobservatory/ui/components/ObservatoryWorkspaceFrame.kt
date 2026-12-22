package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace

/** The same measured window drives the navigation and the camera layout. */
@Composable
fun ObservatoryWorkspaceFrame(
    workspace: ObservatoryWorkspace,
    onSelect: (ObservatoryWorkspace) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    insets: WindowInsets = WindowInsets(0, 0, 0, 0),
    content: @Composable ColumnScope.(portrait: Boolean, wide: Boolean, label: String) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val portrait = maxWidth < maxHeight
        val wide = maxWidth >= 600.dp
        val rail = showNavigation && (wide || (maxWidth >= 520.dp && maxWidth > maxHeight))
        val entries = observatoryNavigationEntries()
        val selectKey: (String) -> Unit = { onSelect(ObservatoryWorkspace.valueOf(it)) }
        Row(Modifier.fillMaxSize().windowInsetsPadding(insets.only(WindowInsetsSides.Vertical))) {
            if (rail) ObservatoryNavRail(
                entries, workspace.name, selectKey, showLabels = wide,
                contentInsets = insets.only(WindowInsetsSides.Start)
            )
            val sides = if (rail) WindowInsetsSides.End else WindowInsetsSides.Horizontal
            Column(Modifier.weight(1f).fillMaxSize().windowInsetsPadding(insets.only(sides))) {
                content(portrait, wide, entries.first { it.key == workspace.name }.label)
                if (showNavigation && !rail) ObservatoryBottomBar(entries, workspace.name, selectKey)
            }
        }
    }
}

/** Shared scrolling body for business subpages on Android and Web. */
@Composable
fun ObservatoryScrollablePage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content
    )
}

/** Shared full-height body for work surfaces that manage their own internal scrolling. */
@Composable
fun ObservatoryFullHeightPage(content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        content = content
    )
}
