package com.indigo.mobileobservatory.accessories.focuser

import com.indigo.mobileobservatory.accessories.focuser.FocuserCommandQueue.Kind
import com.indigo.mobileobservatory.accessories.oasis.OasisHidTransport
import com.indigo.mobileobservatory.camera.toupcam.EAFInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocuserCommandQueueTest {
    @Test fun stopWriterSurvivesExceptionsButDoesNotOutliveSuccessfulRetry() = runTest {
        val failures = mutableListOf<Exception>()
        val queue = FocuserCommandQueue(this, Any()) { failures += it }
        queue.connected()
        queue.submit(Kind.MOVE, allowed = RemoteFocuserGrant(4) { true }) { queue.motionSent(it) }
        testScheduler.runCurrent()
        queue.submit(Kind.Released(4)) { error("unconfirmed") }
        testScheduler.runCurrent()
        var attempts = 0
        repeat(2) {
            queue.submit(Kind.Released(4)) { attempts++ }
            testScheduler.runCurrent()
        }
        assertEquals(1, failures.size)
        assertEquals(1, attempts)
    }

    @Test fun oasisCloseAndDestroyDoNotWaitForTheUsbPollLock() {
        val transport = OasisHidTransport()
        val controller = OasisHidFocuserController(transport)
        val caller = Executors.newSingleThreadExecutor()
        try {
            synchronized(transport) {
                caller.submit {
                    controller.close()
                    controller.destroy()
                }.get(3, TimeUnit.SECONDS)
            }
        } finally {
            caller.shutdownNow()
            controller.destroy()
        }
    }

    @Test fun revokedInFlightMoveHaltsBeforeLaterMotionButNotAfterIdleOrReconnection() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val events = mutableListOf<String>()
        queue.connected()
        var valid = true
        fun release() = queue.submit(Kind.Released(1L)) { events.add("halt") }
        queue.submit(Kind.MOVE, allowed = RemoteFocuserGrant(1L) { valid }) { guard ->
            events.add("first")
            valid = false
            release() // acknowledgement arrives after the original authority was revoked
            queue.motionSent(guard)
        }
        queue.submit(Kind.MOVE, allowed = RemoteFocuserGrant(1L) { valid }) { events.add("revoked") }
        queue.submit(Kind.MOVE, allowed = RemoteFocuserGrant(2L) { true }) {
            events.add("second")
            queue.motionSent(it)
        }
        testScheduler.runCurrent()
        assertEquals(listOf("first", "halt", "second"), events)
        release()
        testScheduler.runCurrent()
        queue.observedIdle()
        queue.submit(Kind.Released(2L)) { events.add("idle") }
        testScheduler.runCurrent()
        queue.submit(Kind.MOVE, allowed = RemoteFocuserGrant(1L) { true }) { queue.motionSent(it) }
        testScheduler.runCurrent()
        queue.disconnected()
        queue.connected()
        release()
        testScheduler.runCurrent()
        assertEquals(listOf("first", "halt", "second"), events)
    }

    @Test fun serialJogUsesLatestPollAndAccumulatesPendingStepsBeforeReachingTheTarget() = runTest {
        val transport = Any()
        val queue = FocuserCommandQueue(this, transport)
        val limits = EAFInfo("serial", 0, 60_000, 60_000, 1)
        val sent = mutableListOf<Int>()
        var measured = 100
        var epoch = 1
        val moves = SerialFocuserMotion(queue, { limits }, { measured }) { target, valid, onWritten ->
            assertTrue(Thread.holdsLock(transport))
            assertTrue(valid())
            sent += target
            onWritten()
            true
        }
        queue.connected()
        moves.move(10, true) { epoch == 1 }
        moves.move(20, true) { epoch == 1 }
        measured = 500 // a status poll completes before either write runs
        testScheduler.runCurrent()
        assertEquals(listOf(510, 530), sent)
        epoch++
        moves.move(5, true) { epoch == 2 }
        moves.move(Int.MAX_VALUE, true) { true }
        moves.move(Int.MIN_VALUE, true) { true }
        moves.move(900, false) { true }
        moves.move(-1, true) { true }
        testScheduler.runCurrent()
        assertEquals(listOf(505, 60_000, 0, 900, 899), sent.drop(2))
        queue.submit(Kind.HALT) {}
        moves.move(10, true) { true }
        testScheduler.runCurrent()
        assertEquals(510, sent.last())
        synchronized(transport) { moves.reset() }
        measured = 250
        moves.move(-5, true) { true }
        testScheduler.runCurrent()
        assertEquals(245, sent.last())
    }

    @Test fun lostSerialReplyStillStopsTheWriterButNeverClaimsAnUnsentMove() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val stops = mutableListOf<Long>()
        val limits = EAFInfo("serial", 0, 60_000, 60_000, 1)
        var granted = true
        fun release(epoch: Long) = queue.submit(Kind.Released(epoch)) { stops += epoch }
        val moves = SerialFocuserMotion(queue, { limits }, { 500 }) { target, valid, onWritten ->
            when (target) {
                100 -> {
                    granted = false // revoked while the driver was writing
                    release(1)
                    onWritten()
                }
                200 -> onWritten() // malformed response, followed by a later revocation
                300 -> {
                    granted = false
                    if (valid()) onWritten()
                }
                400 -> Unit // failed write
            }
            false
        }
        queue.connected()
        for (epoch in 1L..4L) {
            granted = true
            moves.move(100 * epoch.toInt(), false, RemoteFocuserGrant(epoch) { granted })
            testScheduler.runCurrent()
            granted = false
            release(epoch)
            testScheduler.runCurrent()
        }
        assertEquals(listOf(1L, 2L), stops)
        assertEquals(2L, moves.revision)
    }

    @Test fun serialJogAfterStopWaitsForMeasuredRestPositionAndKeepsOriginalGrant() = runTest {
        val transport = Any()
        val queue = FocuserCommandQueue(this, transport)
        val limits = EAFInfo("serial", 0, 60_000, 60_000, 1)
        val sent = mutableListOf<Int>()
        var measured = 500
        var epoch = 1
        val moves = SerialFocuserMotion(queue, { limits }, { measured }) { target, valid, onWritten ->
            assertTrue(Thread.holdsLock(transport))
            assertTrue(valid())
            sent += target
            onWritten()
            true
        }
        fun halt() = queue.submit(Kind.HALT) { moves.haltRequested() }
        queue.connected()
        moves.move(900, false) { true }
        testScheduler.runCurrent()
        halt()
        moves.move(10, true) { epoch == 1 }
        moves.move(-3, true) { epoch == 1 }
        testScheduler.runCurrent()
        assertEquals(listOf(900), sent)
        measured = 700
        synchronized(transport) { moves.idlePositionReceived() }
        assertEquals(listOf(900, 710, 707), sent)

        halt()
        moves.move(100, true) { epoch == 1 }
        testScheduler.runCurrent()
        epoch++
        synchronized(transport) { moves.idlePositionReceived() }
        assertEquals(3, sent.size)

        halt()
        moves.move(15, true) { true }
        testScheduler.runCurrent()
        halt() // the next STOP invalidates the deferred jog even before it reaches the serial port
        synchronized(transport) { moves.idlePositionReceived() }
        testScheduler.runCurrent()
        synchronized(transport) { moves.idlePositionReceived() }
        assertEquals(3, sent.size)
    }

    @Test fun stopRevokesBothDequeuedAndPendingRemoteSettings() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val sent = mutableListOf<String>()
        queue.connected()
        queue.submit(Kind.SETTING, allowed = { true }) { valid ->
            sent += "reading"
            queue.submit(Kind.HALT) { sent += "stop" }
            if (valid()) sent += "zero"
        }
        queue.submit(Kind.SETTING, allowed = { true }) { sent += "max" }
        testScheduler.runCurrent()
        queue.submit(Kind.SETTING, allowed = { true }) { sent += "new" }
        testScheduler.runCurrent()
        assertEquals(listOf("reading", "stop", "new"), sent)
    }

    @Test fun normalCommandsPreserveOrderAndUseTheTransportMonitor() = runTest {
        val transport = Any()
        val queue = FocuserCommandQueue(this, transport)
        val sent = mutableListOf<Int>()
        queue.connected()
        repeat(4) { index ->
            queue.submit(if (index % 2 == 0) Kind.SETTING else Kind.MOVE) {
                assertTrue(Thread.holdsLock(transport))
                sent += index
            }
        }
        assertTrue(sent.isEmpty())
        testScheduler.runCurrent()
        assertEquals(listOf(0, 1, 2, 3), sent)
    }

    @Test fun stopPreemptsQueuedMotionButPreservesSettingsAndNewMotion() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val sent = mutableListOf<String>()
        queue.connected()
        queue.submit(Kind.SETTING) { sent += "direction" }
        queue.submit(Kind.MOVE) { sent += "absolute" }
        queue.submit(Kind.SETTING) { sent += "limit" }
        queue.submit(Kind.MOVE) { sent += "relative" }
        queue.submit(Kind.HALT) { sent += "stop" }
        queue.submit(Kind.MOVE) { sent += "new" }
        testScheduler.runCurrent()
        assertEquals(listOf("stop", "direction", "limit", "new"), sent)
    }

    @Test fun stopDuringAnAlreadySentMoveIsNextAndInvalidatesLaterMoves() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val sent = mutableListOf<String>()
        queue.connected()
        queue.submit(Kind.MOVE) {
            sent += "started"
            queue.submit(Kind.HALT) { sent += "stop" }
        }
        queue.submit(Kind.MOVE) { sent += "late" }
        testScheduler.runCurrent()
        assertEquals(listOf("started", "stop"), sent)
    }

    @Test(timeout = 10_000)
    fun stopDoesNotWaitForStatusReadAndInvalidatesItsPendingWrite() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val queue = FocuserCommandQueue(scope, Any())
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val sent = mutableListOf<String>()
        try {
            queue.connected()
            queue.submit(Kind.MOVE) { current ->
                reading.countDown()
                release.await()
                if (current()) sent += "move"
            }
            assertTrue(reading.await(3, TimeUnit.SECONDS))
            queue.submit(Kind.HALT) {
                sent += "stop"
                stopped.countDown()
            }
            release.countDown()
            assertTrue(stopped.await(3, TimeUnit.SECONDS))
            assertEquals(listOf("stop"), sent)
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test fun stopRevokesPollContinuationsAndLateSubmissionsWithoutCancellingNewMoves() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val sent = mutableListOf<String>()
        queue.connected()
        lateinit var continuation: () -> Boolean
        var sweepActive = true
        queue.submit(Kind.MOVE, allowed = { sweepActive }) { current ->
            continuation = current
            sent += "overshoot"
        }
        testScheduler.runCurrent()
        assertTrue(continuation())
        queue.submit(Kind.HALT) { sent += "stop" }
        assertTrue(!continuation())
        sweepActive = false
        queue.submit(Kind.MOVE, allowed = { sweepActive }) { sent += "late return" }
        queue.submit(Kind.MOVE) { sent += "manual" }
        testScheduler.runCurrent()
        assertEquals(listOf("overshoot", "stop", "manual"), sent)
    }

    @Test fun disconnectDiscardsOldStopsMovesAndSettingsEvenOnTheSameAdapter() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val sent = mutableListOf<String>()
        queue.connected()
        queue.submit(Kind.HALT) { sent += "old stop" }
        queue.submit(Kind.MOVE) { sent += "old move" }
        queue.submit(Kind.SETTING) { sent += "old limit" }
        queue.disconnected()
        queue.submit(Kind.HALT) { sent += "offline stop" }
        queue.connected()
        queue.submit(Kind.MOVE) { sent += "new" }
        testScheduler.runCurrent()
        assertEquals(listOf("new"), sent)
    }

    @Test fun disconnectDuringStatusReadCannotSendAnOldStopToTheReopenedDevice() = runTest {
        val queue = FocuserCommandQueue(this, Any())
        val sent = mutableListOf<String>()
        queue.connected()
        queue.submit(Kind.HALT) { current ->
            queue.disconnected()
            queue.connected()
            if (current()) sent += "old stop"
            queue.submit(Kind.MOVE) { sent += "new" }
        }
        testScheduler.runCurrent()
        assertEquals(listOf("new"), sent)
    }

    @Test fun failedExchangeDoesNotStrandAnAlreadyRequestedStop() = runTest {
        val sent = mutableListOf<String>()
        val queue = FocuserCommandQueue(this, Any()) { sent += it.message.orEmpty() }
        queue.connected()
        queue.submit(Kind.MOVE) {
            queue.submit(Kind.HALT) { sent += "stop" }
            error("failed")
        }
        testScheduler.runCurrent()
        assertEquals(listOf("failed", "stop"), sent)
    }
}
