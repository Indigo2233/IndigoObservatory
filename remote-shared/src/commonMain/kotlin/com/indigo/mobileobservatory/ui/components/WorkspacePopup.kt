package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

// Compose Web 1.9.3 forgets the main accessibility owner on dismissing a popup
// (CMP-10623). Keep these overlays within the workspace, below the global STOP.
// Android retains platform menus, windows, focus handling and transition animations.
internal val LocalSingleSurface = staticCompositionLocalOf { false }
private val LocalParentLayer = staticCompositionLocalOf<Layer?> { null }
private class Layer(val parent: Layer?, val render: @Composable (Layer) -> Unit) {
    fun inside(root: Layer): Boolean = this === root || parent?.inside(root) == true
}
private class Layers {
    val items = mutableStateListOf<Layer>()

    @Composable
    fun Render() {
        for (item in items) key(item) {
            Box(Modifier.fillMaxSize().zIndex(10f).focusProperties { canFocus = items.lastOrNull() === item }) {
                item.render(item)
            }
        }
    }
}

private val LocalLayers = staticCompositionLocalOf<Layers?> { null }

@Composable
internal fun WorkspacePopupHost(content: @Composable () -> Unit) {
    if (!LocalSingleSurface.current) {
        content()
        return
    }
    val layers = remember { Layers() }
    CompositionLocalProvider(LocalLayers provides layers) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().focusProperties { canFocus = layers.items.isEmpty() }) { content() }
            layers.Render()
        }
    }
}

/** Capture the caller's locals (including its grants, theme and inspection session).
 * A nested chooser keeps the report composed, so it never reissues the parent read. */
@Composable
private fun Layers.Show(onDismiss: () -> Unit, dim: Boolean, content: @Composable () -> Unit) {
    val context by rememberUpdatedState(currentCompositionLocalContext)
    val draw by rememberUpdatedState(content)
    val dismiss by rememberUpdatedState(onDismiss)
    val parent = LocalParentLayer.current
    // Publish on the UI dispatcher, outside the parent composition's apply pass.
    // A disposed dialog removes its entire branch, including a pending chooser.
    LaunchedEffect(this, parent) {
        val entry = Layer(parent) { self ->
            CompositionLocalProvider(context) {
                val focus = remember { FocusRequester() }
                Box(Modifier.fillMaxSize().focusRequester(focus).focusGroup(),
                    contentAlignment = Alignment.Center) {
                    ObservatoryPopupBackHandler { dismiss() }
                    Box(Modifier.matchParentSize()
                        .background(if (dim) MaterialTheme.colorScheme.scrim.copy(alpha = .42f) else Color.Transparent)
                        .pointerInput(Unit) { detectTapGestures { dismiss() } })
                    CompositionLocalProvider(LocalParentLayer provides self) { draw() }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        if (parent != null && parent !in items) return@LaunchedEffect
        items.add(entry)
        try { kotlinx.coroutines.awaitCancellation() }
        finally { items.removeAll { it.inside(entry) } }
    }
}

@Composable
internal fun WorkspaceMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val layers = LocalLayers.current
    if (layers == null) {
        DropdownMenu(expanded, onDismissRequest, content = content)
        return
    }
    if (!expanded) return
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Spacer(Modifier.size(0.dp).onGloballyPositioned {
        anchor = it.parentLayoutCoordinates?.boundsInRoot() ?: it.boundsInRoot()
    })
    layers.Show(onDismissRequest, dim = false) {
        var origin by remember { mutableStateOf(Offset.Zero) }
        Layout(modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() },
            content = {
                Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 6.dp) {
                    Column(Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        content = content)
                }
            }
        ) { children, bounds ->
            val menu = children.single().measure(bounds.copy(minWidth = 0, minHeight = 0))
            layout(bounds.maxWidth, bounds.maxHeight) {
                val left = (anchor.left - origin.x).roundToInt()
                val above = (anchor.top - origin.y).roundToInt() - menu.height
                val below = (anchor.bottom - origin.y).roundToInt()
                val y = if (below + menu.height <= bounds.maxHeight || above < 0) below else above
                menu.place(left.coerceIn(0, bounds.maxWidth - menu.width), y.coerceIn(0, bounds.maxHeight - menu.height))
            }
        }
    }
}

@Composable
internal fun WorkspaceDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val layers = LocalLayers.current
    if (layers != null) layers.Show(onDismissRequest, dim = true, content)
    else Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false), content)
}

@Composable
internal fun WorkspaceConfirmation(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit
) {
    val layers = LocalLayers.current
    if (layers == null) {
        AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text)
        return
    }
    layers.Show(onDismissRequest, dim = true) {
        Surface(Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                if (text != null) ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}
