package com.indigo.mobileobservatory.media

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.astrometry.SolveFailureArchive
import com.indigo.mobileobservatory.recording.MediaLibrary
import com.indigo.mobileobservatory.remote.*
import com.indigo.mobileobservatory.stacking.LinearImage
import com.indigo.mobileobservatory.stacking.StackFitsWriter
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaRenameInstrumentedTest {
    @Test fun remoteRenameMovesTheLocallySavedRecipeToItsNewPath() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val store = ViewModelStore()
        lateinit var vm: CameraViewModel
        instrumentation.runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
        }
        val root = requireNotNull(vm.getCapturesDir()).canonicalFile
        val folder = root.resolve("FITS").apply { mkdirs() }
        val source = folder.resolve("test-${UUID.randomUUID()}.fits")
        val target = folder.resolve("renamed-${UUID.randomUUID()}.fits")
        val recipes = app.filesDir.resolve("image-recipes")
        fun recipeFile(file: File): File {
            val key = MessageDigest.getInstance("SHA-256").digest(file.canonicalPath.toByteArray())
            return recipes.resolve(key.joinToString("") { "%02x".format(it.toInt() and 255) } + ".json")
        }
        try {
            StackFitsWriter.write(source, LinearImage(16, 16, 1, FloatArray(256) { it / 256f }))
            val settings = MediaImageEditSettings(gamma = 1.5f)
            val local = MediaEditRecipeStore(recipes)
            local.save(MediaImageEditing.prepare(source), settings)
            assertTrue(recipeFile(source).isFile)
            val entry = requireNotNull(RemoteFileRepository(root, null).findByFile(source, "captures"))
            // Use the real in-process dispatcher without opening a LAN listener.
            val host = vm.remoteObservatory
            @Suppress("UNCHECKED_CAST")
            val state = host.javaClass.getDeclaredField("_state").apply { isAccessible = true }
                .get(host) as MutableStateFlow<RemoteObservatoryState>
            state.value = state.value.copy(phase = RemoteHostPhase.RUNNING)
            val request = RemoteRequestContext("test", RemoteSessionRole.CONTROL, RemoteClientKind.WEB,
                RemoteControlState(held = true, isController = true, epoch = 42L))
            val command = RemoteCommand.RenameRemoteFile(entry.id, target.nameWithoutExtension)
            val response = JSONObject(host.execute(request, RemoteCommandEnvelope("test", command)))
            assertTrue(response.toString(), response.getBoolean("ok"))
            assertFalse(source.exists())
            assertFalse(recipeFile(source).exists())
            assertEquals(settings, local.load(target)?.settings)
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            for (file in listOf(source, target)) {
                recipeFile(file).delete()
                file.delete()
            }
        }
    }

    @Test fun renameKeepsCaptureContextAndLineageOnAndroidStorage() {
        val root = File.createTempFile("media-rename", "").let { temporary ->
            temporary.delete()
            temporary.mkdirs()
            temporary
        }
        try {
            val source = File(root, "capture.ser").apply { writeText("frames") }
            File(root, "capture.ser.capture.json").writeText("""{"valid":true}""")
            SolveFailureArchive.logFor(source).writeText("diagnostics")
            val sibling = File(root, "stack-linear.fits").apply { writeText("pixels") }
            MediaLineage.sidecar(sibling).writeText(
                """{"source":"${source.name}","sourceFingerprint":"${source.absolutePath}:${source.length()}:${source.lastModified()}"}"""
            )
            val indexed = listOf(MediaLibrary.describe(source)!!, MediaLibrary.describe(sibling)!!)

            val renamed = MediaRename.rename(source, "M42 Flat", indexed)

            assertEquals("M42 Flat.ser", renamed.name)
            assertFalse(source.exists())
            assertTrue(File(root, "M42 Flat.ser.capture.json").isFile)
            assertTrue(File(root, "M42 Flat.ser.solve.txt").isFile)
            assertTrue(MediaLineage.sidecar(sibling).readText().contains("M42 Flat.ser"))
        } finally {
            root.deleteRecursively()
        }
    }
}
