package com.indigo.mobileobservatory.camera.toupcam

import com.indigo.mobileobservatory.accessories.focuser.FocuserController
import com.indigo.mobileobservatory.accessories.focuser.ToupTekFocuserAdapter
import com.indigo.mobileobservatory.remote.RemoteControlAuthority
import com.indigo.mobileobservatory.remote.RemoteSessionRole
import com.indigo.mobileobservatory.remote.focuserMotionGuard
import com.indigo.mobileobservatory.sequence.SequenceControl
import com.indigo.mobileobservatory.ui.viewmodel.AutofocusMotion
import com.indigo.mobileobservatory.ui.viewmodel.SequenceFocuserMove
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ToupTekAafTest {
    @Test
    fun expiredSweepRetainsFailedHaltAndLocalStopFlushesOtherQueuedMoves() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        val adapter = ToupTekFocuserAdapter(controller)
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val authority = RemoteControlAuthority(clock = { testScheduler.currentTime })
        val epoch = authority.claim("client", RemoteSessionRole.CONTROL, "tab").state.epoch
        val sweep = AutofocusMotion(adapter, Job(), authority.focuserMotionGuard("client", epoch)) { false }
        sweep.moveTo(100) { true }
        runCurrent()
        authority.revoke()
        sdk.haltStatus = -1
        adapter.releaseRemoteMotion(epoch)
        runCurrent()
        assertEquals(1, sdk.halts)
        sdk.haltStatus = 0
        adapter.releaseRemoteMotion(epoch)
        runCurrent()
        assertEquals(2, sdk.halts)
        adapter.moveTo(200)
        sweep.cancel()
        runCurrent()
        assertEquals(3, sdk.halts)
        assertEquals(listOf(100), sdk.targets)
        sweep.cancel()
        runCurrent()
        assertEquals(4, sdk.halts)
    }

    @Test
    fun passiveHaltCancelsUnsentMovesEvenWhileTheGrantIsValid() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        val adapter = ToupTekFocuserAdapter(controller)
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val authority = RemoteControlAuthority(clock = { testScheduler.currentTime })
        val epoch = authority.claim("client", RemoteSessionRole.CONTROL, "tab").state.epoch
        val sweep = AutofocusMotion(adapter, Job(), authority.focuserMotionGuard("client", epoch)) { false }
        sweep.moveTo(100) { true }
        sweep.halt()
        runCurrent()
        assertTrue(sdk.targets.isEmpty())
        sweep.moveTo(50) { true }
        runCurrent()
        assertEquals(listOf(50), sdk.targets)
    }

    @Test
    fun lossOfBothReadbacksDuringMoveAttemptsHaltBeforeDisconnect() = runTest {
        val sdk = FocuserSdk().apply { moving = false }
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        controller.moveTo(200)
        runCurrent()
        sdk.positionStatus = -1
        sdk.motionStatus = -1
        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(1, sdk.halts)
        assertFalse(controller.isConnected.value)
    }

    @Test
    fun lostEncoderRetiresBeforePublishingIdleEvenWithUnsupportedOrStoppedMotion() = runTest {
        for (motionReport in listOf(null, false, true)) {
            val sdk = FocuserSdk()
            val events = mutableListOf<String>()
            val handle = EAFController.SdkHandle { events += "closed" }
            // A blocked SDK read can return after the two-second settle deadline.
            var elapsed = 0L
            val controller = EAFController(sdk.aaf, backgroundScope, handle) { elapsed }
            assertTrue(controller.initialize("ToupTek", "test"))
            runCurrent()
            controller.moveTo(200)
            runCurrent()
            elapsed = 2_100
            sdk.moving = motionReport
            sdk.positionStatus = -1
            sdk.onPositionRead = {
                assertTrue(controller.isConnected.value)
                assertTrue(controller.isMoving.value)
                events += "missing"
            }
            sdk.onHalt = {
                assertTrue(controller.isConnected.value)
                assertTrue(controller.isMoving.value)
                events += "halt"
            }
            advanceTimeBy(1_800)
            assertEquals(List(4) { "missing" }, events)
            assertTrue(controller.isMoving.value)
            runCurrent()
            assertEquals(List(5) { "missing" } + listOf("halt", "closed"), events)
            assertFalse(controller.isConnected.value)
            assertNull(controller.connectionId)
        }
    }

    @Test
    fun silentTransportAfterHaltRetiresInsteadOfPublishingIdle() = runTest {
        val sdk = FocuserSdk().apply { moving = false }
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        controller.moveTo(200)
        runCurrent()
        controller.halt()
        runCurrent()
        sdk.positionStatus = -1
        advanceTimeBy(1300)
        assertTrue(controller.isMoving.value)
        advanceTimeBy(6000)
        runCurrent()
        assertFalse(controller.isConnected.value)
        assertFalse(controller.isMoving.value)
    }

    @Test
    fun failedMotionReadAtZeroAllowsRelativeMovesAndPositionReadback() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "0547:16c4"))
        runCurrent()
        assertEquals(0, controller.currentPosition.value)
        assertEquals(60000, controller.eafInfo.value?.maxPosition)
        assertFalse(controller.isMoving.value)

        controller.moveRelative(-100)
        runCurrent()
        assertTrue(sdk.targets.isEmpty())
        controller.moveRelative(100)
        runCurrent()
        assertEquals(listOf(100), sdk.targets)
        assertTrue(controller.isMoving.value)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(100, controller.currentPosition.value)
        assertFalse(controller.isMoving.value)
        assertFalse(controller.commandFailed.value)

        controller.moveRelative(-100)
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(100, 0), sdk.targets)
        assertEquals(0, controller.currentPosition.value)
        assertFalse(controller.isMoving.value)
    }

    @Test
    fun rejectedOrUnreachedMoveReleasesControlsAndReportsFailure() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "0547:16c4"))
        runCurrent()

        sdk.moveStatus = 0x80070057u.toInt()
        controller.moveTo(100)
        runCurrent()
        assertTrue(controller.commandFailed.value)
        assertFalse(controller.isMoving.value)

        sdk.moveStatus = 1 // The SDK can return a successful no-op.
        controller.moveTo(100)
        runCurrent()
        assertFalse(controller.commandFailed.value)
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(controller.commandFailed.value)
        assertFalse(controller.isMoving.value)
        assertEquals(0, controller.currentPosition.value)
    }

    @Test
    fun haltCancelsTheBacklashReturnBeforeTheNextPoll() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "0547:16c4"))
        runCurrent()

        controller.setBacklash(20, 1)
        controller.moveTo(100)
        runCurrent()
        assertEquals(listOf(120), sdk.targets)
        controller.halt()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, sdk.halts)
        assertEquals(listOf(120), sdk.targets)
        assertFalse(controller.isMoving.value)
    }

    @Test
    fun stopDuringFailureReturnRevokesTheQueuedTargetWithoutWaitingForCleanup() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val owner = Job()
        val motion = AutofocusMotion(ToupTekFocuserAdapter(controller), owner) { false }
        motion.moveTo(150) { true }
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(150, controller.currentPosition.value)

        withContext(NonCancellable) {
            motion.halt()
            runCurrent()
            motion.moveTo(0) { true }
            motion.cancel()
            assertTrue(owner.isCancelled)
            // The sweep has not polled again. Only the adapter gets to run.
            runCurrent()
            assertEquals(listOf(150), sdk.targets)
            assertEquals(2, sdk.halts)
        }
        motion.moveTo(0) { true }
        controller.moveTo(200)
        runCurrent()
        assertEquals(listOf(150, 200), sdk.targets)
    }

    @Test
    fun mountStopDuringBacklashReadPreventsTheSecondLegEvenBeforeHaltRuns() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        controller.setBacklash(20, 1)
        var stopped = false
        val motion = AutofocusMotion(ToupTekFocuserAdapter(controller), Job()) { stopped }
        motion.moveTo(100) { true }
        runCurrent()
        assertEquals(listOf(120), sdk.targets)
        sdk.onPositionRead = { stopped = true }
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(motion.interrupted)
        assertEquals(listOf(120), sdk.targets)
        motion.cancel()
        runCurrent()
        assertEquals(1, sdk.halts)
    }

    @Test
    fun oneStepSequenceMoveWaitsForBothBacklashLegsBeforeNextExposure() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        controller.setBacklash(20, 1)
        runCurrent() // Apply the queued setting before the sequence snapshots its optics.
        val move = SequenceFocuserMove(ToupTekFocuserAdapter(controller))
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            move.run(1, SequenceControl(), { false }, { true })
        }
        assertFalse(task.isCompleted)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(21, 1), sdk.targets)
        assertTrue(controller.isMoving.value)
        assertFalse(task.isCompleted)
        advanceTimeBy(300)
        runCurrent()
        assertTrue(task.isCompleted)
        task.await()
        assertFalse(move.running)
        assertFalse(controller.isMoving.value)
        assertEquals(1, controller.currentPosition.value)
    }

    @Test
    fun stoppedSequenceCannotSendPendingMoveOrBacklashReturn() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val move = SequenceFocuserMove(ToupTekFocuserAdapter(controller))
        val control = SequenceControl()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            move.run(100, control, { false }, { true })
        }
        control.stop()
        advanceTimeBy(150)
        runCurrent()
        assertTrue(pending.isCancelled)
        assertTrue(sdk.targets.isEmpty())
        assertEquals(1, sdk.halts)

        controller.setBacklash(20, 1)
        runCurrent()
        var stopped = false
        val moving = async(start = CoroutineStart.UNDISPATCHED) {
            move.run(100, SequenceControl(), { stopped }, { true })
        }
        runCurrent()
        assertEquals(listOf(120), sdk.targets)
        stopped = true
        assertTrue(move.stop())
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(moving.isCancelled)
        assertEquals(listOf(120), sdk.targets)
        assertEquals(2, sdk.halts)
        assertFalse(move.running)
    }

    @Test
    fun stopCanRetryAfterAThrownHaltAndAnAsynchronousUsbFailure() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val adapter = ToupTekFocuserAdapter(controller)
        var attempts = 0
        val flaky = object : FocuserController by adapter {
            override fun halt(expectedConnection: java.util.UUID?) {
                if (++attempts == 1) error("I/O")
                adapter.halt(expectedConnection)
            }
        }
        val owner = Job()
        val motion = AutofocusMotion(flaky, owner) { false }
        motion.moveTo(50) { true }
        runCurrent()
        assertEquals("I/O", runCatching { motion.cancel() }.exceptionOrNull()?.message)
        assertTrue(owner.isCancelled)
        sdk.haltStatus = -1
        motion.stopMotion()
        runCurrent()
        assertTrue(controller.commandFailed.value)
        assertEquals(1, sdk.halts)
        sdk.haltStatus = 0
        motion.stopMotion()
        runCurrent()
        assertEquals(2, sdk.halts)
        assertFalse(controller.commandFailed.value)
        assertTrue(controller.isMoving.value)
        advanceTimeBy(1_000)
        runCurrent()
        // Legacy E_NOTIMPL requires a real encoder read even without ISMOVING.
        assertEquals(50, controller.currentPosition.value)
        assertFalse(controller.isMoving.value)
    }

    @Test(timeout = 10_000)
    fun unplugWhilePollingImmediatelyRetiresTheConnectionAndDropsTheQueuedMove() {
        val sdk = FocuserSdk()
        val polling = CountDownLatch(1)
        val release = CountDownLatch(1)
        var reads = 0
        sdk.onPositionRead = {
            if (++reads == 2) {
                polling.countDown()
                release.await()
            }
        }
        val owner = SupervisorJob()
        val controller = EAFController(sdk.aaf, CoroutineScope(owner + Dispatchers.IO)) { 0L }
        val caller = Executors.newSingleThreadExecutor()
        try {
            assertTrue(controller.initialize("GS-AAF", "test"))
            assertTrue(polling.await(3, TimeUnit.SECONDS))
            controller.moveTo(777)
            caller.submit { controller.close() }.get(3, TimeUnit.SECONDS)
            assertNull(controller.connectionId)
            assertFalse(controller.isConnected.value)
            release.countDown()
            // Re-open through the same driver's transport monitor, before or
            // after the deferred USB release has had a chance to run.
            assertTrue(controller.initialize("GS-AAF", "test"))
            assertTrue(controller.isConnected.value)
            assertTrue(sdk.targets.isEmpty())
        } finally {
            release.countDown()
            caller.shutdownNow()
            controller.destroy()
            owner.cancel()
        }
    }

    @Test
    fun retiredSdkOwnerCannotCloseOrMoveAReplacementInAnotherViewModel() = runTest {
        val events = mutableListOf<String>()
        val sdk = EAFController.SdkHandle { events += "close" }
        val first = FocuserSdk()
        val next = FocuserSdk().apply { onPositionRead = { events += "read next" } }
        val previous = EAFController(first.aaf, backgroundScope, sdk) { testScheduler.currentTime }
        val replacement = EAFController(next.aaf, backgroundScope, sdk) { testScheduler.currentTime }
        assertTrue(previous.initialize("ToupTek", "old"))
        assertFalse(replacement.initialize("ToupTek", "new"))
        assertTrue(previous.isConnected.value)
        assertTrue(events.isEmpty())
        previous.moveTo(100)
        previous.close()
        assertNull(previous.connectionId)
        assertTrue(events.isEmpty()) // release job is still queued
        assertTrue(replacement.initialize("ToupTek", "new"))
        assertEquals(listOf("close", "read next"), events)
        replacement.moveTo(200)
        runCurrent()
        assertTrue(first.targets.isEmpty())
        assertEquals(listOf(200), next.targets)
        assertEquals(1, events.count { it == "close" })
        assertTrue(replacement.isConnected.value)
        replacement.close()
        runCurrent()
        assertEquals(2, events.count { it == "close" })
    }

    @Test
    fun haltDoesNotPermitAFReturnUntilBothMotionAndEncoderAreFresh() = runTest {
        val sdk = FocuserSdk().apply { moving = false }
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        controller.moveTo(300)
        runCurrent()
        sdk.moving = true
        controller.halt()
        runCurrent()
        assertTrue(controller.isMoving.value)
        sdk.position = 100
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(controller.isMoving.value)
        assertEquals(100, controller.currentPosition.value)

        sdk.moving = false
        sdk.positionStatus = -1
        advanceTimeBy(200)
        runCurrent()
        assertTrue(controller.isMoving.value)
        sdk.positionStatus = 0
        sdk.position = 40
        sdk.motionStatus = -1
        advanceTimeBy(200)
        runCurrent()
        assertTrue(controller.isMoving.value)
        sdk.motionStatus = 0
        advanceTimeBy(200)
        runCurrent()
        assertFalse(controller.isMoving.value)
        assertEquals(40, controller.currentPosition.value)
        controller.moveTo(0)
        runCurrent()
        assertEquals(listOf(300, 0), sdk.targets)
    }

    @Test
    fun queuedRemoteSettingsAreBoundToTheOriginalGrantAndStopRevision() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        val adapter = ToupTekFocuserAdapter(controller)
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val authority = RemoteControlAuthority(clock = { testScheduler.currentTime })
        fun claim(): () -> Boolean {
            val epoch = authority.claim("client", RemoteSessionRole.CONTROL, "tab").state.epoch
            return authority.focuserMotionGuard("client", epoch)
        }
        fun enqueue(grant: () -> Boolean) {
            adapter.setZero(grant)
            adapter.setDirection(1, grant)
            adapter.setFineStep(5, grant)
            adapter.setCoarseStep(50, grant)
            adapter.setMaxStep(45_000, grant)
            adapter.setBacklash(12, 1, grant)
        }
        val initial = adapter.eafInfo.value
        enqueue(claim())
        authority.revoke()
        val newGrant = claim()
        runCurrent()
        assertEquals(initial, adapter.eafInfo.value)
        assertTrue(sdk.settings.isEmpty())
        enqueue(newGrant)
        adapter.halt()
        runCurrent()
        assertEquals(1, sdk.halts)
        assertEquals(initial, adapter.eafInfo.value)
        assertTrue(sdk.settings.isEmpty())
        enqueue(newGrant)
        runCurrent()
        assertEquals(listOf(ToupcamJni.AAF_SETZERO, ToupcamJni.AAF_SETDIRECTION, ToupcamJni.AAF_SETFINE,
            ToupcamJni.AAF_SETCOARSE, ToupcamJni.AAF_SETCOARSE, ToupcamJni.AAF_SETMAXSTEP), sdk.settings)
        assertEquals(12, adapter.eafInfo.value?.backlashSteps)
    }

    @Test
    fun revokedRemoteMovesDoNotRunAfterSameClientReclaimsControl() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        val adapter = ToupTekFocuserAdapter(controller)
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val authority = RemoteControlAuthority(clock = { testScheduler.currentTime })
        fun claim(): () -> Boolean {
            val epoch = authority.claim("client", RemoteSessionRole.CONTROL, "tab").state.epoch
            return authority.focuserMotionGuard("client", epoch)
        }
        val old = claim()
        adapter.moveTo(100, old)
        adapter.moveRelative(200, old)
        authority.revoke()
        adapter.moveRelative(50, claim())
        runCurrent()
        assertEquals(listOf(50), sdk.targets)
        assertEquals(0, sdk.halts)
    }

    @Test
    fun losingControlStopsAnIssuedMoveButLeavesANewerOwnerAndLocalAutofocusAlone() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        val adapter = ToupTekFocuserAdapter(controller)
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val authority = RemoteControlAuthority(clock = { testScheduler.currentTime })
        authority.onLeaseLost = { _, epoch -> adapter.releaseRemoteMotion(epoch) }
        fun claim() = authority.claim("client", RemoteSessionRole.CONTROL, "tab").state.epoch
        val first = claim()
        adapter.moveTo(200, authority.focuserMotionGuard("client", first))
        runCurrent()
        assertTrue(adapter.isMoving.value)
        authority.revoke()
        val second = claim()
        adapter.moveTo(300, authority.focuserMotionGuard("client", second))
        runCurrent()
        assertEquals(1, sdk.halts)
        assertEquals(listOf(200, 300), sdk.targets)
        adapter.releaseRemoteMotion(first)
        runCurrent()
        assertEquals(1, sdk.halts)
        adapter.moveTo(400)
        runCurrent()
        authority.revoke()
        runCurrent()
        assertEquals(1, sdk.halts)
        assertEquals(listOf(200, 300, 400), sdk.targets)
        controller.close()
    }

    @Test
    fun remoteLeaseExpiryBetweenBacklashLegsDoesNotCancelLocalMoves() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        val adapter = ToupTekFocuserAdapter(controller)
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        val authority = RemoteControlAuthority(leaseDurationMs = 500L, clock = { testScheduler.currentTime })
        val epoch = authority.claim("client", RemoteSessionRole.CONTROL, "tab").state.epoch
        adapter.setBacklash(20, 1)
        adapter.moveRelative(100, authority.focuserMotionGuard("client", epoch))
        runCurrent()
        assertEquals(listOf(120), sdk.targets)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(120), sdk.targets)
        assertFalse(adapter.isMoving.value)
        adapter.moveTo(50)
        runCurrent()
        assertEquals(listOf(120, 50), sdk.targets)
    }

    @Test
    fun reopeningSameAdapterRejectsOldSweepMotionAndHalt() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "same-id"))
        runCurrent()
        val motion = AutofocusMotion(ToupTekFocuserAdapter(controller), Job()) { false }
        motion.moveTo(100) { true }
        controller.close()
        assertTrue(controller.initialize("GS-AAF", "same-id"))
        assertFalse(motion.sameFocuser)
        controller.moveTo(200)
        motion.cancel()
        runCurrent()
        assertEquals(listOf(200), sdk.targets)
        assertEquals(0, sdk.halts)
    }

    @Test
    fun normalBacklashStillReachesItsFinalTargetAndHonorsTravel() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "test"))
        runCurrent()
        controller.setBacklash(20, 1)
        val motion = AutofocusMotion(ToupTekFocuserAdapter(controller), Job()) { false }
        motion.moveTo(59_990) { true }
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(listOf(60_000, 59_990), sdk.targets)
        assertEquals(59_990, controller.currentPosition.value)
        assertFalse(controller.isMoving.value)
    }

    @Test
    fun lostPositionReadbackIsReportedAndNextMoveCanRunAfterRecovery() = runTest {
        val sdk = FocuserSdk()
        val controller = EAFController(sdk.aaf, backgroundScope) { testScheduler.currentTime }
        assertTrue(controller.initialize("GS-AAF", "0547:16c4"))
        runCurrent()

        sdk.positionStatus = 0x8001011fu.toInt()
        controller.moveTo(100)
        runCurrent()
        advanceTimeBy(1_600) // Four consecutive missed polls, still inside the recovery window.
        runCurrent()
        assertEquals(0, controller.currentPosition.value)
        assertTrue(controller.isMoving.value)
        assertTrue(controller.isConnected.value)
        controller.moveTo(200)
        runCurrent()
        assertTrue(controller.commandFailed.value)
        assertEquals(listOf(100), sdk.targets)

        sdk.positionStatus = 0
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(100, controller.currentPosition.value)
        controller.moveTo(200)
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(100, 200), sdk.targets)
        assertEquals(200, controller.currentPosition.value)
        assertFalse(controller.commandFailed.value)
    }

    @Test
    fun motionUsesReturnedValueAndPreservesSdkFailuresForWrites() {
        var moving = 0
        val aaf = ToupTekAaf { _, _, result ->
            if (result == null) 0x80070057u.toInt() else {
                result[0] = moving
                0
            }
        }
        assertEquals(false, aaf.isMoving())
        moving = 1
        assertEquals(true, aaf.isMoving())
        moving = -1
        assertNull(aaf.isMoving())
        assertFalse(aaf.write(ToupcamJni.AAF_SETPOSITION, 100))
    }

    @Test
    fun rangeQuerySelectsMaxStepAndKeepsConfiguredTravelSeparate() {
        val aaf = ToupTekAaf { action, argument, result ->
            result!![0] = when (action) {
                ToupcamJni.AAF_RANGEMAX -> {
                    assertEquals(ToupcamJni.AAF_GETMAXSTEP, argument)
                    65000
                }
                ToupcamJni.AAF_GETMAXSTEP -> 60000
                else -> error("Unexpected AAF action $action")
            }
            0
        }
        assertEquals(65000, aaf.readMaxStepLimit())
        assertEquals(60000, aaf.read(ToupcamJni.AAF_GETMAXSTEP))
    }

    private class FocuserSdk {
        var position = 0
        var moving: Boolean? = null
        var motionStatus = 0
        var moveStatus = 0
        var haltStatus = 0
        val settings = mutableListOf<Int>()
        var positionStatus = 0
        var onPositionRead: () -> Unit = {}
        var onHalt: () -> Unit = {}
        var halts = 0
            private set
        val targets = mutableListOf<Int>()
        val aaf = ToupTekAaf { action, argument, result ->
            when (action) {
                ToupcamJni.AAF_SETPOSITION -> {
                    assertNull(result)
                    targets += argument
                    if (moveStatus == 0) position = argument
                    moveStatus
                }
                ToupcamJni.AAF_ISMOVING -> moving?.let {
                    result!![0] = if (it) 1 else 0
                    motionStatus
                } ?: 0x80004001u.toInt()
                ToupcamJni.AAF_GETPOSITION -> {
                    onPositionRead()
                    result!![0] = position
                    positionStatus
                }
                ToupcamJni.AAF_HALT -> {
                    assertNull(result)
                    onHalt()
                    halts++
                    haltStatus
                }
                ToupcamJni.AAF_SETZERO, ToupcamJni.AAF_SETMAXSTEP, ToupcamJni.AAF_SETFINE,
                ToupcamJni.AAF_SETCOARSE, ToupcamJni.AAF_SETDIRECTION -> {
                    assertNull(result)
                    settings += action
                    0
                }
                else -> {
                    result!![0] = when (action) {
                        ToupcamJni.AAF_GETMAXSTEP -> 60000
                        ToupcamJni.AAF_RANGEMAX -> 65000
                        else -> 1
                    }
                    0
                }
            }
        }
    }
}
