package com.indigo.mobileobservatory.quality

import android.app.Application
import android.os.Debug
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Alternate two real files to bound disk use. This exercises pin+matching, decoded
 * full-frame overview and 9 native windows, not the cost of switching a directory of 100 files.
 * Runs only with -e starPreviewPerf true on the simulated capture screen.
 */
internal fun profileSavedInspection(
    vm: CameraViewModel, app: Application, destination: File, sample: (Int) -> Unit
) = runBlocking(Dispatchers.IO) {
    val service = StarInspectionService(this, InspectionSources(vm))
    val owner = StarInspectionService.LOCAL
    val directory = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "inspection-profile").toFile()
    val output = File(destination, "inspection-switches.csv")
    val runtime = Runtime.getRuntime()
    output.writeText("width,step,nanos,pin_ms,atlas_ms,native,heap,gc\n")
    try {
        for ((width, height) in listOf(4_000 to 3_000, 6_000 to 4_000)) {
            val originals = listOf(File(directory, "a.fits"), File(directory, "b.fits"))
            writeSequencePerformanceFits(originals[0], width, height)
            originals[0].copyTo(originals[1])
            var previous = ""
            repeat(103) { number ->
                val step = number - 2
                val request = mapOf("action" to "pin", "source" to "saved",
                    "id" to originals[number % 2].absolutePath, "lock" to previous)
                val start = System.nanoTime()
                val info = service.record(request, owner) { true }
                val pinned = System.nanoTime()
                val id = info.getString("key")
                check(id != previous && info.getBoolean("canMeasure"))
                check(info.getInt("width") == width && info.getInt("height") == height)
                service.image(mapOf("action" to "atlas", "key" to id), owner, { true }) { atlas ->
                    check(atlas.width == 768 && atlas.height == 768)
                    // Test consumer only. No reference to this atlas was passed to Compose.
                    atlas.recycle()
                }
                val now = System.nanoTime()
                output.appendText(listOf(width, step, now, (pinned - start) / 1e6, (now - pinned) / 1e6,
                    Debug.getNativeHeapAllocatedSize(), runtime.totalMemory() - runtime.freeMemory(),
                    Debug.getRuntimeStats()["art.gc.gc-count"]).joinToString(",") + "\n")
                if (step >= 0 && step % 10 == 0) sample(step + if (width == 4000) 0 else 101)
                previous = id
            }
            service.discard(owner, previous)
            originals.forEach { check(it.delete()) }
        }
    } finally {
        service.discard()
        directory.deleteRecursively()
    }
}
