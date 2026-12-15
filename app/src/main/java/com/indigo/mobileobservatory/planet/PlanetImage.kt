package com.indigo.mobileobservatory.planet

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat

/** Reconstructs the local luminance support used by planetary tracking. */
internal class PlanetImage(
    private val frame: FrameData,
    private val littleEndian: Boolean = true,
    private val bgr: Boolean = false
) {
    val width = frame.width
    val height = frame.height
    val bayer = frame.pixelFormat.isBayer
    val bits = frame.pixelFormat.nativeBits
    val sensorOffset = if (bayer) .5 else 0.0
    private val data = frame.data
    private val stride = frame.pixelFormat.bytesPerPixel
    private var patch = IntArray(0)
    private var patchX = 0
    private var patchY = 0
    private var patchWidth = 0
    private var patchHeight = 0
    internal val cachedPixels get() = patch.size

    fun beginMeasurement(baseX: Int, baseY: Int, search: Int) {
        patchWidth = 0
        if (!bayer) return
        val radius = search + 12
        patchX = maxOf(baseX - radius, 0)
        patchY = maxOf(baseY - radius, 0)
        val columns = minOf(baseX + radius, width - 1) - patchX + 1
        val rows = minOf(baseY + radius, height - 1) - patchY + 1
        val area = columns.toLong() * rows
        if (columns <= 0 || rows <= 0 || area > 4096) return
        if (patch.size < area) patch = IntArray(area.toInt())
        patch.fill(-1, 0, area.toInt())
        patchWidth = columns
        patchHeight = rows
    }

    fun value(x: Int, y: Int): Int {
        if (!bayer) return PlanetPixelAccess.raw(frame, x, y, littleEndian, bgr)
        val localX = x - patchX
        val localY = y - patchY
        if (localX !in 0 until patchWidth || localY !in 0 until patchHeight) return reconstruct(x, y)
        val index = localY * patchWidth + localX
        val cached = patch[index]
        if (cached >= 0) return cached
        return reconstruct(x, y).also { patch[index] = it }
    }

    private fun reconstruct(x: Int, y: Int): Int {
        val offset = (y * width + x) * stride
        var sum = scalar(offset)
        if (x < width - 1) sum += scalar(offset + stride)
        if (y < height - 1) {
            val nextRow = offset + width * stride
            sum += scalar(nextRow)
            if (x < width - 1) sum += scalar(nextRow + stride)
        }
        return sum ushr ((if (x < width - 1) 1 else 0) + (if (y < height - 1) 1 else 0))
    }

    private fun scalar(offset: Int): Int = if (stride == 1) data[offset].toInt() and 255 else
        PlanetPixelAccess.u16(data, offset, littleEndian)
}

internal object PlanetPixelAccess {
    fun raw(frame: FrameData, x: Int, y: Int, littleEndian: Boolean = true, bgr: Boolean = false): Int {
        val index = y * frame.width + x
        return when (frame.pixelFormat) {
            PixelFormat.RGB24 -> {
                val base = index * 3
                val red = base + if (bgr) 2 else 0
                val blue = base + if (bgr) 0 else 2
                ((frame.data[red].toInt() and 255) * 299 + (frame.data[base + 1].toInt() and 255) * 587 +
                    (frame.data[blue].toInt() and 255) * 114) / 1000
            }
            PixelFormat.RGB48 -> {
                val base = index * 6
                if (base + 5 >= frame.data.size) 0 else
                    (u16(frame.data, base + if (bgr) 4 else 0, littleEndian) * 299 +
                        u16(frame.data, base + 2, littleEndian) * 587 +
                        u16(frame.data, base + if (bgr) 0 else 4, littleEndian) * 114) / 1000
            }
            else -> if (frame.pixelFormat.bytesPerPixel == 1) {
                if (index >= frame.data.size) 0 else frame.data[index].toInt() and 255
            } else {
                val base = index * 2
                if (base + 1 >= frame.data.size) 0 else u16(frame.data, base, littleEndian)
            }
        }
    }

    fun peak(frame: FrameData, x: Int, y: Int): Int {
        val index = (y * frame.width + x) * frame.pixelFormat.bytesPerPixel
        return when (frame.pixelFormat) {
            PixelFormat.RGB24 -> maxOf(
                frame.data[index].toInt() and 255,
                frame.data[index + 1].toInt() and 255,
                frame.data[index + 2].toInt() and 255
            )
            PixelFormat.RGB48 -> maxOf(
                u16(frame.data, index),
                u16(frame.data, index + 2),
                u16(frame.data, index + 4)
            )
            else -> raw(frame, x, y)
        }
    }

    internal fun u16(data: ByteArray, index: Int, littleEndian: Boolean = true): Int {
        val a = data[index].toInt() and 255
        val b = data[index + 1].toInt() and 255
        return if (littleEndian) a or (b shl 8) else (a shl 8) or b
    }
}
