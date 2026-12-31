package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.media.MediaUsageRegistry
import com.indigo.mobileobservatory.quality.InspectionFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InspectionVisibilityTest {
    @get:Rule val sandbox = TemporaryFolder()

    @Test fun backgroundStopsOnlyVisibleReadsAndNeverReplaysAnOldRequest() = runBlocking {
        val reads = VisibleInspectionReads()
        val hardware = launch { awaitCancellation() }
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        reads.setVisible(true)
        val viewer = launch {
            reads.run {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
        }
        withTimeout(5000) { started.await() }
        reads.setVisible(false)
        withTimeout(5000) { stopped.await(); viewer.join() }
        assertTrue(viewer.isCancelled)
        assertTrue(hardware.isActive)
        assertTrue(runCatching { reads.run { error("Hidden reads cannot begin") } }.exceptionOrNull() is CancellationException)
        reads.setVisible(true)
        assertEquals("fresh", reads.run { "fresh" })
        hardware.cancel()
    }

    @Test fun aPausedViewDropsBothLeasesAndWillNotReadAReplacement() {
        val photo = sandbox.newFile("light.fits").apply { writeText("original") }
        val folder = photo.parentFile!!
        val pinned = InspectionFile(photo, sourceCurrent = { true })
        pinned.use {
            assertTrue(MediaUsageRegistry.isInUse(photo))
            assertTrue(MediaUsageRegistry.isInUse(folder))
            pinned.pause()
            assertFalse(MediaUsageRegistry.isInUse(photo))
            assertFalse(MediaUsageRegistry.isInUse(folder))
            pinned.reacquire()
            assertTrue(MediaUsageRegistry.isInUse(photo))
            pinned.pause()
            photo.writeText("replacement")
            assertThrows(IllegalStateException::class.java) { pinned.reacquire() }
            assertFalse(MediaUsageRegistry.isInUse(photo))
            assertFalse(MediaUsageRegistry.isInUse(folder))
        }
    }
}
