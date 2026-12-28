package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.remote.RemoteCommand
import com.indigo.mobileobservatory.remote.RemoteCommandCodec
import com.indigo.mobileobservatory.remote.RemoteSequenceRevision
import com.indigo.mobileobservatory.remote.validateRemoteSequenceCommand
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HostSequenceLibraryTest {
    @Test
    fun hostLibrarySupportsSaveReadRenameAndDeleteWithOverwriteGuard() = runTest {
        val dir = Files.createTempDirectory("host-seq-lib").toFile()
        try {
            val runtime = SequenceRuntime(dir, dir, backgroundScope, VirtualSequenceHardware())
            val docA = emptyAdvancedSequence("Indoor Bench A").toJson()
            val docB = emptyAdvancedSequence("Indoor Bench B").toJson()

            val savedA = runtime.saveTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, "Bench A", docA)
            val savedB = runtime.saveTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, "Bench B", docB)
            assertEquals(listOf(savedA, savedB), runtime.templateNames())
            assertTrue(runtime.readTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, savedA).contains("Indoor Bench A"))

            try {
                runtime.renameTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, savedA, savedB)
                fail("Expected duplicate rename to fail")
            } catch (_: IllegalArgumentException) {
                // Expected
            }

            val renamed = runtime.renameTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, savedA, "Bench Renamed")
            assertEquals(listOf(savedB, renamed).sorted(), runtime.templateNames())
            assertTrue(File(dir, "$renamed.json").isFile)
            assertFalse(File(dir, "$savedA.json").exists())

            runtime.deleteTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, renamed)
            assertEquals(listOf(savedB), runtime.templateNames())
            assertFalse(File(dir, "$renamed.json").exists())

            try {
                runtime.deleteTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, renamed)
                fail("Expected deleting missing template to fail")
            } catch (_: IllegalStateException) {
                // Expected
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun remoteImportRoutesSequenceDirectlyToHostInsteadOfLocalStorage() = runTest {
        val dir = Files.createTempDirectory("remote-seq-import").toFile()
        try {
            val runtime = SequenceRuntime(dir, dir, this, VirtualSequenceHardware())
            var importedName: String? = null
            var importedJson: String? = null
            var deletedName: String? = null
            var renamedPair: Pair<String, String>? = null
            val session = object : SequenceRemoteSession {
                override val state: StateFlow<SequenceRunState> = MutableStateFlow(SequenceRunState(SequencePhase.Idle))
                override val plannedFrames: StateFlow<Int?> = MutableStateFlow(null)
                override val requiresSkip: StateFlow<Boolean> = MutableStateFlow(false)
                override val templateCatalog: StateFlow<SequenceTemplateCatalog> =
                    MutableStateFlow(SequenceTemplateCatalog(templates = listOf("Bench")))
                override fun start(
                    draft: SimpleSequenceDraft,
                    mode: SequenceEditorMode,
                    documentJson: String?,
                    confirmRestart: Boolean
                ) = Unit
                override fun pause() = Unit
                override fun resume() = Unit
                override fun stop() = Unit
                override fun skip() = Unit
                override fun skipToEnd() = Unit
                override fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String) = Unit
                override fun loadTemplate(
                    kind: SequenceTemplateKind,
                    name: String,
                    onLoaded: (Result<String>) -> Unit
                ) = Unit
                override fun importSequence(
                    name: String,
                    json: String,
                    onImported: (Result<String>) -> Unit
                ) {
                    importedName = name
                    importedJson = json
                    onImported(Result.success(name))
                }
                override fun deleteTemplate(
                    kind: SequenceTemplateKind,
                    name: String,
                    onResult: (Result<Unit>) -> Unit
                ) {
                    deletedName = name
                    onResult(Result.success(Unit))
                }
                override fun renameTemplate(
                    kind: SequenceTemplateKind,
                    name: String,
                    newName: String,
                    onResult: (Result<String>) -> Unit
                ) {
                    renamedPair = name to newName
                    onResult(Result.success(newName))
                }
            }
            runtime.attachRemote(session)

            val json = emptyAdvancedSequence("Remote Test").toJson()
            runtime.importJson("indoor_bench.json", json)
            assertEquals("indoor_bench", importedName)
            assertTrue(importedJson!!.contains("Remote Test"))
            assertFalse(File(dir, "indoor_bench.json").exists())

            runtime.renameSequenceTemplate("Bench", "Bench2")
            assertEquals("Bench" to "Bench2", renamedPair)

            runtime.deleteSequenceTemplate("Bench2")
            assertEquals("Bench2", deletedName)
            runtime.attachRemote(null)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failedRemoteImportDoesNotReplaceLocalDocument() = runTest {
        val dir = Files.createTempDirectory("remote-seq-import-fail").toFile()
        try {
            val runtime = SequenceRuntime(dir, dir, backgroundScope, VirtualSequenceHardware())
            val original = emptyAdvancedSequence("Original Plan")
            runtime.importUnsavedDocument(original.toJson())
            val session = object : SequenceRemoteSession {
                override val state: StateFlow<SequenceRunState> = MutableStateFlow(SequenceRunState(SequencePhase.Idle))
                override val plannedFrames: StateFlow<Int?> = MutableStateFlow(null)
                override val requiresSkip: StateFlow<Boolean> = MutableStateFlow(false)
                override val templateCatalog: StateFlow<SequenceTemplateCatalog> =
                    MutableStateFlow(SequenceTemplateCatalog())
                override fun start(
                    draft: SimpleSequenceDraft,
                    mode: SequenceEditorMode,
                    documentJson: String?,
                    confirmRestart: Boolean
                ) = Unit
                override fun pause() = Unit
                override fun resume() = Unit
                override fun stop() = Unit
                override fun skip() = Unit
                override fun skipToEnd() = Unit
                override fun saveTemplate(kind: SequenceTemplateKind, name: String, json: String) = Unit
                override fun loadTemplate(
                    kind: SequenceTemplateKind,
                    name: String,
                    onLoaded: (Result<String>) -> Unit
                ) = Unit
                override fun importSequence(
                    name: String,
                    json: String,
                    onImported: (Result<String>) -> Unit
                ) {
                    onImported(Result.failure(IllegalStateException("sequence_changed")))
                }
            }
            runtime.attachRemote(session)
            var callbackResult: Result<String>? = null
            runtime.importJson("rejected.json", emptyAdvancedSequence("Rejected Plan").toJson()) {
                callbackResult = it
            }
            assertTrue(callbackResult?.isFailure == true)
            assertEquals("Original Plan", runtime.document.value?.textField("Name"))
            runtime.attachRemote(null)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun remoteSequenceLibraryCommandsRoundTripAndEnforceRevisionGuards() {
        val saveApply = RemoteCommand.SaveSequenceTemplate(
            kind = "sequence",
            name = "Bench",
            json = "{}",
            expectedRevision = 4,
            apply = true
        )
        val encodedSave = RemoteCommandCodec.encode(saveApply)
        assertEquals(saveApply, RemoteCommandCodec.parse(encodedSave.toString()))

        val deleteCmd = RemoteCommand.DeleteSequenceTemplate(
            kind = "sequence",
            name = "Bench",
            expectedRevision = 4
        )
        assertEquals(deleteCmd, RemoteCommandCodec.parse(RemoteCommandCodec.encode(deleteCmd).toString()))

        val renameCmd = RemoteCommand.RenameSequenceTemplate(
            kind = "sequence",
            name = "Bench",
            newName = "Bench_v2",
            expectedRevision = 4
        )
        assertEquals(renameCmd, RemoteCommandCodec.parse(RemoteCommandCodec.encode(renameCmd).toString()))

        val plan = RemoteSequenceRevision.Plan(revision = 4, title = "Bench", complete = true)
        validateRemoteSequenceCommand(
            command = deleteCmd,
            review = plan,
            mode = SequenceEditorMode.Advanced,
            running = false,
            locked = false,
            interrupted = false,
            autofocusBusy = false
        )
        validateRemoteSequenceCommand(
            command = renameCmd,
            review = plan,
            mode = SequenceEditorMode.Simple,
            running = false,
            locked = false,
            interrupted = false,
            autofocusBusy = false
        )
        try {
            validateRemoteSequenceCommand(
                command = deleteCmd.copy(expectedRevision = 3),
                review = plan,
                mode = SequenceEditorMode.Advanced,
                running = false,
                locked = false,
                interrupted = false,
                autofocusBusy = false
            )
            fail("Expected stale revision to be rejected")
        } catch (error: IllegalArgumentException) {
            assertEquals("sequence_changed", error.message)
        }
    }
}
