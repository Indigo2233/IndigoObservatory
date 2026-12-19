package com.indigo.mobileobservatory.remote

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.InputStream

internal class RemoteWebAsset(
    val length: Long,
    val mimeType: String,
    val cacheControl: String,
    private val opener: () -> InputStream
) {
    constructor(bytes: ByteArray, mimeType: String, cacheControl: String) : this(
        length = bytes.size.toLong(),
        mimeType = mimeType,
        cacheControl = cacheControl,
        opener = { ByteArrayInputStream(bytes) }
    )

    fun openStream(): InputStream = opener()
}

internal fun interface RemoteWebAssetStore {
    fun open(path: String): RemoteWebAsset?
}

/**
 * Serves the embedded Web client and Stellarium sky assets. Only files in the
 * APK asset index can be read, so arbitrary filesystem or traversal paths
 * cannot be requested.
 */
internal class AndroidRemoteWebAssetStore(private val context: Context) : RemoteWebAssetStore {
    private val assetIndex: Map<String, String> = buildAssetIndex(context)

    fun hasIndex(): Boolean = assetIndex.containsKey("index.html")

    override fun open(path: String): RemoteWebAsset? {
        val normalized = normalizeAssetPath(path) ?: return null
        val assetPath = assetIndex[normalized] ?: return null
        val length = runCatching {
            context.assets.openFd(assetPath).use { descriptor ->
                descriptor.length.takeIf { it > 0L }
            }
        }.getOrNull() ?: runCatching {
            context.assets.open(assetPath).use { stream ->
                stream.available().toLong().takeIf { it > 0L }
            }
        }.getOrNull() ?: -1L
        return RemoteWebAsset(
            length = length,
            mimeType = mimeTypeForAsset(normalized),
            cacheControl = cacheControlForAsset(normalized),
            opener = { context.assets.open(assetPath) }
        )
    }

    private fun buildAssetIndex(context: Context): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        fun scan(directory: String, prefix: String) {
            val names = runCatching { context.assets.list(directory)?.toList().orEmpty() }.getOrNull().orEmpty()
            for (name in names) {
                if (name.isBlank() || name.contains('\\')) continue
                val assetPath = if (directory.isEmpty()) name else "$directory/$name"
                val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                val children = runCatching { context.assets.list(assetPath)?.toList().orEmpty() }.getOrNull().orEmpty()
                if (children.isNotEmpty()) {
                    scan(assetPath, relative)
                } else {
                    result[relative] = assetPath
                }
            }
        }
        scan("remote/compiled", "")
        scan("stellarium", "stellarium")
        return result
    }

    private fun normalizeAssetPath(path: String): String? {
        val cleaned = path.trimStart('/')
        if (cleaned.isEmpty() || cleaned.contains('\\') || cleaned.contains("..") || cleaned.contains('\u0000')) {
            return null
        }
        return cleaned
    }
}

internal fun mimeTypeForAsset(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "html", "htm" -> "text/html; charset=utf-8"
    "js", "mjs" -> "text/javascript; charset=utf-8"
    "css" -> "text/css; charset=utf-8"
    "wasm" -> "application/wasm"
    "json" -> "application/json; charset=utf-8"
    "txt" -> "text/plain; charset=utf-8"
    "otf" -> "font/otf"
    "ttf" -> "font/ttf"
    "woff" -> "font/woff"
    "woff2" -> "font/woff2"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "jpg", "jpeg" -> "image/jpeg"
    "svg" -> "image/svg+xml"
    "ico" -> "image/x-icon"
    "gz" -> "application/gzip"
    "po", "md", "utf8" -> "text/plain; charset=utf-8"
    else -> "application/octet-stream"
}

internal fun cacheControlForAsset(path: String): String = when {
    path == "index.html" -> "no-cache"
    path == "indigo-remote.js" -> "no-cache"
    path.startsWith("stellarium/") && path.endsWith(".html") -> "no-cache"
    path.startsWith("stellarium/") -> "public, max-age=86400"
    isHashedRootAsset(path, ".wasm") -> "public, max-age=31536000, immutable"
    path.startsWith("composeResources/") -> "public, max-age=86400"
    else -> "no-cache"
}

private fun isHashedRootAsset(path: String, extension: String): Boolean {
    if (path.contains('/') || !path.endsWith(extension)) return false
    val stem = path.removeSuffix(extension)
    return stem.length >= 12 && stem.all { it in '0'..'9' || it in 'a'..'f' }
}
