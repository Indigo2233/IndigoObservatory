package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteLiveContractTest {
    @Test
    fun usesOnlyThePublicLiveEndpoints() {
        assertEquals("/api/v1/live/state", REMOTE_LIVE_STATE_PATH)
        assertEquals("/api/v1/live/frame.jpg", REMOTE_LIVE_FRAME_PATH)
        assertEquals("X-Indigo-Live-Generation", REMOTE_LIVE_GENERATION_HEADER)
        assertEquals("LIVE_REVOKED", REMOTE_LIVE_REVOKED_CODE)
    }

    @Test
    fun parsesOnlyDocumentedPublicLiveFields() {
        val raw = """
            {
              "ok": true,
              "serverTimeMs": 1790000000000,
              "secretDevice": "SECRET-DEVICE",
              "controlToken": "SECRET-TOKEN",
              "broadcast": {
                "generation": 1,
                "status": "LIVE",
                "defaultSource": "main",
                "publicSources": ["stack", "main"],
                "title": "M42 猎户座大星云",
                "objectType": "发射星云",
                "distance": "约 1,350 光年",
                "description": "plain text only <b>literal</b>",
                "site": {"latitudeDeg": 31.123456},
                "html": "<script>blocked</script>",
                "frames": {
                  "main": {"frameSeq": 12, "capturedAtMs": 1790000000000},
                  "stack": {"frameSeq": 4, "capturedAtMs": 1790000000000}
                }
              },
              "showViewerCount": true,
              "showStackStats": true,
              "allowSavePreview": true,
              "viewerCount": 3,
              "stackCount": 12,
              "totalExposureSeconds": 360.0,
              "logs": "SECRET-LOG"
            }
        """.trimIndent()

        val snapshot = assertNotNull(parseRemoteLiveState(raw))
        assertEquals(1790000000000L, snapshot.serverTimeMs)
        val broadcast = snapshot.broadcast
        assertEquals(1L, broadcast.generation)
        assertEquals(RemoteLiveBroadcastStatus.LIVE, broadcast.status)
        assertEquals(RemoteLiveSource.MAIN, broadcast.defaultSource)
        assertEquals(
            listOf(RemoteLiveSource.MAIN, RemoteLiveSource.STACK),
            broadcast.publicSources,
        )
        assertEquals("M42 猎户座大星云", broadcast.title)
        assertEquals("发射星云", broadcast.objectType)
        assertEquals("约 1,350 光年", broadcast.distance)
        assertEquals("plain text only <b>literal</b>", broadcast.description)
        assertEquals(12L, broadcast.frames[RemoteLiveSource.MAIN]?.frameSeq)
        assertEquals(4L, broadcast.frames[RemoteLiveSource.STACK]?.frameSeq)
        assertTrue(snapshot.showViewerCount)
        assertTrue(snapshot.showStackStats)
        assertTrue(snapshot.allowSavePreview)
        assertEquals(3, snapshot.viewerCount)
        assertEquals(12, snapshot.stackCount)
        assertEquals(360.0, snapshot.totalExposureSeconds ?: -1.0, 1e-9)
        assertFalse(snapshot.toString().contains("SECRET"))
        assertFalse(snapshot.toString().contains("latitudeDeg"))
    }

    @Test
    fun optionalCountersAreDiscardedWhenHostDisablesThem() {
        val snapshot = assertNotNull(
            parseRemoteLiveState(
                simpleStateJson(
                    showViewerCount = false,
                    showStackStats = false,
                    extraRoot = """,
                        "viewerCount": 99,
                        "stackCount": 88,
                        "totalExposureSeconds": 77.0
                    """.trimIndent(),
                )
            )
        )
        assertFalse(snapshot.showViewerCount)
        assertFalse(snapshot.showStackStats)
        assertNull(snapshot.viewerCount)
        assertNull(snapshot.stackCount)
        assertNull(snapshot.totalExposureSeconds)
        assertFalse(snapshot.allowSavePreview)
    }

    @Test
    fun rejectsInvalidSourceModesAndMalformedFrames() {
        assertNull(parseRemoteLiveState(simpleStateJson(ok = false)))
        assertNull(parseRemoteLiveState(simpleStateJson(status = "ENDED")))
        assertNull(
            parseRemoteLiveState(
                simpleStateJson(
                    defaultSource = "stack",
                    publicSources = """["main"]""",
                )
            )
        )
        assertNull(
            parseRemoteLiveState(
                simpleStateJson(publicSources = """["main","guide"]""")
            )
        )
        assertNull(
            parseRemoteLiveState(
                simpleStateJson(
                    frames = """{"main":{"frameSeq":"12","capturedAtMs":1000}}"""
                )
            )
        )

        val mainOnly = assertNotNull(
            parseRemoteLiveState(
                simpleStateJson(
                    publicSources = """["main"]""",
                    frames = """
                        {
                          "main":{"frameSeq":12,"capturedAtMs":1000},
                          "stack":{"frameSeq":4,"capturedAtMs":1000}
                        }
                    """.trimIndent(),
                )
            )
        )
        assertEquals(12L, mainOnly.broadcast.frames[RemoteLiveSource.MAIN]?.frameSeq)
        assertNull(mainOnly.broadcast.frames[RemoteLiveSource.STACK])
    }

    @Test
    fun sourceSelectionFollowsDefaultAndCompareModes() {
        val compare = assertNotNull(
            parseRemoteLiveState(
                simpleStateJson(
                    status = "PAUSED",
                    defaultSource = "main",
                    publicSources = """["main","stack"]""",
                )
            )
        )
        val first = transitionRemoteLiveSnapshot(
            currentGeneration = null,
            previewSource = null,
            requestedSource = null,
            snapshot = compare,
        )
        assertEquals(RemoteLiveSource.MAIN, first.chosenSource)
        assertFalse(first.keepPreview)

        val paused = transitionRemoteLiveSnapshot(
            currentGeneration = compare.broadcast.generation,
            previewSource = RemoteLiveSource.MAIN,
            requestedSource = RemoteLiveSource.MAIN,
            snapshot = compare,
        )
        assertTrue(paused.keepPreview)

        val newGeneration = transitionRemoteLiveSnapshot(
            currentGeneration = compare.broadcast.generation + 1L,
            previewSource = RemoteLiveSource.MAIN,
            requestedSource = RemoteLiveSource.MAIN,
            snapshot = compare,
        )
        assertFalse(newGeneration.keepPreview)

        val switched = transitionRemoteLiveSnapshot(
            currentGeneration = compare.broadcast.generation,
            previewSource = RemoteLiveSource.MAIN,
            requestedSource = RemoteLiveSource.STACK,
            snapshot = compare,
        )
        assertEquals(RemoteLiveSource.STACK, switched.chosenSource)
        assertFalse(switched.keepPreview)

        val stackOnly = assertNotNull(
            parseRemoteLiveState(
                simpleStateJson(
                    defaultSource = "stack",
                    publicSources = """["stack"]""",
                    frames = """{"stack":{"frameSeq":4,"capturedAtMs":1000}}""",
                )
            )
        )
        val fallback = transitionRemoteLiveSnapshot(
            currentGeneration = stackOnly.broadcast.generation,
            previewSource = RemoteLiveSource.MAIN,
            requestedSource = RemoteLiveSource.MAIN,
            snapshot = stackOnly,
        )
        assertEquals(RemoteLiveSource.STACK, fallback.chosenSource)
        assertFalse(fallback.keepPreview)
    }

    @Test
    fun compareAndSaveGatesFollowPublicState() {
        val compare = assertNotNull(
            parseRemoteLiveState(
                simpleStateJson(
                    publicSources = """["main","stack"]""",
                    allowSavePreview = true,
                )
            )
        )
        val saved = RemoteLiveUiState<Any>(
            phase = RemoteLivePhase.LIVE,
            snapshot = compare,
            selectedSource = RemoteLiveSource.MAIN,
            previewBytes = validJpeg(),
            previewFrameSeq = 12L,
            previewCapturedAtMs = 1_000L,
        )
        assertTrue(saved.compareEnabled)
        assertTrue(saved.canSavePreview)
        assertTrue(saved.copy(phase = RemoteLivePhase.PAUSED).canSavePreview)
        assertFalse(saved.copy(snapshot = compare.copy(allowSavePreview = false)).canSavePreview)
        assertFalse(saved.copy(phase = RemoteLivePhase.ENDED).canSavePreview)

        val ended = endedRemoteLiveState<Any>()
        assertEquals(RemoteLivePhase.ENDED, ended.phase)
        assertNull(ended.snapshot)
        assertNull(ended.selectedSource)
        assertNull(ended.preview)
        assertNull(ended.previewBytes)
        assertFalse(ended.canSavePreview)

        val unavailable = unavailableRemoteLiveState<Any>()
        assertEquals(RemoteLivePhase.UNAVAILABLE, unavailable.phase)
        assertNull(unavailable.snapshot)
        assertNull(unavailable.previewBytes)
    }

    @Test
    fun validatesJpegBytesAndFormatsUtcFrameTime() {
        assertTrue(hasPublicJpegMarkers(validJpeg()))
        assertFalse(hasPublicJpegMarkers("<html>not-jpeg</html>".encodeToByteArray()))
        assertFalse(hasPublicJpegMarkers(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00)))
        assertFalse(
            hasPublicJpegMarkers(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x00)
            )
        )
        assertEquals("01:02:03 UTC", formatLiveFrameTimeUtc(3_723_000L))
    }

    @Test
    fun stateResponseInterpreterRevokesOldLiveAuthorization() {
        val ok = interpretRemoteLiveStateResponse(200, simpleStateJson())
        assertIs<RemoteLiveStateResult.Success>(ok)
        assertEquals(
            RemoteLiveStateResult.Revoked,
            interpretRemoteLiveStateResponse(
                200,
                """{"ok":false,"code":"LIVE_REVOKED"}""",
            ),
        )
        assertEquals(
            RemoteLiveStateResult.Revoked,
            interpretRemoteLiveStateResponse(401, """{"ok":false}"""),
        )
        assertEquals(
            RemoteLiveStateResult.Revoked,
            interpretRemoteLiveStateResponse(410, """{"ok":false}"""),
        )
        assertEquals(
            RemoteLiveStateResult.Unavailable,
            interpretRemoteLiveStateResponse(503, """{"ok":false}"""),
        )
        assertEquals(
            RemoteLiveStateResult.Unavailable,
            interpretRemoteLiveStateResponse(200, """{"ok":false,"code":"OTHER"}"""),
        )
    }

    @Test
    fun frameResponseInterpreterEnforcesGenerationAndJpeg() {
        val ready = interpretRemoteLiveFrameResponse(
            statusCode = 200,
            expectedGeneration = 2L,
            generationHeader = "2",
            etag = "\"12\"",
            bytes = validJpeg(),
        )
        val frame = assertIs<RemoteLiveFrameResult.Ready>(ready)
        assertEquals(2L, frame.generation)
        assertEquals("\"12\"", frame.etag)
        assertTrue(frame.bytes.contentEquals(validJpeg()))

        assertEquals(
            RemoteLiveFrameResult.Revoked,
            interpretRemoteLiveFrameResponse(200, 2L, "1", null, validJpeg()),
        )
        assertEquals(
            RemoteLiveFrameResult.Revoked,
            interpretRemoteLiveFrameResponse(200, 2L, null, null, validJpeg()),
        )
        assertEquals(
            RemoteLiveFrameResult.InvalidFrame,
            interpretRemoteLiveFrameResponse(
                200,
                2L,
                "2",
                null,
                "<html>".encodeToByteArray(),
            ),
        )
        assertEquals(
            RemoteLiveFrameResult.NotReady,
            interpretRemoteLiveFrameResponse(204, 2L, null, null, null),
        )
        assertEquals(
            RemoteLiveFrameResult.Paused,
            interpretRemoteLiveFrameResponse(409, 2L, null, null, null),
        )
        assertEquals(
            RemoteLiveFrameResult.Forbidden,
            interpretRemoteLiveFrameResponse(403, 2L, null, null, null),
        )
        assertEquals(
            RemoteLiveFrameResult.Revoked,
            interpretRemoteLiveFrameResponse(401, 2L, null, null, null),
        )
        assertEquals(
            RemoteLiveFrameResult.Unavailable,
            interpretRemoteLiveFrameResponse(503, 2L, null, null, null),
        )
    }

    private fun validJpeg(): ByteArray = byteArrayOf(
        0xFF.toByte(),
        0xD8.toByte(),
        0xFF.toByte(),
        0xE0.toByte(),
        0x00.toByte(),
        0xFF.toByte(),
        0xD9.toByte(),
    )

    private fun simpleStateJson(
        ok: Boolean = true,
        status: String = "LIVE",
        defaultSource: String = "main",
        publicSources: String = """["main"]""",
        frames: String = """{"main":{"frameSeq":12,"capturedAtMs":1790000000000}}""",
        showViewerCount: Boolean = false,
        showStackStats: Boolean = false,
        allowSavePreview: Boolean = false,
        extraRoot: String = "",
    ): String = """
        {
          "ok": $ok,
          "serverTimeMs": 1790000000000,
          "broadcast": {
            "generation": 1,
            "status": "$status",
            "defaultSource": "$defaultSource",
            "publicSources": $publicSources,
            "title": "M42",
            "objectType": "Nebula",
            "distance": "1,350 ly",
            "description": "Plain text.",
            "frames": $frames
          },
          "showViewerCount": $showViewerCount,
          "showStackStats": $showStackStats,
          "allowSavePreview": $allowSavePreview
          $extraRoot
        }
    """.trimIndent()
}
