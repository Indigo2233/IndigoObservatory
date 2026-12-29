package com.indigo.mobileobservatory.camera.uvc

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Freeze the last report from the same run before launching the document picker. */
internal fun captureRecord(session: Long, still: String, events: List<String>, failure: String?): String =
    buildString {
        append(still)
        events.lastOrNull { it.startsWith("session=$session ") && " frames=" in it }?.let {
            append("\nLast stream report\n").append(it)
        }
        if (failure != null) append("\nStream error: ").append(failure)
    }

/** The MJPEG payload is already encoded. The other formats use the displayed diagnostic luma. */
internal fun writeUvcArchive(
    output: OutputStream,
    metadata: String,
    jpeg: ByteArray?,
    writePng: (OutputStream) -> Unit
) {
    ZipOutputStream(output).use { zip ->
        zip.putNextEntry(ZipEntry(if (jpeg != null) "frame.jpg" else "luma.png"))
        if (jpeg != null) zip.write(jpeg) else writePng(zip)
        zip.closeEntry()
        zip.putNextEntry(ZipEntry("capture.txt"))
        zip.write(metadata.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}
