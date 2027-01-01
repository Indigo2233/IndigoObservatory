package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.screens.MEDIA_FITS_SEQUENCE_SCOPE
import com.indigo.mobileobservatory.ui.screens.mediaBatchCandidates
import com.indigo.mobileobservatory.ui.screens.mediaItemIsDirectory
import com.indigo.mobileobservatory.ui.screens.mediaItemIsFile
import com.indigo.mobileobservatory.ui.screens.mediaItemIsSequenceGroup
import com.indigo.mobileobservatory.ui.screens.mediaItemSupportsPlateSolve
import com.indigo.mobileobservatory.ui.screens.mediaThumbnailCacheKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RemoteCompletedSequenceTest {
    private val id = "sg-" + "a".repeat(32)
    private val entry = parseFilePage("""
        {"ok":true,"files":[{"id":"$id","name":"M31","scope":"sequence-group","kind":"SEQUENCE",
           "archive":{"run":"$id","count":60,"revision":42133750000001}}]}
    """.trimIndent()).files.single()
    private val snapshot = RemoteSnapshot(
        role = RemoteWorkspaceRole.CONTROL,
        capabilities = setOf("files.browse", "sequence.history"),
        control = RemoteControlInfo(isController = true, epoch = 91)
    )
    private val client = RemoteUiState(
        phase = RemoteConnectionPhase.CONNECTED,
        connectedAtMs = 71L,
        role = RemoteWorkspaceRole.CONTROL,
        isController = true,
        snapshot = snapshot,
        files = RemoteFilesState(loaded = true, files = listOf(entry))
    )

    @Test
    fun onlyAuthorizedSupportedControllersSeeThePrivateGroup() {
        val media = client.toObservatorySessionUi().media
        val group = media.items.single()
        assertTrue(mediaItemIsSequenceGroup(group))
        assertEquals(60, group.sequenceCount)
        assertEquals(42133750000001L, group.sequenceRevision)
        assertEquals(71L, media.connectionId)
        assertEquals(91L, media.controlEpoch)
        assertFalse(mediaItemIsDirectory(group))
        assertFalse(mediaItemIsFile(group))
        assertFalse(mediaItemSupportsPlateSolve(group))
        val recording = ObservatoryMediaItem("recording", "FITS", "FITS", scope = MEDIA_FITS_SEQUENCE_SCOPE)
        val still = ObservatoryMediaItem("still", "still.fits", "FITS")
        assertEquals(listOf(recording, still), mediaBatchCandidates(listOf(group, recording, still)))
        assertNotEquals(mediaThumbnailCacheKey(group), mediaThumbnailCacheKey(group.copy(sequenceRevision = 2)))
        listOf(
            client.copy(role = RemoteWorkspaceRole.VIEW),
            client.copy(isController = false),
            client.copy(phase = RemoteConnectionPhase.RECONNECTING),
            client.copy(snapshot = snapshot.copy(capabilities = setOf("files.browse"))),
            client.copy(snapshot = snapshot.copy(capabilities = setOf("sequence.history"))),
            client.copy(snapshot = snapshot.copy(control = RemoteControlInfo(isController = false)))
        ).forEach { assertTrue(it.toObservatorySessionUi().media.items.isEmpty()) }
    }

    @Test
    fun detachedHistoryIsVisibleOnlyAsAVirtualGroup() {
        val historyId = "sg-h-" + "1".repeat(32)
        val history = parseFilePage("""
            {"files":[{"id":"$historyId","name":"M42","scope":"sequence-group","kind":"SEQUENCE",
               "archive":{"run":"$historyId","count":1,"revision":331}}]}
        """.trimIndent()).files.single()
        val malformedId = historyId.dropLast(1)
        val malformed = history.copy(id = malformedId, archive = SequenceArchiveInfo(malformedId, 1, 331))
        val state = client.copy(files = client.files.copy(files = listOf(history, malformed)))
        val item = state.toObservatorySessionUi().media.items.single()
        assertEquals(historyId, item.id)
        assertTrue(mediaItemIsSequenceGroup(item))
        assertFalse(mediaItemIsDirectory(item))
        assertFalse(mediaItemIsFile(item))
        assertTrue(mediaBatchCandidates(listOf(item)).isEmpty())
        assertTrue(state.copy(role = RemoteWorkspaceRole.VIEW).toObservatorySessionUi().media.items.isEmpty())
    }

    @Test
    fun incompleteOrMismatchedGroupsDoNotFallThroughToGenericFileActions() {
        val ordinary = RemoteFileEntry("f-1", "image.fit", "image.fit", "captures", "FIT", 2048L, 5L)
        val rows = listOf(
            ordinary, entry.copy(archive = null),
            entry.copy(kind = "FITS"),
            entry.copy(scope = "captures"),
            entry.copy(archive = SequenceArchiveInfo("different", 60, 1)),
            entry.copy(archive = SequenceArchiveInfo(id, 0, 1)),
            entry.copy(archive = SequenceArchiveInfo(id, 60, -1)),
            entry.copy(id = "sg-../../", archive = SequenceArchiveInfo("sg-../../", 60, 1))
        )
        val state = client.copy(files = client.files.copy(files = rows))
        assertEquals(listOf("f-1"), state.toObservatorySessionUi().media.items.map { it.id })
    }
}
