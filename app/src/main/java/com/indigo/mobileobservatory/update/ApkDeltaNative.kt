package com.indigo.mobileobservatory.update

import com.indigo.mobileobservatory.domain.ObservatoryDomainNative
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryInt
import com.indigo.mobileobservatory.domain.observatoryLong
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import org.json.JSONObject

internal data class ApkDeltaByteRange(
    val start: Long,
    val end: Long,
    var cursor: Long = start
) {
    val length: Long get() = end - start
    val remaining: Long get() = (end - cursor).coerceAtLeast(0L)
    val isComplete: Boolean get() = cursor >= end
}

internal data class ApkDeltaPlan(
    val apkSize: Long,
    val reusedBytes: Long,
    val downloadBytes: Long,
    val matchedEntries: Int,
    val totalEntries: Int,
    val reusable: Boolean,
    val ranges: List<ApkDeltaByteRange>
)

internal data class BuiltApkDeltaIndex(
    val apkSize: Long,
    val apkSha256: String,
    val entryCount: Int,
    val deltaIndex: ApkDeltaIndex
)

/**
 * Thin JNI bridge to the Rust `apk_delta` module in `observatory_domain`.
 * All ZIP entry matching, range coalescing, and local assembly logic runs in Rust.
 */
internal object ApkDeltaNative {
    private const val MAX_INFLATED_INDEX_BYTES = 4 * 1024 * 1024

    fun isAvailable(): Boolean = ObservatoryDomainNative.available

    fun buildIndex(apkFile: File): BuiltApkDeltaIndex {
        val response = callObservatoryDomain(
            "apkDelta.buildIndex",
            JSONObject().put("apkPath", apkFile.absolutePath)
        ).observatoryObject() ?: error("apkDelta.buildIndex returned null")

        val rawBytes = Base64.getDecoder().decode(
            requireNotNull(response.opt("indexBase64").observatoryString())
        )
        val compressed = deflateRaw(rawBytes)
        return BuiltApkDeltaIndex(
            apkSize = requireNotNull(response.opt("apkSize").observatoryLong()),
            apkSha256 = requireNotNull(response.opt("apkSha256").observatoryString()),
            entryCount = requireNotNull(response.opt("entryCount").observatoryInt()),
            deltaIndex = ApkDeltaIndex(
                format = ApkDeltaIndex.FORMAT_IOAI_V1,
                encoding = ApkDeltaIndex.ENCODING_DEFLATE_BASE64,
                sha256 = requireNotNull(response.opt("indexSha256").observatoryString()),
                data = Base64.getEncoder().encodeToString(compressed)
            )
        )
    }

    fun prepare(
        localApk: File,
        partFile: File,
        deltaIndex: ApkDeltaIndex,
        mergeGapBytes: Long = DEFAULT_MERGE_GAP_BYTES,
        minReuseBytes: Long = DEFAULT_MIN_REUSE_BYTES,
        maxRanges: Int = DEFAULT_MAX_RANGES,
        applyLocalCopies: Boolean = true
    ): ApkDeltaPlan {
        require(deltaIndex.format == ApkDeltaIndex.FORMAT_IOAI_V1) {
            "Unsupported delta index format: ${deltaIndex.format}"
        }
        require(deltaIndex.encoding == ApkDeltaIndex.ENCODING_DEFLATE_BASE64) {
            "Unsupported delta index encoding: ${deltaIndex.encoding}"
        }

        val rawIndex = inflateRawBase64(deltaIndex.data)
        val rawIndexBase64 = Base64.getEncoder().encodeToString(rawIndex)

        val input = JSONObject()
            .put("localApkPath", localApk.absolutePath)
            .put("partPath", partFile.absolutePath)
            .put("indexBase64", rawIndexBase64)
            .put("indexSha256", deltaIndex.sha256)
            .put("mergeGapBytes", mergeGapBytes)
            .put("minReuseBytes", minReuseBytes)
            .put("maxRanges", maxRanges)
            .put("applyLocalCopies", applyLocalCopies)

        val response = callObservatoryDomain("apkDelta.prepare", input).observatoryObject()
            ?: error("apkDelta.prepare returned null")

        val rangesArray = response.optJSONArray("ranges")
        val ranges = buildList {
            if (rangesArray != null) {
                for (i in 0 until rangesArray.length()) {
                    val item = rangesArray.getJSONObject(i)
                    val start = item.getLong("start")
                    val end = item.getLong("end")
                    add(ApkDeltaByteRange(start = start, end = end, cursor = start))
                }
            }
        }

        return ApkDeltaPlan(
            apkSize = requireNotNull(response.opt("apkSize").observatoryLong()),
            reusedBytes = requireNotNull(response.opt("reusedBytes").observatoryLong()),
            downloadBytes = requireNotNull(response.opt("downloadBytes").observatoryLong()),
            matchedEntries = requireNotNull(response.opt("matchedEntries").observatoryInt()),
            totalEntries = requireNotNull(response.opt("totalEntries").observatoryInt()),
            reusable = requireNotNull(response.opt("reusable").observatoryBoolean()),
            ranges = ranges
        )
    }

    internal fun inflateRawBase64(encoded: String): ByteArray {
        val compressed = Base64.getMimeDecoder().decode(encoded)
        val inflater = Inflater(true)
        try {
            inflater.setInput(compressed)
            val output = ByteArrayOutputStream(compressed.size * 2)
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (!inflater.finished()) {
                val count = try {
                    inflater.inflate(buffer)
                } catch (err: DataFormatException) {
                    throw IllegalArgumentException("Malformed deflate delta index.", err)
                }
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        throw IllegalArgumentException("Truncated deflate delta index.")
                    }
                    break
                }
                total += count
                if (total > MAX_INFLATED_INDEX_BYTES) {
                    throw IllegalArgumentException("Delta index exceeds maximum allowed size.")
                }
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        } finally {
            inflater.end()
        }
    }

    internal fun deflateRaw(raw: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(raw)
            deflater.finish()
            val output = ByteArrayOutputStream(raw.size)
            val buffer = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) {
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray()
        } finally {
            deflater.end()
        }
    }

    const val DEFAULT_MERGE_GAP_BYTES: Long = 65_536L
    const val DEFAULT_MIN_REUSE_BYTES: Long = 262_144L
    const val DEFAULT_MAX_RANGES: Int = 32
}
