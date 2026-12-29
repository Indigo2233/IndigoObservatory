package com.indigo.mobileobservatory.camera.uvc

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UvcReaderTest {
    private val control = UsbInterfaceInfo(3, 14, 1)
    private val stream = UsbInterfaceInfo(4, 14, 2)
    private val serial = UsbInterfaceInfo(0, 2, 2)

    @Test fun findsControlAndStreamingInCompositeWithAlternateSettings() {
        assertTrue(hasUvcPair(listOf(serial, stream, stream, control)))
        assertTrue(hasUvcPair(listOf(control, stream)))
    }

    @Test fun rejectsMountOnlyIncompleteAndAliasedVideoInterfaces() {
        assertFalse(hasUvcPair(emptyList()))
        assertFalse(hasUvcPair(listOf(serial, serial.copy(type = 255))))
        assertFalse(hasUvcPair(listOf(serial, control)))
        assertFalse(hasUvcPair(listOf(stream, stream)))
        assertFalse(hasUvcPair(listOf(control, stream.copy(number = control.number))))
    }

    @Test fun permissionDenialAndTimeoutNeverOpenAndAllowRetry() = runTest {
        val reader = UvcReader(StandardTestDispatcher(testScheduler))
        suspend fun attempt(grant: suspend () -> String?) =
            reader.run<Int>(grant, { error("unexpected open") }, {}) { error("unexpected read") }
        assertEquals("denied", attempt { "denied" })
        val result = runCatching { attempt { CompletableDeferred<String?>().await() } }
        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(60_000L, currentTime)
        assertEquals("ok", reader.run({ null }, { 7 }, {}) { "ok" })
    }

    @Test fun oldGrantCannotOpenAfterCancelOrStealASecondSession() = runTest {
        val reader = UvcReader(StandardTestDispatcher(testScheduler))
        val oldGrant = CompletableDeferred<String?>()
        var opened = 0
        val waiting = launch {
            reader.run({ oldGrant.await() }, { ++opened }, {}) { "ok" }
        }
        runCurrent()
        assertEquals("Camera already in use", reader.run({ null }, { ++opened }, {}) { "ok" })
        waiting.cancelAndJoin()
        val next = async { reader.run({ null }, { ++opened }, {}) { "ok" } }
        oldGrant.complete(null)
        assertEquals("ok", next.await())
        assertEquals(1, opened)
    }

    @Test fun switchingMainCamerasWaitsForTeardownBeforeOpening() = runTest {
        val reader = UvcReader(StandardTestDispatcher(testScheduler))
        val release = CompletableDeferred<String?>()
        val old = launch { reader.run({ release.await() }, { 4 }, {}) { "old" } }
        runCurrent()
        val next = async { reader.run({ null }, { 5 }, {}, waitForClose = true) { "new" } }
        runCurrent()
        assertFalse(next.isCompleted)
        release.complete(null)
        old.join()
        assertEquals("new", next.await())
    }

    @Test fun cancelledOrTimedOutSwitchCannotTakeTheLeaseLater() = runTest {
        val reader = UvcReader(StandardTestDispatcher(testScheduler))
        val old = launch { reader.run({ CompletableDeferred<String?>().await() }, { 4 }, {}) { "old" } }
        runCurrent()
        suspend fun switch() = reader.run({ null }, { 5 }, {}, waitForClose = true) { "new" }
        val pending = launch { switch() }
        runCurrent()
        pending.cancelAndJoin()
        assertEquals("Camera already in use", switch())
        assertEquals(2_000L, currentTime)
        old.cancelAndJoin()
        assertEquals("new", switch())
    }

    @Test fun cancellationInsideOpenClosesDescriptorWithoutStartingNativeReader() = runTest {
        val reader = UvcReader(StandardTestDispatcher(testScheduler))
        val steps = mutableListOf<String>()
        val capture = launch {
            val owner = coroutineContext.job
            reader.run({ null }, {
                steps.add("open")
                owner.cancel()
                9
            }, { steps.add("close $it") }) { error("unexpected read") }
        }
        capture.join()
        assertTrue(capture.isCancelled)
        assertEquals(listOf("open", "close 9"), steps)
    }

    @Test fun cancellationDoesNotReleaseLeaseOrCloseFdUnderABlockingRead() = runBlocking {
        val reader = UvcReader()
        val entered = CompletableDeferred<Unit>()
        val finish = CountDownLatch(1)
        val closed = CompletableDeferred<Int>()
        val capture = launch {
            reader.run({ null }, { 11 }, { closed.complete(it) }) {
                entered.complete(Unit)
                check(finish.await(5, TimeUnit.SECONDS))
                "stopped"
            }
        }
        try {
            withTimeout(5_000L) { entered.await() }
            capture.cancel()
            assertFalse(closed.isCompleted)
            assertEquals("Camera already in use", reader.run({ null }, { 12 }, {}) { "unexpected" })
        } finally {
            finish.countDown()
            capture.join()
        }
        assertTrue(closed.isCompleted)
        assertEquals(11, closed.await())
        assertEquals("ok", reader.run({ null }, { 12 }, {}) { "ok" })
    }

    @Test fun closeOnceAfterNativeErrorAndAfterSuccessfulReconnect() = runTest {
        val reader = UvcReader(StandardTestDispatcher(testScheduler))
        val steps = mutableListOf<String>()
        suspend fun run(fd: Int?) = reader.run({ null }, { fd }, { steps.add("close $it") }) {
            steps.add("read $it")
            if (it == 3) throw UnsatisfiedLinkError()
            "stopped"
        }
        assertEquals("Cannot open USB camera", run(null))
        assertTrue(runCatching { run(3) }.exceptionOrNull() is UnsatisfiedLinkError)
        assertEquals("stopped", run(4))
        assertEquals(listOf("read 3", "close 3", "read 4", "close 4"), steps)
    }
}
