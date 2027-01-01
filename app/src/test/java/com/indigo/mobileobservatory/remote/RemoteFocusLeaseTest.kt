package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.accessories.focuser.FocuserController
import com.indigo.mobileobservatory.accessories.focuser.RemoteFocuserGrant
import com.indigo.mobileobservatory.quality.StarQualityReader
import com.indigo.mobileobservatory.simulation.VirtualFocuserController
import com.indigo.mobileobservatory.simulation.VirtualObservatory
import com.indigo.mobileobservatory.ui.viewmodel.AutofocusMotion
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteFocusLeaseTest {
    @Test fun retiredServersCannotTakeOverTheNextLease() {
        val authority = RemoteControlAuthority()
        val role = RemoteSessionRole.CONTROL
        val active = authority.claim("b", role, "new")
        val late = authority.claim("a", role, "old", takeover = true, acceptsControl = { false })
        assertFalse(late.granted)
        assertTrue(authority.isActive("b", active.credential))
    }

    @Test fun expirationCancelsTheActiveNativeTokenEvenWithoutAnotherRequest() = runTest {
        val authority = RemoteControlAuthority(leaseDurationMs = 100, clock = { testScheduler.currentTime },
            expiryScope = backgroundScope)
        val grant = authority.claim("a", RemoteSessionRole.CONTROL, "inspect")
        val entered = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val request = JSONObject()
        val measurement = launch(Dispatchers.IO) {
            StarQualityReader.cancellable(request, cancel = { token ->
                (token == request.getLong("cancelToken")).also { if (it) stopped.countDown() }
            }) {
                entered.countDown()
                stopped.await(5, TimeUnit.SECONDS)
                JSONObject()
            }
        }
        authority.onLeaseLost = { _, epoch -> if (epoch == grant.state.epoch) measurement.cancel() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        testScheduler.advanceTimeBy(101)
        assertTrue(stopped.await(500, TimeUnit.MILLISECONDS))
        measurement.join()
        assertTrue(measurement.isCancelled)
    }

    @Test fun anIdleSocketCannotKeepMovingAfterTheRenewedLeaseExpires() = runTest {
        val authority = RemoteControlAuthority(leaseDurationMs = 100, clock = { testScheduler.currentTime },
            expiryScope = backgroundScope)
        val virtual = VirtualFocuserController(VirtualObservatory(), StandardTestDispatcher(testScheduler))
        var sent: (() -> Boolean)? = null
        val device = object : FocuserController by virtual {
            override fun moveTo(position: Int, current: () -> Boolean) {
                sent = current
                virtual.moveTo(position, current)
            }
        }
        val a = authority.claim("a", RemoteSessionRole.CONTROL, "first")
        val owner = Job()
        val sweep = AutofocusMotion(device, owner, authority.focuserMotionGuard("a", a.state.epoch)) { false }
        val losses = mutableListOf<Long>()
        authority.onLeaseLost = { _, epoch ->
            losses.add(epoch)
            device.releaseRemoteMotion(epoch)
            sweep.leaseLost(epoch)
        }
        try {
            val start = device.currentPosition.value
            sweep.moveTo(start + 4000) { true }
            assertEquals(a.state.epoch, (sent as RemoteFocuserGrant).epoch)
            testScheduler.advanceTimeBy(75)
            authority.heartbeat("a", a.credential)
            testScheduler.advanceTimeBy(60)
            assertTrue(device.isMoving.value)
            assertTrue(owner.isActive)
            // No calls to the authority, even observe(), after the heartbeat.
            testScheduler.advanceTimeBy(100)
            assertEquals(listOf(a.state.epoch), losses)
            assertTrue(owner.isCancelled)
            assertFalse(device.isMoving.value)
            assertFalse(requireNotNull(sent).invoke())
            assertTrue(device.currentPosition.value in (start + 1) until (start + 4000))
            val b = authority.claim("b", RemoteSessionRole.CONTROL, "next")
            val next = Job()
            val newSweep = AutofocusMotion(device, next, authority.focuserMotionGuard("b", b.state.epoch)) { false }
            newSweep.leaseLost(a.state.epoch)
            assertFalse(newSweep.interrupted)
            newSweep.moveTo(start) { true }
            sweep.moveTo(start + 5000) { true }
            assertEquals(b.state.epoch, (sent as RemoteFocuserGrant).epoch)
            authority.onLeaseLost = { _, epoch -> newSweep.leaseLost(epoch) }
            authority.claim("c", RemoteSessionRole.CONTROL, "takeover", takeover = true)
            assertTrue(next.isCancelled)
        } finally {
            virtual.destroy()
        }
    }
}
