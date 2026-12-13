package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.stacking.PixelTraits
import java.nio.ByteOrder

/** Independent test oracle for the pre-migration Kotlin implementation. */
internal object SoftwareBinningOracle {
    fun apply(frame: FrameData, traits: PixelTraits?, bin: Int): FrameData {
        if (bin <= 1) return frame
        val outputWidth = frame.width / bin
        val outputHeight = frame.height / bin
        if (outputWidth < 1 || outputHeight < 1) return frame
        val bytesPerPixel = frame.pixelFormat.bytesPerPixel
        val littleEndian = traits?.byteOrder != ByteOrder.BIG_ENDIAN
        val destination = ByteArray(outputWidth * outputHeight * bytesPerPixel)
        if (frame.pixelFormat.isBayer) {
            binBayer(
                frame.data,
                frame.width,
                frame.height,
                destination,
                outputWidth,
                outputHeight,
                bin,
                bytesPerPixel,
                littleEndian
            )
        } else when (bytesPerPixel) {
            1 -> binMono8(frame.data, frame.width, destination, outputWidth, outputHeight, bin)
            2 -> binMono16(
                frame.data,
                frame.width,
                destination,
                outputWidth,
                outputHeight,
                bin,
                littleEndian
            )
            3 -> binRgb24(frame.data, frame.width, destination, outputWidth, outputHeight, bin)
            6 -> binRgb48(
                frame.data,
                frame.width,
                destination,
                outputWidth,
                outputHeight,
                bin,
                littleEndian
            )
            else -> return frame
        }
        return frame.copy(data = destination, width = outputWidth, height = outputHeight)
    }

    private fun binBayer(
        source: ByteArray,
        width: Int,
        height: Int,
        destination: ByteArray,
        outputWidth: Int,
        outputHeight: Int,
        bin: Int,
        bytesPerPixel: Int,
        littleEndian: Boolean
    ) {
        for (y in 0 until outputHeight) for (x in 0 until outputWidth) {
            val firstX = (x / 2) * (2 * bin) + (x and 1)
            val firstY = (y / 2) * (2 * bin) + (y and 1)
            var sum = 0L
            var count = 0
            for (dy in 0 until bin) {
                val sourceY = firstY + dy * 2
                if (sourceY >= height) break
                for (dx in 0 until bin) {
                    val sourceX = firstX + dx * 2
                    if (sourceX >= width) break
                    val offset = (sourceY * width + sourceX) * bytesPerPixel
                    sum += if (bytesPerPixel == 2) {
                        read16(source, offset, littleEndian)
                    } else {
                        source[offset].toInt() and 255
                    }
                    count++
                }
            }
            val value = (sum / count.coerceAtLeast(1)).toInt()
            val offset = (y * outputWidth + x) * bytesPerPixel
            if (bytesPerPixel == 2) {
                write16(destination, offset, value, littleEndian)
            } else {
                destination[offset] = value.toByte()
            }
        }
    }

    fun binMono8(
        source: ByteArray,
        sourceWidth: Int,
        destination: ByteArray,
        outputWidth: Int,
        outputHeight: Int,
        bin: Int
    ) {
        val area = bin * bin
        var destinationIndex = 0
        for (outputY in 0 until outputHeight) {
            val row = outputY * bin
            for (outputX in 0 until outputWidth) {
                val column = outputX * bin
                var sum = 0
                for (by in 0 until bin) {
                    val sourceIndex = (row + by) * sourceWidth + column
                    for (bx in 0 until bin) {
                        sum += source[sourceIndex + bx].toInt() and 0xFF
                    }
                }
                destination[destinationIndex++] = (sum / area).toByte()
            }
        }
    }

    fun binMono16(
        source: ByteArray,
        sourceWidth: Int,
        destination: ByteArray,
        outputWidth: Int,
        outputHeight: Int,
        bin: Int,
        littleEndian: Boolean = true
    ) {
        val area = bin * bin
        var destinationIndex = 0
        for (outputY in 0 until outputHeight) {
            val row = outputY * bin
            for (outputX in 0 until outputWidth) {
                val column = outputX * bin
                var sum = 0L
                for (by in 0 until bin) {
                    var sourceIndex = ((row + by) * sourceWidth + column) * 2
                    for (bx in 0 until bin) {
                        sum += read16(source, sourceIndex, littleEndian)
                        sourceIndex += 2
                    }
                }
                write16(destination, destinationIndex, (sum / area).toInt(), littleEndian)
                destinationIndex += 2
            }
        }
    }

    fun binRgb24(
        source: ByteArray,
        sourceWidth: Int,
        destination: ByteArray,
        outputWidth: Int,
        outputHeight: Int,
        bin: Int
    ) {
        val area = bin * bin
        var destinationIndex = 0
        for (outputY in 0 until outputHeight) {
            val row = outputY * bin
            for (outputX in 0 until outputWidth) {
                val column = outputX * bin
                var red = 0
                var green = 0
                var blue = 0
                for (by in 0 until bin) {
                    var sourceIndex = ((row + by) * sourceWidth + column) * 3
                    for (bx in 0 until bin) {
                        red += source[sourceIndex].toInt() and 0xFF
                        green += source[sourceIndex + 1].toInt() and 0xFF
                        blue += source[sourceIndex + 2].toInt() and 0xFF
                        sourceIndex += 3
                    }
                }
                destination[destinationIndex++] = (red / area).toByte()
                destination[destinationIndex++] = (green / area).toByte()
                destination[destinationIndex++] = (blue / area).toByte()
            }
        }
    }

    fun binRgb48(
        source: ByteArray,
        sourceWidth: Int,
        destination: ByteArray,
        outputWidth: Int,
        outputHeight: Int,
        bin: Int,
        littleEndian: Boolean = true
    ) {
        val area = bin * bin
        var destinationIndex = 0
        for (outputY in 0 until outputHeight) {
            val row = outputY * bin
            for (outputX in 0 until outputWidth) {
                val column = outputX * bin
                var red = 0L
                var green = 0L
                var blue = 0L
                for (by in 0 until bin) {
                    var sourceIndex = ((row + by) * sourceWidth + column) * 6
                    for (bx in 0 until bin) {
                        red += read16(source, sourceIndex, littleEndian)
                        green += read16(source, sourceIndex + 2, littleEndian)
                        blue += read16(source, sourceIndex + 4, littleEndian)
                        sourceIndex += 6
                    }
                }
                write16(destination, destinationIndex, (red / area).toInt(), littleEndian)
                destinationIndex += 2
                write16(destination, destinationIndex, (green / area).toInt(), littleEndian)
                destinationIndex += 2
                write16(destination, destinationIndex, (blue / area).toInt(), littleEndian)
                destinationIndex += 2
            }
        }
    }

    private fun read16(source: ByteArray, index: Int, littleEndian: Boolean): Int {
        val first = source[index].toInt() and 255
        val second = source[index + 1].toInt() and 255
        return if (littleEndian) first or (second shl 8) else (first shl 8) or second
    }

    private fun write16(destination: ByteArray, index: Int, value: Int, littleEndian: Boolean) {
        destination[index] = (if (littleEndian) value else value ushr 8).toByte()
        destination[index + 1] = (if (littleEndian) value ushr 8 else value).toByte()
    }
}
