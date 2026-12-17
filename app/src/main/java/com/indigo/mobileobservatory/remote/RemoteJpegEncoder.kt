package com.indigo.mobileobservatory.remote

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.indigo.mobileobservatory.camera.StreamingJpeg
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread
import kotlin.math.min

/** Copies one immutable preview frame into the Rust streaming JPEG encoder. */
internal object RemoteJpegEncoder {
    private const val BAND_ROWS = 64

    fun encode(source: Bitmap): ByteArray {
        require(source.width in 1..20_000 && source.height in 1..20_000)
        val bitmap = if (source.config == Bitmap.Config.ARGB_8888) source.copy(Bitmap.Config.ARGB_8888, false)
        else source.copy(Bitmap.Config.ARGB_8888, false)
        requireNotNull(bitmap) { "preview bitmap cannot be copied" }
        val pipe = ParcelFileDescriptor.createPipe()
        val input = ParcelFileDescriptor.AutoCloseInputStream(pipe[0])
        val output = ByteArrayOutputStream()
        val reader = thread(name = "remote-jpeg-reader", isDaemon = true) {
            input.use { stream -> stream.copyTo(output, 64 * 1024) }
        }
        try {
            StreamingJpeg.write(pipe[1].fileDescriptor, bitmap.width, bitmap.height, BAND_ROWS) { firstRow, pixels ->
                val rows = min(BAND_ROWS, bitmap.height - firstRow)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, firstRow, bitmap.width, rows)
            }
            pipe[1].close()
            reader.join()
            return output.toByteArray()
        } finally {
            runCatching { pipe[1].close() }
            bitmap.recycle()
        }
    }
}
