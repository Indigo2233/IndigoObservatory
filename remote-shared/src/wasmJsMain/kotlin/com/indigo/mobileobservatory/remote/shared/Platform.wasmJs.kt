@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.remote.shared

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlinx.browser.document
import kotlinx.browser.window
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.events.Event

@JsFun("() => Date.now()")
private external fun jsDateNow(): Double

@JsFun("() => window.location.origin")
private external fun jsLocationOrigin(): String

@JsFun("() => document.visibilityState !== 'hidden'")
private external fun jsDocumentVisible(): Boolean

actual fun createRemotePlatformHttpClient(): HttpClient =
    HttpClient(Js) {
        configureRemoteClientBase()
    }

actual fun decodeRemoteImage(bytes: ByteArray): ImageBitmap? =
    runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

actual fun decodeRemoteThumbnail(bytes: ByteArray, sizePx: Int): ImageBitmap? = runCatching {
    if (bytes.isEmpty() || sizePx !in 64..1024) return@runCatching null
    val image = Image.makeFromEncoded(bytes)
    try {
        if (image.width <= 0 || image.height <= 0) return@runCatching null
        if (image.width == sizePx && image.height == sizePx) {
            return@runCatching image.toComposeImageBitmap()
        }
        val side = minOf(image.width, image.height).toFloat()
        val left = (image.width - side) / 2f
        val top = (image.height - side) / 2f
        val surface = Surface.makeRasterN32Premul(sizePx, sizePx)
        try {
            surface.canvas.drawImageRect(
                image = image,
                src = Rect.makeXYWH(left, top, side, side),
                dst = Rect.makeWH(sizePx.toFloat(), sizePx.toFloat()),
                samplingMode = SamplingMode.LINEAR,
                paint = null,
                strict = true
            )
            surface.makeImageSnapshot().toComposeImageBitmap()
        } finally {
            surface.close()
        }
    } finally {
        image.close()
    }
}.getOrNull()

actual fun remoteEpochMillis(): Long = jsDateNow().toLong()

actual fun remotePlatformName(): String = "web"

actual suspend fun openRemoteSession(client: HttpClient, link: String?): RemoteOpenedSession =
    RemoteOpenedSession(
        baseUrl = jsLocationOrigin().trimEnd('/'),
        cookieHeader = null,
        clientKind = "web"
    )

actual suspend fun saveRemoteFileToDevice(
    url: String,
    fileName: String,
    cookieHeader: String?
): String {
    val anchor = document.createElement("a") as HTMLAnchorElement
    anchor.href = url
    anchor.download = fileName
    anchor.style.display = "none"
    document.body?.appendChild(anchor)
    anchor.click()
    anchor.remove()
    return "已开始下载 $fileName"
}

actual fun observeRemoteForeground(
    onChange: (Boolean) -> Unit,
    onMotionInterrupted: () -> Unit
): RemoteForegroundObservation {
    val listener: (Event) -> Unit = { onChange(jsDocumentVisible()) }
    // Losing focus (e.g. to an iframe) ends a physical hold without changing tab visibility.
    val interrupt: (Event) -> Unit = { onMotionInterrupted() }
    val interrupts = listOf("blur", "offline", "pagehide", "pointercancel", "touchcancel")
    interrupts.forEach { window.addEventListener(it, interrupt) }
    document.addEventListener("visibilitychange", listener)
    onChange(jsDocumentVisible())
    return object : RemoteForegroundObservation {
        override fun dispose() {
            document.removeEventListener("visibilitychange", listener)
            interrupts.forEach { window.removeEventListener(it, interrupt) }
        }
    }
}
