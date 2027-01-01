package com.indigo.mobileobservatory.accessories.focuser

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FocuserConnectionTest {
    @Test(timeout = 10_000)
    fun serialAdaptersNeverTakeTheirExchangeMonitorOnDetachOrShutdown() {
        val caller = Executors.newSingleThreadExecutor()
        try {
            listOf(EFucoserSerialFocuserController(), GeminiEafSerialFocuserController()).forEach { driver ->
                synchronized(driver) {
                    caller.submit {
                        driver.close()
                        driver.destroy()
                    }.get(3, TimeUnit.SECONDS)
                }
            }
        } finally {
            caller.shutdownNow()
        }
    }

    @Test(timeout = 10_000)
    fun blockedExchangeCannotDelayDetachOrSendAPendingMove() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val transport = Any()
        val opened = AtomicBoolean(false)
        val sent = AtomicBoolean(false)
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val caller = Executors.newSingleThreadExecutor()
        val link = FocuserConnection(scope, transport, {}, {
            if (opened.getAndSet(false)) closed.countDown()
        }) {
            synchronized(transport) {
                reading.countDown()
                release.await()
            }
        }
        try {
            assertTrue(link.open(5) { opened.set(true); true })
            assertTrue(reading.await(3, TimeUnit.SECONDS))
            link.commands.submit(FocuserCommandQueue.Kind.MOVE) { sent.set(true) }
            caller.submit { link.close(device = 5) }.get(3, TimeUnit.SECONDS)
            assertNull(link.commands.connectionId)
            assertTrue(opened.get())
            release.countDown()
            assertTrue(closed.await(3, TimeUnit.SECONDS))
            assertFalse(sent.get())
        } finally {
            release.countDown()
            caller.shutdownNow()
            scope.cancel()
        }
    }

    @Test
    fun delayedReleaseAndOldPollCannotCloseAReopenedDeviceWithTheSameId() = runTest {
        val calls = mutableListOf<String>()
        var open = false
        val link = FocuserConnection(backgroundScope, Any(), {}, {
            if (open) calls += "closed"
            open = false
        }) { awaitCancellation() }
        assertTrue(link.open(3) { open = true; true })
        runCurrent()
        val previous = link.commands.connectionId
        link.close(device = 3)
        assertNull(link.commands.connectionId)
        assertTrue(link.open(3) { open = true; true })
        link.commands.submit(FocuserCommandQueue.Kind.HALT, previous) { calls += "old halt" }
        link.commands.submit(FocuserCommandQueue.Kind.MOVE) { calls += "new move" }
        runCurrent()
        assertTrue(open)
        assertEquals(listOf("closed", "new move"), calls)
    }

    @Test
    fun lateProbeAfterDetachCannotPublishRolesOrRetireTheReplacement() = runTest {
        val published = mutableListOf<String>()
        val detached = mutableListOf<Int>()
        val probes = FocuserConnectJobs(backgroundScope, StandardTestDispatcher(testScheduler)) { detached += it }
        val wait = kotlinx.coroutines.CompletableDeferred<Unit>()
        probes.start(3, {
            // A blocking probe can complete even after cancellation.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { wait.await() }
            "old"
        }) { published += it }
        runCurrent()
        probes.cancel(4)
        assertEquals(3, probes.deviceId)
        probes.cancel(3)
        val newProbe = kotlinx.coroutines.CompletableDeferred<String>()
        probes.start(3, { newProbe.await() }) { published += it }
        wait.complete(Unit)
        runCurrent()
        assertEquals(3, probes.deviceId)
        assertTrue(published.isEmpty())
        newProbe.complete("new")
        runCurrent()
        assertEquals(listOf(3), detached)
        assertEquals(listOf("new"), published)
        assertNull(probes.deviceId)
    }

    @Test
    fun detachCancelsOnlyTheMatchingSerialBootAndNeverPublishesItsResult() = runTest {
        val link = FocuserConnection(backgroundScope, Any(), {}, {}) { awaitCancellation() }
        val published = mutableListOf<Boolean>()
        val attempts = FocuserConnectJobs(backgroundScope, StandardTestDispatcher(testScheduler)) {
            link.close(device = it)
        }
        lateinit var first: Job
        attempts.start(3, {
            first = coroutineContext.job
            link.openSerial(3, 2200L, { true }) { error("Detached during boot") }
        }) { published += it }
        runCurrent()
        assertEquals(3, link.deviceId)
        attempts.cancel(4)
        assertTrue(first.isActive)
        attempts.cancel(3)
        assertTrue(first.isCancelled)
        assertNull(attempts.deviceId)
        assertNull(link.deviceId)
        attempts.start(3, { link.open(3) { true } }) { published += it }
        runCurrent()
        assertNotNull(link.commands.connectionId)
        assertNull(attempts.deviceId)
        assertEquals(listOf(true), published)
    }
}
