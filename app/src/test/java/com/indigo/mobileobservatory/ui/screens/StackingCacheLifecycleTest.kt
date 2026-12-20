package com.indigo.mobileobservatory.ui.screens

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StackingCacheLifecycleTest {
    private fun TestScope.newLifecycle(
        owner: MutableStateFlow<StackCacheOwnerState>,
        onClear: () -> Unit
    ) = StackCacheLifecycle(
        ownerState = owner,
        clearOfflineSource = onClear,
        launchDrain = { block -> backgroundScope.launch { block() } }
    )

    private fun tempDir(label: String): File =
        Files.createTempDirectory("indigo-$label").toFile()

    private fun tempFile(root: File, name: String, bytes: String = name): File =
        File(root, name).apply {
            parentFile?.mkdirs()
            writeText(bytes)
        }

    @Test
    fun legacyGroupStaysOpenWhileBusyThenReleasesAfterLeave() = runTest {
        val root = tempDir("stack-cache-legacy-leave")
        val first = tempFile(root, "first.ser")
        val second = tempFile(root, "second.ser")
        val group = listOf(first, second)
        val owner = MutableStateFlow(StackCacheOwnerState(busy = true, sourceFile = first))
        val released = mutableListOf<List<File>>()
        var cleared = 0
        val lifecycle = newLifecycle(owner) {
            cleared++
            // clearPlanetary clears the source asynchronously after its cancellation work.
        }
        try {
            lifecycle.setAuthorized(true)
            lifecycle.retainGroup(group) { files ->
                released += files
                files.forEach { it.delete() }
            }
            lifecycle.releaseUnused(owner.value)
            assertTrue(first.isFile && second.isFile)
            assertTrue(released.isEmpty())

            lifecycle.dispose()
            runCurrent()
            assertTrue("busy task must finish before release", released.isEmpty())
            assertEquals(0, cleared)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = first)
            runCurrent()
            assertEquals(1, cleared)
            assertTrue("cache must survive until clearPlanetary drops its source", released.isEmpty())
            assertTrue(first.exists() && second.exists())

            owner.value = StackCacheOwnerState(busy = false, sourceFile = null)
            runCurrent()
            assertEquals(listOf(group), released)
            assertFalse(first.exists())
            assertFalse(second.exists())

            lifecycle.dispose()
            runCurrent()
            assertEquals(1, released.size)
            assertEquals(1, cleared)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyGroupReleasesOnRevocationAndNewGrantCanRetainAgain() = runTest {
        val root = tempDir("stack-cache-legacy-revoke")
        val first = tempFile(root, "first.ser")
        val second = tempFile(root, "second.ser")
        val owner = MutableStateFlow(StackCacheOwnerState())
        val released = mutableListOf<List<File>>()
        var cleared = 0
        val lifecycle = newLifecycle(owner) { cleared++ }
        try {
            lifecycle.setAuthorized(true)
            lifecycle.retainGroup(listOf(first)) { files ->
                released += files
                files.forEach { it.delete() }
            }
            assertTrue(first.isFile)
            assertTrue(released.isEmpty())

            lifecycle.setAuthorized(false)
            runCurrent()
            assertEquals(listOf(listOf(first)), released)
            assertFalse(first.exists())
            assertEquals("unreferenced copy needs no source reset", 0, cleared)

            lifecycle.setAuthorized(true)
            lifecycle.retainGroup(listOf(second)) { files ->
                released += files
                files.forEach { it.delete() }
            }
            assertTrue(second.isFile)
            lifecycle.setAuthorized(false)
            runCurrent()
            assertEquals(listOf(listOf(first), listOf(second)), released)
            assertFalse(second.exists())

            lifecycle.setAuthorized(false)
            lifecycle.dispose()
            runCurrent()
            assertEquals(2, released.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyGroupReleasesOnRevocationAfterActiveTaskDetachesSource() = runTest {
        val root = tempDir("stack-cache-legacy-revoke-busy")
        val cached = tempFile(root, "active.ser")
        val owner = MutableStateFlow(StackCacheOwnerState(busy = true, sourceFile = cached))
        val released = mutableListOf<List<File>>()
        var cleared = 0
        val lifecycle = newLifecycle(owner) { cleared++ }
        try {
            lifecycle.setAuthorized(true)
            lifecycle.retainGroup(listOf(cached)) { files ->
                released += files
                files.forEach { it.delete() }
            }

            lifecycle.setAuthorized(false)
            runCurrent()
            assertTrue(cached.isFile)
            assertEquals(0, cleared)
            assertTrue(released.isEmpty())

            owner.value = StackCacheOwnerState(busy = false, sourceFile = cached)
            runCurrent()
            assertEquals(1, cleared)
            assertTrue(cached.isFile)
            assertTrue(released.isEmpty())

            owner.value = StackCacheOwnerState(busy = false, sourceFile = null)
            runCurrent()
            assertEquals(listOf(listOf(cached)), released)
            assertFalse(cached.exists())

            lifecycle.dispose()
            runCurrent()
            assertEquals(1, released.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun releaseUnusedKeepsSelectedGroupAndReleasesOnlyUnusedGroups() = runTest {
        val root = tempDir("stack-cache-legacy-unused")
        val selected = tempFile(root, "selected.ser")
        val unused = tempFile(root, "unused.ser")
        val owner = MutableStateFlow(StackCacheOwnerState())
        val released = mutableListOf<List<File>>()
        var cleared = 0
        val lifecycle = newLifecycle(owner) { cleared++ }
        try {
            lifecycle.setAuthorized(true)
            lifecycle.retainGroup(listOf(selected)) { files ->
                released += files
                files.forEach { it.delete() }
            }
            lifecycle.retainGroup(listOf(unused)) { files ->
                released += files
                files.forEach { it.delete() }
            }

            lifecycle.releaseUnused(StackCacheOwnerState(busy = true, sourceFile = selected))
            assertTrue(released.isEmpty())
            assertTrue(unused.isFile)

            lifecycle.releaseUnused(StackCacheOwnerState(busy = false, sourceFile = selected))
            assertEquals(listOf(listOf(unused)), released)
            assertFalse(unused.exists())
            assertTrue(selected.isFile)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = selected)
            lifecycle.dispose()
            runCurrent()
            assertEquals(1, cleared)
            assertTrue("selected source must detach before leaving releases it", selected.isFile)
            assertEquals(1, released.size)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = null)
            runCurrent()
            assertEquals(listOf(listOf(unused), listOf(selected)), released)
            assertFalse(selected.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun newDirectoryCacheSurvivesActiveTaskAndDeletesAfterLeaveDetachesSource() = runTest {
        val root = tempDir("stack-cache-directory-leave")
        val directory = File(root, "post-stack-task").apply { mkdirs() }
        val cached = tempFile(directory, "copy.ser", "frames")
        val otherSource = tempFile(root, "local.ser")
        val owner = MutableStateFlow(StackCacheOwnerState(busy = true, sourceFile = cached))
        var cleared = 0
        val lifecycle = newLifecycle(owner) { cleared++ }
        try {
            lifecycle.setAuthorized(true)
            lifecycle.retainDirectory(directory)
            assertTrue(cached.isFile)

            lifecycle.dispose()
            runCurrent()
            assertTrue("active task must keep its source copy", cached.isFile)
            assertEquals(0, cleared)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = cached)
            runCurrent()
            assertEquals(1, cleared)
            assertTrue("directory must wait until the coordinator drops its source", cached.isFile)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = otherSource)
            runCurrent()
            assertFalse(directory.exists())

            lifecycle.dispose()
            runCurrent()
            assertFalse(directory.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun newDirectoryCacheDeletesOnRevocationAfterTaskCompletion() = runTest {
        val root = tempDir("stack-cache-directory-revoke")
        val directory = File(root, "post-stack-task").apply { mkdirs() }
        val cached = tempFile(directory, "copy.ser", "frames")
        val owner = MutableStateFlow(StackCacheOwnerState(busy = true, sourceFile = cached))
        var cleared = 0
        var deleted = 0
        val lifecycle = newLifecycle(owner) { cleared++ }
        try {
            lifecycle.setAuthorized(true)
            lifecycle.retainDirectory(directory) {
                deleted++
                directory.deleteRecursively()
            }

            lifecycle.setAuthorized(false)
            runCurrent()
            assertTrue(cached.isFile)
            assertEquals(0, cleared)
            assertEquals(0, deleted)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = cached)
            runCurrent()
            assertEquals(1, cleared)
            assertTrue(directory.exists())
            assertEquals(0, deleted)

            owner.value = StackCacheOwnerState(busy = false, sourceFile = null)
            runCurrent()
            assertFalse(directory.exists())
            assertEquals(1, deleted)

            lifecycle.setAuthorized(false)
            runCurrent()
            assertEquals(1, deleted)
        } finally {
            root.deleteRecursively()
        }
    }
}
