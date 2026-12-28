package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.HttpClient

data class RemoteOpenedSession(
    val baseUrl: String,
    val cookieHeader: String?,
    val clientKind: String
)

expect fun createRemotePlatformHttpClient(): HttpClient
expect fun decodeRemoteImage(bytes: ByteArray): ImageBitmap?
expect fun decodeRemoteThumbnail(bytes: ByteArray, sizePx: Int): ImageBitmap?
expect fun remoteEpochMillis(): Long
expect fun remotePlatformName(): String
expect suspend fun openRemoteSession(client: HttpClient, link: String?): RemoteOpenedSession
expect suspend fun saveRemoteFileToDevice(
    url: String,
    fileName: String,
    cookieHeader: String?
): String

interface RemoteForegroundObservation {
    fun dispose()
}

expect fun observeRemoteForeground(
    onChange: (Boolean) -> Unit,
    onMotionInterrupted: () -> Unit
): RemoteForegroundObservation
