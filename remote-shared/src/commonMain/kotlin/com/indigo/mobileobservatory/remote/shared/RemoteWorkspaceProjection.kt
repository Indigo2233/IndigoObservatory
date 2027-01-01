package com.indigo.mobileobservatory.remote.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal fun RemoteUiState.activeSequenceHistory(): SequenceArchiveInfo? {
    val host = snapshot ?: return null
    if (!canControl || !host.control.isController || !host.supports("sequence.history")) return null
    return host.sequence.archive
}

// Keep telemetry intact for transport, reconnect checks and lease management.
// Compare before mapping device lists, targets and UI strings, even on Wasm's UI thread.
internal fun RemoteUiState.workspaceInput(): RemoteUiState = copy(
    snapshot = snapshot?.copy(
        serverTime = null,
        // A different client's lease may expire or change hands while this
        // observer edits a local preference. Only our own grant scopes UI state.
        control = snapshot.control.copy(expiresAt = null, epoch = if (isController) snapshot.control.epoch else 0L),
        guide = snapshot.guide.copy(visuals = null),
        // The progress summary needs the run and count. Only the open list observes late measurements.
        sequence = if (snapshot.sequence.archive == null) snapshot.sequence else
            snapshot.sequence.copy(archive = activeSequenceHistory()?.copy(revision = 0L)),
        frames = RemoteFramesInfo()
    ),
    lastUpdatedAtMs = null,
    message = null,
    preview = null,
    guidePreview = null,
    feedback = null,
    mediaPreview = null
)

internal fun <T> StateFlow<RemoteUiState>.selectRemote(select: (RemoteUiState) -> T) =
    map(select).distinctUntilChanged()

@Composable
internal fun <T> StateFlow<RemoteUiState>.collectRemote(select: (RemoteUiState) -> T): State<T> {
    val selected = remember(this, select) { selectRemote(select) }
    return selected.collectAsState(remember(selected) { select(value) })
}


/** Observe the same low-frequency input as the shared workspace root. */
@Composable
fun StateFlow<RemoteUiState>.collectWorkspaceInput(): State<RemoteUiState> =
    collectRemote(RemoteUiState::workspaceInput)
