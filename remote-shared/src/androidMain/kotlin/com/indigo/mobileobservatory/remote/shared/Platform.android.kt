package com.indigo.mobileobservatory.remote.shared

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class AndroidRemoteUploadSession(
    val baseUrl: String,
    val cookieHeader: String?
)

object AndroidRemotePlatformRuntime {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var uploadSession: AndroidRemoteUploadSession? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    internal fun contextOrNull(): Context? = appContext

    /** In-memory only: the upload picker needs the current session for one Host request. */
    internal fun rememberRemoteSession(session: RemoteOpenedSession) {
        uploadSession = AndroidRemoteUploadSession(session.baseUrl, session.cookieHeader)
    }

    internal fun currentRemoteSession(): AndroidRemoteUploadSession? = uploadSession

    internal fun clearRemoteSession() {
        uploadSession = null
    }
}

actual fun createRemotePlatformHttpClient(): HttpClient =
    HttpClient(OkHttp) {
        configureRemoteClientBase()
    }

actual fun decodeRemoteImage(bytes: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()

actual fun decodeRemoteThumbnail(bytes: ByteArray, sizePx: Int): ImageBitmap? = runCatching {
    if (bytes.isEmpty() || sizePx !in 64..1024) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return@runCatching null
    val shortSide = minOf(width, height)
    var sample = 1
    while (shortSide / (sample * 2) >= sizePx) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    ) ?: return@runCatching null
    if (decoded.width == sizePx && decoded.height == sizePx) {
        return@runCatching decoded.asImageBitmap()
    }
    val side = minOf(decoded.width, decoded.height)
    val left = (decoded.width - side) / 2
    val top = (decoded.height - side) / 2
    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    Canvas(out).drawBitmap(
        decoded,
        Rect(left, top, left + side, top + side),
        Rect(0, 0, sizePx, sizePx),
        paint
    )
    decoded.recycle()
    out.asImageBitmap()
}.getOrNull()

actual fun remoteEpochMillis(): Long = System.currentTimeMillis()

actual fun remotePlatformName(): String = "android"

actual suspend fun openRemoteSession(client: HttpClient, link: String?): RemoteOpenedSession {
    val trimmed = link?.trim().orEmpty()
    require(trimmed.isNotEmpty()) {
        "需要扫描 Host 二维码或输入连接链接"
    }
    val sessionUrl = parseControlLink(trimmed)
    val response = client.get(sessionUrl.toString()) {
        header(HttpHeaders.Accept, "text/html,application/json")
    }
    val code = response.status.value
    if (code == 401 || code == 403) {
        throw RemoteApiException(code, parseErrorMessage(response.bodyAsText()) ?: "Host 拒绝了连接链接", requiresNewSession = code == 401)
    }
    val cookie = extractSessionCookie(response.headers.getAll(HttpHeaders.SetCookie).orEmpty())
        ?: throw RemoteApiException(code, "Host 未签发会话 Cookie", requiresNewSession = true)
    if (code !in 200..399) {
        throw RemoteApiException(code, "连接 Host 失败（HTTP $code）")
    }
    val baseUrl = "${sessionUrl.protocol}://${sessionUrl.authority}"
    return RemoteOpenedSession(baseUrl = baseUrl, cookieHeader = cookie, clientKind = "android").also {
        AndroidRemotePlatformRuntime.rememberRemoteSession(it)
    }
}

