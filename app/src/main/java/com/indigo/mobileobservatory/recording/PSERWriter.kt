package com.indigo.mobileobservatory.recording

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant

/**
 * Writes packed SER (PSER) files. 10-bit pixels are packed as 5 bytes per 4 pixels,
 * 12-bit pixels as 3 bytes per 2 pixels. 8-bit data is stored as-is.
 * The header uses "PSER-RECORDER" as file ID and stores the native bit depth
 * in PixelDepthPerPlane, allowing the PC converter to reconstruct 16-bit SER.
 */
class PSERWriter(private val file: File) {

    companion object {
        private const val HEADER_SIZE = 178

        private const val COLOR_MONO = 0
        private const val COLOR_BAYER_RGGB = 8
        private const val COLOR_BAYER_GRBG = 9
        private const val COLOR_BAYER_GBRG = 10
        private const val COLOR_BAYER_BGGR = 11

        fun packedBytesPerFrame(w: Int, h: Int, nativeBits: Int): Int {
            require(w > 0 && h > 0 && nativeBits in listOf(8, 10, 12, 14, 16))
            val bits = Math.multiplyExact(w.toLong() * h, nativeBits.toLong())
            val size = Math.addExact(bits, 7L) / 8L
            require(size <= Int.MAX_VALUE) { "PSER frame exceeds buffer limit" }
            return size.toInt()
        }
    }

    private var raf: RandomAccessFile? = null
    private var frameCount = 0
    private var width = 0
    private var height = 0
    private var nativeBits = 8
    private var colorId = COLOR_MONO
    private var packedFrameSize = 0
    private val frameIndex = SerFrameIndex()
    private var packBuffer: ByteArray? = null

    var totalBytesWritten: Long = 0
        private set

    fun open(w: Int, h: Int, format: PixelFormat, cameraName: String? = null, filterName: String? = null) {
        require(!format.isRgb) { "RGB frames cannot be written as packed SER; choose standard SER" }
        width = w
        height = h
        nativeBits = format.nativeBits
        colorId = when {
            format.name.startsWith("BAYER_RG") -> COLOR_BAYER_RGGB
            format.name.startsWith("BAYER_GR") -> COLOR_BAYER_GRBG
            format.name.startsWith("BAYER_GB") -> COLOR_BAYER_GBRG
            format.name.startsWith("BAYER_BG") -> COLOR_BAYER_BGGR
            else -> COLOR_MONO
        }
        packedFrameSize = packedBytesPerFrame(w, h, nativeBits)
        frameCount = 0
        totalBytesWritten = 0
        frameIndex.clear()
        packBuffer = ByteArray(packedFrameSize)

        raf = RandomAccessFile(file, "rw")
        raf!!.setLength(0)
        writeHeader(cameraName, filterName)
    }

    private var upscaleBuf: ByteArray? = null

    fun writeFrame(frame: FrameData, readoutUtc: Instant? = null) {
        val r = raf ?: return
        val buf = packBuffer ?: return
        require(frame.width == width && frame.height == height && !frame.pixelFormat.isRgb) { "PSER frame layout changed while recording" }
        require(frame.data.size.toLong() >= width.toLong() * height * frame.pixelFormat.bytesPerPixel) { "Truncated PSER input frame" }

        if (nativeBits <= 8) {
            val writeLen = packedFrameSize.coerceAtMost(frame.data.size)
            r.write(frame.data, 0, writeLen)
        } else {
            val frameBpp = frame.pixelFormat.bytesPerPixel
            val src: ByteArray
            if (frameBpp < 2) {
                val pixels = width * height
                var ub = upscaleBuf
                if (ub == null || ub.size < pixels * 2) {
                    ub = ByteArray(pixels * 2)
                    upscaleBuf = ub
                }
                val shift = nativeBits - 8
                for (i in 0 until pixels) {
                    if (i < frame.data.size) {
                        val v = (frame.data[i].toInt() and 0xFF) shl shift
                        ub[i * 2] = (v and 0xFF).toByte()
                        ub[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                    } else {
                        ub[i * 2] = 0
                        ub[i * 2 + 1] = 0
                    }
                }
                src = ub
            } else {
                src = frame.data
            }
            packPixels(src, buf, width * height, nativeBits)
            r.write(buf, 0, packedFrameSize)
        }

        frameIndex.add(readoutUtc)
        frameCount++
        totalBytesWritten += packedFrameSize
        frameIndex.writeCount(r, frameCount)
    }

    fun close() {
        val r = raf ?: return
        raf = null
        packBuffer = null
        r.use {
            frameIndex.writeTrailer(it, HEADER_SIZE.toLong() + packedFrameSize.toLong() * frameCount)
            frameIndex.writeCount(it, frameCount)
        }
    }

    val isOpen: Boolean get() = raf != null
    val currentFrameCount: Int get() = frameCount

    private fun packPixels(src: ByteArray, dst: ByteArray, pixelCount: Int, bits: Int) {
        val packed = ImagingCodecNative.pserPack(src, bits, pixelCount)
        require(packed.size == dst.size) { "native_pser_pack_size" }
        packed.copyInto(dst)
    }

    private fun writeHeader(cameraName: String?, filterName: String?) {
        val r = raf ?: return
        val header = ImagingCodecNative.serHeader(
            pser = true,
            colorId = colorId,
            width = width,
            height = height,
            bitDepth = nativeBits,
            frameCount = 0,
            observer = "MobileObservatory",
            instrument = cameraName ?: "Camera",
            telescope = filterName ?: "",
            fileTime = SerFrameIndex.fileTime(null)
        )
        r.seek(0)
        r.write(header)
    }

}
