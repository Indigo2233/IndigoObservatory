package com.indigo.mobileobservatory.camera.uvc

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UvcUsbPermissionTest {
    private val gate = UvcUsbPermission()
    private var attached = true
    private var runtime = false
    private var usb = false
    private suspend fun connect(requestUsb: suspend () -> Unit = { error("unexpected USB prompt") }) =
        gate.authorize({ attached }, { runtime }, { usb }, requestUsb)

    @Test fun concurrentSlotsShareOneCameraPromptAndGetSeparateUsbGrants() = runTest {
        gate.resumed.value = true
        val firstUsb = CompletableDeferred<Unit>()
        var secondUsb = false
        val main = async { connect { firstUsb.await(); usb = true } }
        runCurrent()
        val prompt = checkNotNull(gate.prompt.value)
        val guide = async { gate.authorize({ true }, { runtime }, { secondUsb }) { secondUsb = true } }
        runCurrent()
        assertEquals(prompt, gate.prompt.value)
        runtime = true
        prompt.answer.complete(true)
        runCurrent()
        assertNull(gate.prompt.value)
        assertFalse(secondUsb)
        assertFalse(guide.isCompleted)
        firstUsb.complete(Unit)
        assertEquals(UvcGrant.GRANTED, main.await())
        assertEquals(UvcGrant.GRANTED, guide.await())
        assertTrue(usb && secondUsb)
    }

    @Test fun queuedSlotRechecksAttachmentAndAlreadyAuthorizedDeviceDoesNotWait() = runTest {
        gate.resumed.value = true
        runtime = true
        val waiting = async { connect { CompletableDeferred<Unit>().await() } }
        runCurrent()
        var guideAttached = true
        val queued = async { gate.authorize({ guideAttached }, { true }, { false }) { error("detached") } }
        runCurrent()
        assertFalse(queued.isCompleted)
        assertEquals(UvcGrant.GRANTED, gate.authorize({ true }, { true }, { true }) { error("already granted") })
        assertEquals(0L, currentTime)
        guideAttached = false
        waiting.cancelAndJoin()
        assertEquals(UvcGrant.DETACHED, queued.await())
    }

    @Test fun promptsAreOrderedAndNeitherPromptNorOpenRunsInTheBackground() = runTest {
        var usbPrompts = 0
        val result = async {
            connect {
                usbPrompts++
                gate.resumed.value = false
                usb = true
            }
        }
        runCurrent()
        assertNull(gate.prompt.value)
        gate.resumed.value = true
        runCurrent()
        gate.resumed.value = false
        runtime = true
        checkNotNull(gate.prompt.value).answer.complete(true)
        runCurrent()
        assertEquals(0, usbPrompts)
        gate.resumed.value = true
        runCurrent()
        assertEquals(1, usbPrompts)
        assertFalse(result.isCompleted)
        gate.resumed.value = true
        assertEquals(UvcGrant.GRANTED, result.await())
        assertNull(gate.prompt.value)
    }

    @Test fun cameraDenialOrRevocationDoesNotOpenTheUsbDialog() = runTest {
        gate.resumed.value = true
        for (reply in listOf(false, true)) {
            val pending = async { connect() }
            runCurrent()
            checkNotNull(gate.prompt.value).answer.complete(reply)
            assertEquals(UvcGrant.CAMERA_DENIED, pending.await())
            assertNull(gate.prompt.value)
        }
    }

    @Test fun delayedResultAfterCancelCannotAuthorizeAnotherCamera() = runTest {
        gate.resumed.value = true
        val first = async { connect() }
        runCurrent()
        val oldPrompt = checkNotNull(gate.prompt.value)
        first.cancelAndJoin()
        assertNull(gate.prompt.value)
        val second = async { connect() }
        runCurrent()
        val newPrompt = checkNotNull(gate.prompt.value)
        assertNotEquals(oldPrompt.key, newPrompt.key)
        oldPrompt.answer.complete(true)
        runCurrent()
        assertFalse(second.isCompleted)
        newPrompt.answer.complete(false)
        assertEquals(UvcGrant.CAMERA_DENIED, second.await())
    }

    @Test fun usbBroadcastRequiresBothLiveGrantsAndTheOriginalAttachment() = runTest {
        gate.resumed.value = true
        runtime = true
        assertEquals(UvcGrant.USB_DENIED, connect { })
        assertEquals(UvcGrant.CAMERA_DENIED, connect { usb = true; runtime = false })
        usb = false
        runtime = true
        assertEquals(UvcGrant.DETACHED, connect { usb = true; attached = false })
        assertEquals(UvcGrant.DETACHED, connect())
        attached = true
        assertEquals(UvcGrant.GRANTED, connect())
    }

    @Test fun detachDuringCameraGrantCannotRequestUsbAccess() = runTest {
        gate.resumed.value = true
        val pending = async { connect() }
        runCurrent()
        attached = false
        runtime = true
        checkNotNull(gate.prompt.value).answer.complete(true)
        assertEquals(UvcGrant.DETACHED, pending.await())
    }

    @Test fun lostPermissionBroadcastTimesOutAndCanBeRetried() = runTest {
        gate.resumed.value = true
        runtime = true
        val attempt = runCatching { connect { CompletableDeferred<Unit>().await() } }
        assertTrue(attempt.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(60_000L, currentTime)
        assertEquals(UvcGrant.GRANTED, connect { usb = true })
    }

    @Test fun alreadyGrantedPermissionsProceedWithoutForegroundResume() = runTest {
        gate.resumed.value = false
        runtime = true
        usb = true
        assertEquals(UvcGrant.GRANTED, connect())
        assertEquals(0L, currentTime)
    }
}
