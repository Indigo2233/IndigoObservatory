package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastConfig
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastState
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastStatus
import com.indigo.mobileobservatory.remote.RemoteLiveSourceMode
import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal fun RemoteLiveSourceMode.toUiSourceMode(): RemoteLiveBroadcastSourceMode = when (this) {
    RemoteLiveSourceMode.MAIN -> RemoteLiveBroadcastSourceMode.MAIN
    RemoteLiveSourceMode.STACK -> RemoteLiveBroadcastSourceMode.STACK
    RemoteLiveSourceMode.COMPARE -> RemoteLiveBroadcastSourceMode.COMPARE
}

internal fun RemoteLiveBroadcastSourceMode.toHostSourceMode(): RemoteLiveSourceMode = when (this) {
    RemoteLiveBroadcastSourceMode.MAIN -> RemoteLiveSourceMode.MAIN
    RemoteLiveBroadcastSourceMode.STACK -> RemoteLiveSourceMode.STACK
    RemoteLiveBroadcastSourceMode.COMPARE -> RemoteLiveSourceMode.COMPARE
}

internal fun RemoteLiveBroadcastConfig.toUiDraft(): RemoteLiveBroadcastDraft =
    RemoteLiveBroadcastDraft(
        sourceMode = sourceMode.toUiSourceMode(),
        title = title,
        objectType = objectType,
        distance = distance,
        description = description,
        showViewerCount = showViewerCount,
        showStackStats = showStackStats,
        allowSavePreview = allowSavePreview
    ).bounded()

internal fun RemoteLiveBroadcastDraft.toHostConfig(): RemoteLiveBroadcastConfig =
    RemoteLiveBroadcastConfig(
        sourceMode = sourceMode.toHostSourceMode(),
        title = title,
        objectType = objectType,
        distance = distance,
        description = description,
        showViewerCount = showViewerCount,
        showStackStats = showStackStats,
        allowSavePreview = allowSavePreview
    )

internal fun normalizedRemoteLiveHostConfig(
    draft: RemoteLiveBroadcastDraft
): RemoteLiveBroadcastConfig? {
    // UI edits are bounded. Reject an unnormalized over-limit submission before start.
    if (!draft.validation().valid) return null
    return draft.normalized().toHostConfig()
}

internal fun RemoteLiveBroadcastStatus.toUiStatus(): RemoteLiveBroadcastUiStatus = when (this) {
    RemoteLiveBroadcastStatus.STOPPED -> RemoteLiveBroadcastUiStatus.STOPPED
    RemoteLiveBroadcastStatus.LIVE -> RemoteLiveBroadcastUiStatus.LIVE
    RemoteLiveBroadcastStatus.PAUSED -> RemoteLiveBroadcastUiStatus.PAUSED
}

/**
 * Uses the Host address and port already shown by the existing control or view link.
 * The returned origin never includes a session path or query token.
 */
internal fun remoteLiveWatchOrigin(controlUrl: String?, viewUrl: String?): String? =
    remoteHttpOrigin(controlUrl) ?: remoteHttpOrigin(viewUrl)

internal fun remoteLiveWatchUrl(
    controlUrl: String?,
    viewUrl: String?,
    watchCode: String?
): String? {
    val origin = remoteLiveWatchOrigin(controlUrl, viewUrl) ?: return null
    val code = watchCode?.trim().orEmpty()
    if (code.isEmpty() || code.length > 256 ||
        code.any { it.isWhitespace() || it.isISOControl() }
    ) return null
    val encoded = URLEncoder.encode(code, StandardCharsets.UTF_8.name()).replace("+", "%20")
    return "$origin/live?code=$encoded"
}

internal fun remoteHttpOrigin(link: String?): String? {
    val raw = link?.trim().orEmpty()
    val separator = raw.indexOf("://")
    if (separator <= 0) return null
    val scheme = raw.substring(0, separator).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val rest = raw.substring(separator + 3)
    val pathStarts = listOf(rest.indexOf('/'), rest.indexOf('?'), rest.indexOf('#'))
        .filter { it >= 0 }
        .minOrNull()
        ?: rest.length
    val authority = rest.substring(0, pathStarts)
    if (authority.isEmpty() ||
        authority.any { it.isWhitespace() || it.isISOControl() || it == '@' || it == '\\' }
    ) return null
    return "$scheme://$authority"
}

/**
 * The controller does not expose an active control-lease state stream, so a
 * connected remote session is the observable trigger for the local revoke
 * action. The underlying revoke call is idempotent when no lease is held.
 */
internal fun remoteControlRevokeAvailable(state: RemoteObservatoryState): Boolean =
    state.phase == RemoteHostPhase.RUNNING && state.clientCount > 0

internal fun mapRemoteLiveBroadcastUiState(
    backend: RemoteLiveBroadcastState,
    draft: RemoteLiveBroadcastDraft,
    controlUrl: String?,
    viewUrl: String?,
    pendingStatus: RemoteLiveBroadcastUiStatus? = null,
    errorMessage: String? = null,
    permissionDenied: Boolean = false,
    stackCount: Int? = null,
    totalExposureSeconds: Double? = null
): RemoteLiveBroadcastUiState {
    val cleanError = errorMessage?.takeIf { it.isNotBlank() }
    val status = when {
        pendingStatus != null -> pendingStatus
        backend.status == RemoteLiveBroadcastStatus.STOPPED && cleanError != null ->
            RemoteLiveBroadcastUiStatus.ERROR
        else -> backend.status.toUiStatus()
    }
    val active = status == RemoteLiveBroadcastUiStatus.LIVE ||
        status == RemoteLiveBroadcastUiStatus.PAUSED
    val watchUrl = if (active && !permissionDenied && pendingStatus == null) {
        remoteLiveWatchUrl(controlUrl, viewUrl, backend.watchCode)
    } else null
    return RemoteLiveBroadcastUiState(
        status = status,
        draft = draft.bounded(),
        appliedDraft = backend.config.toUiDraft(),
        watchUrl = watchUrl,
        generation = backend.generation,
        viewerCount = backend.viewerCount,
        stackCount = stackCount?.coerceAtLeast(0),
        totalExposureSeconds = totalExposureSeconds?.takeIf { it.isFinite() && it >= 0.0 },
        errorMessage = cleanError,
        permissionDenied = permissionDenied
    )
}
