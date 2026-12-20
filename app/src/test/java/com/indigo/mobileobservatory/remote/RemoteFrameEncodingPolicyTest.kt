package com.indigo.mobileobservatory.remote

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFrameEncodingPolicyTest {
    @Test
    fun statusPollingNeedsNoDemandAndExpiredDemandStopsUntilARealFrameRequest() {
        var now = 1_000L
        val demand = RemoteFrameDemandTracker(clock = { now })
        val gate = RemoteFrameEncodeGate(clock = { now })
        val slot = AtomicReference<EncodedRemoteFrame?>(null)

        fun planFor(liveDemand: Boolean = false) = RemoteFrameEncodingPolicy.plan(
            thermalStatus = 0,
            previewDemand = demand.isActive("main"),
            liveDemand = liveDemand
        )

        fun tryEncode(sequence: Long, byte: Byte): Boolean {
            if (!gate.tryStart("main", planFor())) return false
            return try {
                publishRemoteFrameIfNewer(slot, sequence, now, byteArrayOf(byte))
            } finally {
                gate.finish("main")
            }
        }

        // Polling state opens a session but records no image demand.
        assertFalse(demand.hasAnyActive())
        assertFalse(planFor().shouldEncode)
        assertFalse(tryEncode(1L, 1))
        assertNull(slot.get())
        assertFalse(demand.record("invalid"))

        assertTrue(demand.record("main"))
        assertTrue(tryEncode(1L, 1))
        assertEquals(1L, slot.get()?.sequence)
        // Another client in the same cadence window shares the cached bytes.
        assertFalse(tryEncode(2L, 2))
        assertEquals(1L, slot.get()?.sequence)

        now += 500L
        assertFalse(demand.record("main"))
        assertTrue(tryEncode(2L, 2))
        assertEquals(2L, slot.get()?.sequence)

        // After the demand TTL expires, frames remain cached but encoding stops.
        now += REMOTE_FRAME_DEMAND_TTL_MS + 1L
        assertFalse(demand.isActive("main"))
        assertFalse(demand.hasAnyActive())
        assertFalse(planFor().shouldEncode)
        assertFalse(tryEncode(3L, 3))
        assertEquals(2L, slot.get()?.sequence)

        // A fresh real request restarts demand and permits another encode.
        assertTrue(demand.record("main"))
        assertTrue(planFor().shouldEncode)
        assertTrue(tryEncode(3L, 3))
        assertEquals(3L, slot.get()?.sequence)

        now += REMOTE_FRAME_DEMAND_TTL_MS + 1L
        demand.pruneExpired()
        assertFalse(demand.hasAnyActive())
    }

    @Test
    fun concurrentClientsShareOneEncodedFrameAndOneCadenceSlot() {
        val now = 10_000L
        val demand = RemoteFrameDemandTracker(clock = { now })
        val gate = RemoteFrameEncodeGate(clock = { now })
        assertTrue(demand.record("main"))
        val plan = RemoteFrameEncodingPolicy.plan(
            thermalStatus = 0,
            previewDemand = demand.isActive("main"),
            liveDemand = true
        )
        assertEquals(1_000L, plan.intervalMs)

        val bytes = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x7f, 0xd9.toByte())
        val slot = AtomicReference<EncodedRemoteFrame?>(null)
        val workers = 12
        val ready = CountDownLatch(workers)
        val go = CountDownLatch(1)
        val done = CountDownLatch(workers)
        val started = AtomicInteger()
        repeat(workers) {
            Thread {
                try {
                    ready.countDown()
                    go.await(5, TimeUnit.SECONDS)
                    if (gate.tryStart("main", plan, now)) {
                        started.incrementAndGet()
                        try {
                            publishRemoteFrameIfNewer(slot, 7L, now, bytes)
                        } finally {
                            gate.finish("main")
                        }
                    }
                } finally {
                    done.countDown()
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        go.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))

        assertEquals(1, started.get())
        val shared = checkNotNull(slot.get())
        assertSame(bytes, shared.jpeg)
        repeat(10) {
            val reader = checkNotNull(slot.get())
            assertSame(shared, reader)
            assertSame(bytes, reader.jpeg)
        }
        assertFalse(gate.tryStart("main", plan, now + 999L))
        assertTrue(gate.tryStart("main", plan, now + 1_000L))
        gate.finish("main")
    }

    @Test
    fun thermalPolicyLowersThenPausesLiveBeforeConstrainingPreview() {
        val normalLive = RemoteFrameEncodingPolicy.plan(0, previewDemand = false, liveDemand = true)
        assertTrue(normalLive.shouldEncode)
        assertEquals(1_000L, normalLive.intervalMs)

        val severeLive = RemoteFrameEncodingPolicy.plan(3, previewDemand = false, liveDemand = true)
        assertTrue(severeLive.shouldEncode)
        assertEquals(2_000L, severeLive.intervalMs)
        val severePreview = RemoteFrameEncodingPolicy.plan(3, previewDemand = true, liveDemand = false)
        assertTrue(severePreview.shouldEncode)
        assertEquals(1_000L, severePreview.intervalMs)
        val severeBoth = RemoteFrameEncodingPolicy.plan(3, previewDemand = true, liveDemand = true)
        assertEquals(2_000L, severeBoth.intervalMs)

        val criticalLive = RemoteFrameEncodingPolicy.plan(4, previewDemand = false, liveDemand = true)
        assertFalse(criticalLive.shouldEncode)
        assertTrue(criticalLive.livePausedForThermal)
        val criticalPreview = RemoteFrameEncodingPolicy.plan(4, previewDemand = true, liveDemand = false)
        assertTrue(criticalPreview.shouldEncode)
        assertEquals(2_500L, criticalPreview.intervalMs)
        val criticalBoth = RemoteFrameEncodingPolicy.plan(4, previewDemand = true, liveDemand = true)
        assertTrue(criticalBoth.shouldEncode)
        assertTrue(criticalBoth.livePausedForThermal)
        assertEquals(2_500L, criticalBoth.intervalMs)

        val emergencyPreview = RemoteFrameEncodingPolicy.plan(5, previewDemand = true, liveDemand = false)
        assertTrue(emergencyPreview.shouldEncode)
        assertEquals(5_000L, emergencyPreview.intervalMs)
        val idle = RemoteFrameEncodingPolicy.plan(0, previewDemand = false, liveDemand = false)
        assertFalse(idle.shouldEncode)

        assertEquals(2.0, RemoteFrameEncodingPolicy.previewFps(0), 1e-9)
        assertEquals(1.0, RemoteFrameEncodingPolicy.previewFps(3), 1e-9)
        assertEquals(0.4, RemoteFrameEncodingPolicy.previewFps(4), 1e-9)
        assertEquals(0.2, RemoteFrameEncodingPolicy.previewFps(5), 1e-9)

        assertEquals(
            30,
            RemoteFrameEncodingPolicy.previewRenderFps(true, previewDemand = false, thermalStatus = 5)
        )
        assertEquals(
            3,
            RemoteFrameEncodingPolicy.previewRenderFps(false, previewDemand = true, thermalStatus = 0)
        )
        assertEquals(
            2,
            RemoteFrameEncodingPolicy.previewRenderFps(false, previewDemand = true, thermalStatus = 3)
        )
        assertEquals(
            1,
            RemoteFrameEncodingPolicy.previewRenderFps(false, previewDemand = false, thermalStatus = 0)
        )
    }

    @Test
    fun liveCadenceGateCapsOneFpsAndRejectsThermallyPausedLiveOnly() {
        var now = 20_000L
        val gate = RemoteFrameEncodeGate(clock = { now })
        val livePlan = RemoteFrameEncodingPolicy.plan(0, previewDemand = false, liveDemand = true)
        assertTrue(gate.tryStart("main", livePlan))
        gate.finish("main")
        assertFalse(gate.tryStart("main", livePlan))
        now += 999L
        assertFalse(gate.tryStart("main", livePlan))
        now += 1L
        assertTrue(gate.tryStart("main", livePlan))
        gate.finish("main")

        val pausedPlan = RemoteFrameEncodingPolicy.plan(4, previewDemand = false, liveDemand = true)
        now += 10_000L
        assertFalse(gate.tryStart("main", pausedPlan))
    }
}
