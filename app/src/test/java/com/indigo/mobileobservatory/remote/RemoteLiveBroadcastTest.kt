package com.indigo.mobileobservatory.remote

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLiveBroadcastTest {
    @Test
    fun configSanitizationCapsPlainTextLimits() {
        val live = RemoteLiveBroadcast(
            clock = { 1_000L },
            watchCodeFactory = { "watch-code" },
            sessionIdFactory = { "live-session" }
        )
        live.updateConfig(RemoteLiveBroadcastConfig(
            sourceMode = RemoteLiveSourceMode.COMPARE,
            title = "  ${"题".repeat(130)}\u0000\r\n",
            objectType = "\t${"类".repeat(70)}",
            distance = "距".repeat(70),
            description = "\u0001${"述".repeat(2_100)}",
            showViewerCount = true,
            showStackStats = true,
            allowSavePreview = true
        ))
        val config = live.state.value.config
        assertEquals(RemoteLiveSourceMode.COMPARE, config.sourceMode)
        assertEquals("题".repeat(120), config.title)
        assertEquals("类".repeat(60), config.objectType)
        assertEquals("距".repeat(60), config.distance)
        assertEquals("述".repeat(2_000), config.description)
        assertEquals(120, config.title.length)
        assertEquals(60, config.objectType.length)
        assertEquals(60, config.distance.length)
        assertEquals(2_000, config.description.length)
        assertTrue(config.showViewerCount)
        assertTrue(config.showStackStats)
        assertTrue(config.allowSavePreview)

        live.updateConfig(title = "  M42  ", showStackStats = false)
        val updated = live.state.value.config
        assertEquals("M42", updated.title)
        assertEquals(RemoteLiveSourceMode.COMPARE, updated.sourceMode)
        assertEquals("类".repeat(60), updated.objectType)
        assertEquals("距".repeat(60), updated.distance)
        assertEquals("述".repeat(2_000), updated.description)
        assertTrue(updated.showViewerCount)
        assertFalse(updated.showStackStats)
        assertTrue(updated.allowSavePreview)
    }

    @Test
    fun sessionCapIsEnforcedConcurrentlyAndExpiredSessionsRelease() {
        var now = 1_000L
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        assertTrue(live.start())

        val gate = CountDownLatch(1)
        val done = CountDownLatch(40)
        val results = Collections.synchronizedList(mutableListOf<RemoteLiveOpenResult>())
        repeat(40) {
            Thread {
                try {
                    gate.await(5, TimeUnit.SECONDS)
                    results += live.openLiveSession("watch-code", null)
                } finally {
                    done.countDown()
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
        gate.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))

        val opened = results.filterIsInstance<RemoteLiveOpenResult.Opened>()
        assertEquals(20, opened.size)
        assertEquals(20, results.count { it === RemoteLiveOpenResult.AtCapacity })
        assertEquals(20, opened.map { it.sessionId }.toSet().size)
        assertEquals(20, live.state.value.viewerCount)

        val firstSession = opened.first().sessionId
        val reused = live.openLiveSession("watch-code", firstSession)
        assertTrue(reused is RemoteLiveOpenResult.Opened)
        assertEquals(firstSession, (reused as RemoteLiveOpenResult.Opened).sessionId)
        assertEquals(20, live.state.value.viewerCount)
        assertEquals(
            RemoteLiveOpenResult.AtCapacity,
            live.openLiveSession("watch-code", null)
        )

        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS - 1L
        live.pruneExpiredSessions()
        assertEquals(20, live.state.value.viewerCount)
        now += 1L
        live.pruneExpiredSessions()
        assertEquals(0, live.state.value.viewerCount)

        val afterExpiry = live.openLiveSession("watch-code", null)
        assertTrue(afterExpiry is RemoteLiveOpenResult.Opened)
        assertEquals(1, live.state.value.viewerCount)
        val resumed = live.touchLiveSession(firstSession)
        assertNotNull(resumed)
        assertEquals(2, live.state.value.viewerCount)
    }

    @Test
    fun dormantSessionResumesWithinRetentionWithoutCountingAsActive() {
        var now = 1_000L
        var sessionCounter = 0
        val demandEvents = mutableListOf<Boolean>()
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        live.setOnDemandChanged { demandEvents += it }
        assertTrue(live.start(RemoteLiveBroadcastConfig(sourceMode = RemoteLiveSourceMode.COMPARE)))
        val opened = live.openLiveSession("watch-code", null) as RemoteLiveOpenResult.Opened
        assertEquals(1, live.state.value.viewerCount)
        assertTrue(live.needsFrameEncoding("main"))
        assertEquals(listOf(true), demandEvents)

        // 16 seconds hidden: inactive for viewer count/demand, still retained for the same generation.
        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        live.pruneExpiredSessions()
        assertEquals(0, live.state.value.viewerCount)
        assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)
        assertEquals(1L, live.state.value.generation)
        assertFalse(live.needsFrameEncoding("main"))
        assertEquals(listOf(true, false), demandEvents)

        val resumed = live.touchLiveSession(opened.sessionId)
        assertNotNull(resumed)
        assertEquals(RemoteLiveBroadcastStatus.LIVE, resumed?.status)
        assertEquals(1L, resumed?.generation)
        assertEquals(1, resumed?.viewerCount)
        assertEquals(1, live.state.value.viewerCount)
        assertTrue(live.needsFrameEncoding("main"))
        assertEquals(listOf(true, false, true), demandEvents)
        assertNotNull(live.confirmLiveSession(opened.sessionId, 1L))
    }

    @Test
    fun dormantSessionCapacityIsReleasedAndRegistryEvictsOldestBeyondBound() {
        var now = 1_000L
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code" },
            sessionIdFactory = { "live-session-${++sessionCounter}" },
            maxActiveViewers = 2,
            sessionRetentionMs = 60_000L,
            maxRetainedSessions = 3
        )
        assertTrue(live.start())
        val first = live.openLiveSession("watch-code", null) as RemoteLiveOpenResult.Opened
        val second = live.openLiveSession("watch-code", null) as RemoteLiveOpenResult.Opened
        assertEquals(
            RemoteLiveOpenResult.AtCapacity,
            live.openLiveSession("watch-code", null)
        )

        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        live.pruneExpiredSessions()
        assertEquals(0, live.state.value.viewerCount)
        val third = live.openLiveSession("watch-code", null) as RemoteLiveOpenResult.Opened
        val fourth = live.openLiveSession("watch-code", null) as RemoteLiveOpenResult.Opened
        assertEquals(2, live.state.value.viewerCount)
        assertEquals(
            RemoteLiveOpenResult.AtCapacity,
            live.openLiveSession("watch-code", null)
        )

        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        live.pruneExpiredSessions()
        assertEquals(0, live.state.value.viewerCount)
        assertNull(live.touchLiveSession(first.sessionId))
        assertNotNull(live.touchLiveSession(second.sessionId))
        assertNull(
            "oldest dormant session was evicted when the retained bound was exceeded",
            live.touchLiveSession(first.sessionId)
        )
        val thirdResumed = live.touchLiveSession(third.sessionId)
        assertNotNull(thirdResumed)
        assertEquals(2, live.state.value.viewerCount)
        assertNull(live.touchLiveSession(fourth.sessionId))
        assertEquals(2, live.state.value.viewerCount)

        now += 60_001L
        live.pruneExpiredSessions()
        assertNull(live.touchLiveSession(second.sessionId))
        assertNull(live.touchLiveSession(third.sessionId))
    }

    @Test
    fun dormantSessionsAreStillClearedByRotateAndStop() {
        var now = 1_000L
        var codeCounter = 0
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code-${++codeCounter}" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        assertTrue(live.start())
        val first = live.openLiveSession("watch-code-1", null) as RemoteLiveOpenResult.Opened
        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        live.pruneExpiredSessions()
        assertEquals(0, live.state.value.viewerCount)
        assertEquals("watch-code-2", live.rotateWatchCode())
        assertNull(live.touchLiveSession(first.sessionId))

        val second = live.openLiveSession("watch-code-2", null) as RemoteLiveOpenResult.Opened
        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        live.pruneExpiredSessions()
        assertEquals(0, live.state.value.viewerCount)
        assertTrue(live.stop())
        assertNull(live.touchLiveSession(second.sessionId))
    }

    @Test
    fun sessionRegistryBoundsDormantRecordsAndRecoversWithinRetention() {
        var now = 1_000L
        var counter = 0
        val registry = RemoteLiveSessionRegistry(
            maxActive = 2,
            activeTimeoutMs = REMOTE_LIVE_VIEWER_TIMEOUT_MS,
            sessionRetentionMs = 60_000L,
            maxRetainedSessions = 3,
            idFactory = { "s-${++counter}" }
        )
        val first = registry.open(1L, now)!!
        val second = registry.open(1L, now)!!
        assertEquals(2, registry.activeCount(now))
        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        assertEquals(0, registry.activeCount(now))
        val third = registry.open(1L, now)!!
        val fourth = registry.open(1L, now)!!
        assertEquals(3, registry.retainedCount())
        assertEquals(2, registry.activeCount(now))
        assertFalse(registry.contains(first, 1L, now))

        now += REMOTE_LIVE_VIEWER_TIMEOUT_MS + 1_000L
        assertEquals(0, registry.activeCount(now))
        assertTrue(registry.touch(second, 1L, now))
        assertTrue(registry.touch(third, 1L, now))
        assertFalse(registry.touch(fourth, 1L, now))
        assertTrue(registry.contains(second, 1L, now))

        now += 60_001L
        assertEquals(0, registry.activeCount(now))
        assertFalse(registry.contains(second, 1L, now))
        registry.clear()
        assertEquals(0, registry.retainedCount())
    }

    @Test
    fun pauseResumeRotateStopAndDemandTransitions() {
        var now = 1_000L
        var codeCounter = 0
        var sessionCounter = 0
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code-${++codeCounter}" },
            sessionIdFactory = { "live-session-${++sessionCounter}" }
        )
        val demandEvents = mutableListOf<Boolean>()
        live.setOnDemandChanged { demandEvents += it }
        live.attachPort(37821)

        val config = RemoteLiveBroadcastConfig(
            sourceMode = RemoteLiveSourceMode.MAIN,
            title = "M42",
            showViewerCount = true,
            showStackStats = true
        )
        assertTrue(live.start(config))
        assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)
        assertEquals(1L, live.state.value.generation)
        assertEquals("watch-code-1", live.watchCode)
        assertEquals(37821, live.port)
        assertTrue(demandEvents.isEmpty())

        val opened = live.openLiveSession("watch-code-1", null) as RemoteLiveOpenResult.Opened
        assertEquals(listOf(true), demandEvents)
        assertEquals(1, live.state.value.viewerCount)
        assertTrue(live.needsFrameEncoding("main"))
        assertFalse(live.needsFrameEncoding("stack"))
        assertFalse(live.needsFrameEncoding("guide"))

        assertTrue(live.pause())
        assertEquals(RemoteLiveBroadcastStatus.PAUSED, live.state.value.status)
        assertEquals(1L, live.state.value.generation)
        assertEquals(listOf(true, false), demandEvents)
        assertFalse(live.needsFrameEncoding("main"))
        val paused = live.touchLiveSession(opened.sessionId)
        assertNotNull(paused)
        assertEquals(RemoteLiveBroadcastStatus.PAUSED, paused?.status)
        assertEquals(1, paused?.viewerCount)
        assertNull(live.confirmLiveSession("live-session-missing", 1L))
        assertNotNull(live.confirmLiveSession(opened.sessionId, 1L))

        assertTrue(live.resume())
        assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)
        assertEquals(1L, live.state.value.generation)
        assertEquals(listOf(true, false, true), demandEvents)
        assertEquals(1, live.touchLiveSession(opened.sessionId)?.viewerCount)
        assertTrue(live.needsFrameEncoding("main"))
        live.updateConfig(config.copy(sourceMode = RemoteLiveSourceMode.STACK))
        assertFalse(live.needsFrameEncoding("main"))
        assertTrue(live.needsFrameEncoding("stack"))

        val rotated = live.rotateWatchCode()
        assertEquals("watch-code-2", rotated)
        assertEquals(2L, live.state.value.generation)
        assertEquals(listOf(true, false, true, false), demandEvents)
        assertNull(live.touchLiveSession(opened.sessionId))
        assertEquals(
            RemoteLiveOpenResult.InvalidOrRevoked,
            live.openLiveSession("watch-code-1", null)
        )
        assertNull(live.openLiveSession(null, null) as? RemoteLiveOpenResult.Opened)

        val next = live.openLiveSession("watch-code-2", null) as RemoteLiveOpenResult.Opened
        assertEquals(2L, next.generation)
        assertEquals(1, live.state.value.viewerCount)
        assertEquals(listOf(true, false, true, false, true), demandEvents)
        assertTrue(live.needsFrameEncoding("stack"))
        assertFalse(live.needsFrameEncoding("main"))

        assertTrue(live.stop())
        assertEquals(RemoteLiveBroadcastStatus.STOPPED, live.state.value.status)
        assertEquals(3L, live.state.value.generation)
        assertNull(live.watchCode)
        assertEquals(0, live.state.value.viewerCount)
        assertEquals(listOf(true, false, true, false, true, false), demandEvents)
        assertNull(live.touchLiveSession(next.sessionId))
        assertEquals(
            RemoteLiveOpenResult.InvalidOrRevoked,
            live.openLiveSession("watch-code-2", null)
        )
        assertFalse(live.stop())
        assertEquals(3L, live.state.value.generation)

        assertTrue(live.start(config))
        assertEquals(4L, live.state.value.generation)
        assertEquals("watch-code-3", live.watchCode)
        assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)
        assertFalse(live.start(config))
        assertEquals(4L, live.state.value.generation)
        assertTrue(live.pause())
        assertTrue(live.start())
        assertEquals(RemoteLiveBroadcastStatus.LIVE, live.state.value.status)
        assertEquals(4L, live.state.value.generation)

        live.attachPort(null)
        assertNull(live.port)
        assertEquals(now, live.nowMs())
    }

    @Test
    fun sourceModeMapsToContractPublicSourcesAndDefaultSource() {
        assertEquals(listOf("main"), RemoteLiveSourceMode.MAIN.publicSources)
        assertEquals("main", RemoteLiveSourceMode.MAIN.defaultSource)
        assertEquals(listOf("stack"), RemoteLiveSourceMode.STACK.publicSources)
        assertEquals("stack", RemoteLiveSourceMode.STACK.defaultSource)
        assertEquals(listOf("main", "stack"), RemoteLiveSourceMode.COMPARE.publicSources)
        assertEquals("main", RemoteLiveSourceMode.COMPARE.defaultSource)
        assertNull(RemoteLiveSourceMode.fromWire("video"))
        assertEquals(RemoteLiveSourceMode.COMPARE, RemoteLiveSourceMode.fromWire(" compare "))
    }

    @Test
    fun frameCachePublicationRejectsLateOlderSequence() {
        val slot = AtomicReference<EncodedRemoteFrame?>(null)
        val newest = byteArrayOf(1, 2, 3)
        assertTrue(publishRemoteFrameIfNewer(slot, 12L, 1_000L, newest))
        assertEquals(12L, slot.get()?.sequence)
        assertEquals(1_000L, slot.get()?.capturedAtMs)
        assertTrue(slot.get()!!.jpeg.contentEquals(newest))

        // A late encodeLatest result from an older preview sequence must not
        // overwrite the newer frame or move its ETag sequence backwards.
        assertFalse(publishRemoteFrameIfNewer(slot, 7L, 1_100L, byteArrayOf(9)))
        assertEquals(12L, slot.get()?.sequence)
        assertEquals(1_000L, slot.get()?.capturedAtMs)
        assertFalse(publishRemoteFrameIfNewer(slot, 12L, 1_200L, byteArrayOf(8)))
        assertEquals(1_000L, slot.get()?.capturedAtMs)
        assertFalse(publishRemoteFrameIfNewer(slot, 13L, 1_300L, byteArrayOf()))
        assertEquals(12L, slot.get()?.sequence)

        assertTrue(publishRemoteFrameIfNewer(slot, 13L, 1_300L, byteArrayOf(4)))
        assertEquals(13L, slot.get()?.sequence)
        assertEquals(1_300L, slot.get()?.capturedAtMs)
    }

    @Test
    fun publicStateJsonOnlyIncludesPublicFrameSources() {
        fun framesFor(mode: RemoteLiveSourceMode): JSONObject {
            val snapshot = RemoteLiveSessionSnapshot(
                generation = 1L,
                status = RemoteLiveBroadcastStatus.LIVE,
                config = RemoteLiveBroadcastConfig(sourceMode = mode),
                viewerCount = 1
            )
            val json = JSONObject(buildRemoteLiveStateJson(
                snapshot = snapshot,
                nowMs = 500L,
                mainFrame = RemoteLiveFrameInfo(frameSeq = 12L, capturedAtMs = 1_000L),
                stackFrame = RemoteLiveFrameInfo(frameSeq = 4L, capturedAtMs = 2_000L),
                stackStats = RemoteLiveStackStats()
            ))
            return json.getJSONObject("broadcast").getJSONObject("frames")
        }

        val main = framesFor(RemoteLiveSourceMode.MAIN)
        assertEquals(setOf("main"), main.keys().asSequence().toSet())
        assertEquals(12L, main.getJSONObject("main").getLong("frameSeq"))
        assertFalse(main.has("stack"))

        val stack = framesFor(RemoteLiveSourceMode.STACK)
        assertEquals(setOf("stack"), stack.keys().asSequence().toSet())
        assertEquals(4L, stack.getJSONObject("stack").getLong("frameSeq"))
        assertFalse(stack.has("main"))

        val compare = framesFor(RemoteLiveSourceMode.COMPARE)
        assertEquals(setOf("main", "stack"), compare.keys().asSequence().toSet())
        assertEquals(2_000L, compare.getJSONObject("stack").getLong("capturedAtMs"))
    }

    @Test
    fun activeLivePublicSourcesFeedTheOneFpsPolicyAndStopWhenPausedOrStopped() {
        var now = 1_000L
        val live = RemoteLiveBroadcast(
            clock = { now },
            watchCodeFactory = { "watch-code" },
            sessionIdFactory = { "live-session" }
        )
        assertTrue(live.start(RemoteLiveBroadcastConfig(sourceMode = RemoteLiveSourceMode.COMPARE)))
        val opened = live.openLiveSession("watch-code", null) as RemoteLiveOpenResult.Opened
        assertEquals(1, live.touchLiveSession(opened.sessionId)?.viewerCount)

        val mainPlan = RemoteFrameEncodingPolicy.plan(
            thermalStatus = 0,
            previewDemand = false,
            liveDemand = live.needsFrameEncoding("main")
        )
        val stackPlan = RemoteFrameEncodingPolicy.plan(
            thermalStatus = 0,
            previewDemand = false,
            liveDemand = live.needsFrameEncoding("stack")
        )
        assertTrue(mainPlan.shouldEncode)
        assertTrue(stackPlan.shouldEncode)
        assertEquals(1_000L, mainPlan.intervalMs)
        assertEquals(1_000L, stackPlan.intervalMs)

        assertTrue(live.pause())
        assertFalse(
            RemoteFrameEncodingPolicy.plan(
                thermalStatus = 0,
                previewDemand = false,
                liveDemand = live.needsFrameEncoding("main")
            ).shouldEncode
        )
        assertTrue(live.resume())
        assertTrue(live.needsFrameEncoding("main"))

        assertTrue(live.stop())
        assertFalse(
            RemoteFrameEncodingPolicy.plan(
                thermalStatus = 0,
                previewDemand = false,
                liveDemand = live.needsFrameEncoding("main")
            ).shouldEncode
        )
    }
}