actual suspend fun saveRemoteFileToDevice(
    url: String,
    fileName: String,
    cookieHeader: String?
): String = withContext(Dispatchers.IO) {
    val context = AndroidRemotePlatformRuntime.contextOrNull()
        ?: return@withContext "文件保存环境尚未初始化"
    val safeName = sanitizeFileName(fileName)
    var connection: HttpURLConnection? = null
    try {
        val opened = URL(url).openConnection() as HttpURLConnection
        connection = opened
        opened.requestMethod = "GET"
        opened.instanceFollowRedirects = false
        opened.connectTimeout = 5_000
        opened.readTimeout = 60_000
        opened.setRequestProperty("Accept", "*/*")
        opened.setRequestProperty("Connection", "close")
        cookieHeader?.takeIf(String::isNotBlank)?.let {
            opened.setRequestProperty("Cookie", it)
        }
        val code = opened.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            val errorBody = opened.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val reason = parseErrorMessage(errorBody)?.takeIf(String::isNotBlank)
                ?: "HTTP $code"
            return@withContext "下载失败：$reason"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeTypeForName(safeName))
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/IndigoObservatory")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("无法创建下载文件")
            try {
                val output = resolver.openOutputStream(uri)
                    ?: error("无法写入下载文件")
                output.use { target ->
                    opened.inputStream.use { source ->
                        copyRemoteDownloadStream(source, target)
                    }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (failure: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw failure
            }
            "已保存到系统下载目录/IndigoObservatory/$safeName"
        } else {
            val directory = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                "IndigoObservatory"
            ).apply { mkdirs() }
            val target = File(directory, safeName)
            val partial = File(directory, "$safeName.part")
            try {
                opened.inputStream.use { source ->
                    partial.outputStream().use { output ->
                        copyRemoteDownloadStream(source, output)
                    }
                }
                if (target.exists() && !target.delete()) {
                    error("无法替换已有下载文件")
                }
                if (!partial.renameTo(target)) {
                    partial.inputStream().use { source ->
                        target.outputStream().use { output ->
                            copyRemoteDownloadStream(source, output)
                        }
                    }
                    partial.delete()
                }
            } catch (failure: Throwable) {
                runCatching { partial.delete() }
                throw failure
            }
            "已保存到 ${target.absolutePath}"
        }
    } catch (failure: Throwable) {
        "下载失败：${failure.message ?: "无法连接 Host"}"
    } finally {
        connection?.disconnect()
    }
}

internal fun copyRemoteDownloadStream(input: InputStream, output: OutputStream): Long {
    val buffer = ByteArray(64 * 1024)
    var copied = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        output.write(buffer, 0, read)
        copied += read
    }
    output.flush()
    return copied
}

actual fun observeRemoteForeground(
    onChange: (Boolean) -> Unit,
    onMotionInterrupted: () -> Unit
): RemoteForegroundObservation {
    val lifecycle = ProcessLifecycleOwner.get().lifecycle
    val observer = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            onChange(true)
        }

        override fun onStop(owner: LifecycleOwner) {
            onChange(false)
        }
    }
    lifecycle.addObserver(observer)
    onChange(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    return object : RemoteForegroundObservation {
        override fun dispose() {
            lifecycle.removeObserver(observer)
        }
    }
}

private fun parseControlLink(link: String): URL {
    val uri = runCatching { URI(link) }.getOrElse { error("Host 连接链接格式无效") }
    val scheme = uri.scheme?.lowercase()
    require(scheme == "http" || scheme == "https") { "Host 连接链接仅支持 http 或 https" }
    val host = uri.host?.takeIf(String::isNotBlank) ?: error("Host 连接链接缺少主机地址")
    if (scheme == "http") {
        require(isPrivateNetworkHost(host)) {
            "明文 HTTP 仅允许私有局域网地址"
        }
    }
    require(uri.rawPath?.trimEnd('/')?.endsWith("/session") == true) {
        "请扫描 Host 控制或观看二维码，不要直接打开主页地址"
    }
    val query = uri.rawQuery.orEmpty()
        .split('&')
        .filter(String::isNotBlank)
        .filterNot { it.substringBefore('=').equals("client", ignoreCase = true) }
        .plus("client=android")
        .joinToString("&")
    return URL("${uri.scheme}://${uri.rawAuthority}${uri.rawPath}?$query")
}

private fun isPrivateNetworkHost(host: String): Boolean {
    val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
    return addresses.isNotEmpty() && addresses.all { address ->
        address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address is Inet6Address && (address.address.first().toInt() and 0xfe) == 0xfc
    }
}

private fun extractSessionCookie(setCookieHeaders: List<String>): String? {
    val pattern = Regex("(?:^|;\\s*)indigo_remote=([^;]+)")
    return setCookieHeaders.firstNotNullOfOrNull { header ->
        pattern.find(header)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)?.let { "indigo_remote=$it" }
    }
}

private fun sanitizeFileName(name: String): String {
    val cleaned = name.trim().map { ch ->
        if (ch.isISOControl() || ch in "/\\:*?\"<>|") '_' else ch
    }.joinToString("").trim('.', ' ').take(180)
    return cleaned.ifBlank { "indigo-file" }
}

private fun mimeTypeForName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "fit", "fits" -> "application/fits"
    "mp4" -> "video/mp4"
    "ser" -> "application/x-ser"
    else -> "application/octet-stream"
}
