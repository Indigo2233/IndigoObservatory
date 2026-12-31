package com.indigo.mobileobservatory.sequence

import java.io.File
import java.io.FileFilter
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SequenceCatalogRefreshTest {
    @get:Rule val files = TemporaryFolder()

    private class CountingDirectory(directory: File) : File(directory.path) {
        val scans = AtomicInteger()
        @Volatile var scanThread: Thread? = null

        override fun listFiles(filter: FileFilter?): Array<File>? {
            scans.incrementAndGet()
            scanThread = Thread.currentThread()
            return super.listFiles(filter)
        }
    }

    @Test
    fun hostPollsUseOneSnapshotUntilAWriteOrControlHandoffWithoutSubscribing() {
        val directory = CountingDirectory(files.newFolder())
        File(directory, "First.json").writeText("{}")
        File(directory, "templates").mkdir()
        File(directory, "templates/Lights.template.json").writeText("{}")
        File(directory, "targets").mkdir()
        File(directory, "targets/M42.json").writeText("{}")
        val job = Job()
        try {
            val runtime = SequenceRuntime(directory, files.newFolder(), CoroutineScope(job), VirtualSequenceHardware())
            val initial = runtime.templateCatalogForStatus(1)
            assertEquals(SequenceTemplateCatalog(listOf("First"), listOf("Lights"), listOf("M42")), initial)
            repeat(100) { assertSame(initial, runtime.templateCatalogForStatus(1)) }
            assertEquals(1, directory.scans.get())

            runtime.save("Plan")
            assertEquals(listOf("First", "Plan"), runtime.templateCatalogForStatus(1).templates)
            assertEquals(2, directory.scans.get())
            File(directory, "Extra.json").writeText("{}")
            assertEquals(listOf("Extra", "First", "Plan"), runtime.templateCatalogForStatus(2).templates)
            assertEquals(3, directory.scans.get())
            assertTrue(job.children.none())
        } finally {
            job.cancel()
        }
    }

    @Test
    fun activePagesShareListingsAndRefreshOnlyAfterLibraryChangesOrReturn() = runBlocking {
        val directory = CountingDirectory(files.newFolder())
        File(directory, "First.json").writeText("{}")
        val job = Job()
        val scope = CoroutineScope(job + Dispatchers.Unconfined)
        try {
            val runtime = SequenceRuntime(directory, files.newFolder(), scope, VirtualSequenceHardware())
            val catalog = runtime.localTemplateCatalog
            suspend fun expect(value: SequenceTemplateCatalog) {
                withTimeout(5_000) { catalog.first { it == value } }
            }
            val original = SequenceTemplateCatalog(templates = listOf("First"))
            val camera = catalog.launchIn(scope)
            expect(original)
            val editor = catalog.launchIn(scope)
            runtime.setMode(SequenceEditorMode.Advanced)
            runtime.addTarget("M42", 5.5, -5.0)
            val target = runtime.listSequenceTargets().single()
            repeat(100) { assertEquals(original, catalog.value) }
            assertNotSame(Thread.currentThread(), directory.scanThread)
            assertEquals(1, directory.scans.get())

            runtime.save("Plan")
            val saved = original.copy(templates = listOf("First", "Plan"))
            expect(saved)
            assertTrue(runtime.saveSetTemplate(target.first))
            expect(saved.copy(setTemplates = listOf("M42")))
            assertTrue(runtime.saveTargetSnippet(target.first))
            expect(saved.copy(setTemplates = listOf("M42"), savedTargets = listOf("M42")))
            assertTrue(runtime.renameSnippet("target", "M42", "Orion"))
            assertTrue(runtime.deleteSnippet("set", "M42"))
            expect(saved.copy(savedTargets = listOf("Orion")))
            assertTrue(runtime.deleteSnippet("target", "Orion"))
            runtime.renameTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, "Plan", "Other")
            expect(original.copy(templates = listOf("First", "Other")))
            runtime.deleteTemplateLibraryEntry(SequenceTemplateKind.SEQUENCE, "Other")
            expect(original)
            assertEquals(listOf(target), runtime.listSequenceTargets())

            camera.cancelAndJoin()
            editor.cancelAndJoin()
            File(directory, "Added.json").writeText("{}")
            expect(original.copy(templates = listOf("Added", "First")))
        } finally {
            job.cancelAndJoin()
        }
    }
}
