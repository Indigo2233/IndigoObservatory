package com.indigo.mobileobservatory.camera.uvc

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UvcUsbDevicesTest {
    private val first = UvcAttachment("/dev/bus/usb/001/002", 2, 0x05E3, 0xF12B)
    private val twin = first.copy(path = "/dev/bus/usb/001/003", id = 3)
    private val other = first.copy(vid = 0x0C45, pid = 0x6366)

    @Test fun reservationsFollowUsbPathsAndIgnoreStaleReleases() {
        val main = Any()
        val guide = Any()
        val next = Any()
        try {
            assertTrue(first.claim(main))
            assertTrue(twin.claim(guide))
            assertFalse(first.claim(guide))
            assertFalse(other.claim(next))
            first.release(main)
            assertTrue(other.claim(next))
            first.release(main)
            assertFalse(first.claim(main))
            assertFalse(twin.claim(main))
        } finally {
            first.release(main)
            first.release(guide)
            twin.release(guide)
            twin.release(main)
            other.release(next)
        }
    }

    @Test fun distinctDevicesStreamTogetherButReconnectWaitsForItsOwnDescriptor() = runBlocking {
        val reader = UvcReader()
        val entered = CompletableDeferred<Unit>()
        val finish = CountDownLatch(1)
        val closed = CompletableDeferred<Int>()
        val main = launch {
            reader.run({ null }, { 3 }, { closed.complete(it) }, path = first.path) {
                entered.complete(Unit)
                check(finish.await(5, TimeUnit.SECONDS))
                "stopped"
            }
        }
        try {
            withTimeout(5_000) { entered.await() }
            assertEquals("guide", reader.run({ null }, { 4 }, {}, path = twin.path) { "guide" })
            main.cancel()
            assertFalse(closed.isCompleted)
            assertEquals("Camera already in use", reader.run({ null }, { 5 }, {}, path = first.path) { "unexpected" })
            val next = launch(start = CoroutineStart.UNDISPATCHED) {
                assertEquals("new", reader.run({ null }, { check(closed.isCompleted); 6 }, {},
                    waitForClose = true, path = first.path) { "new" })
            }
            assertFalse(next.isCompleted)
            finish.countDown()
            next.join()
            assertEquals(3, closed.await())
        } finally {
            finish.countDown()
            main.join()
        }
    }

    @Test fun identicalCamerasSurviveReorderedScansButDetachExpiresOnlyThatPickerKey() {
        val index = UvcDeviceIndex()
        val keys = index.refresh(listOf(first, twin))
        val selected = keys.getValue(first)
        val neighbour = keys.getValue(twin)
        assertNotEquals(selected, neighbour)
        assertEquals(keys, index.refresh(listOf(twin, first)))
        assertFalse(index.matches(twin, selected))
        index.detach(first)
        assertFalse(index.matches(first, selected))
        assertTrue(index.matches(twin, neighbour))
        val replugged = index.refresh(listOf(first, twin))
        assertNotEquals(selected, replugged[first])
        assertFalse(index.matches(first, selected))
        assertTrue(index.matches(twin, neighbour))
    }

    @Test fun emptyRescanOrReplacementAtSamePathInvalidatesASelection() {
        val index = UvcDeviceIndex()
        val key = index.refresh(listOf(first)).getValue(first)
        index.refresh(emptyList())
        assertFalse(index.matches(first, key))
        assertNotEquals(key, index.refresh(listOf(other))[other])
        assertFalse(index.matches(other, key))
    }

    @Test fun vendorClaimExpiresOnlyTheMatchingAttachmentAndPreservesPickerOrder() {
        val index = UvcDeviceIndex()
        val video = listOf(twin, first)
        val initial = index.refresh(video)
        assertEquals(listOf(first, twin), initial.keys.toList())
        assertEquals(mapOf(twin to initial.getValue(twin)), index.refresh(video, listOf(first)))
        assertFalse(index.matches(first, initial.getValue(first)))
        assertTrue(index.matches(twin, initial.getValue(twin)))
        val restored = index.refresh(video)
        assertNotEquals(initial[first], restored[first])
        assertEquals(initial[twin], restored[twin])
    }

    @Test fun knownSerialFollowsHardwareAndIsQualifiedByModel() {
        val identity = first.cameraIdentity("  123ABC ", emptyList())
        assertEquals("05E3:F12B", first.model)
        assertEquals("0C45:6366", other.model)
        assertEquals(identity, twin.cameraIdentity("123ABC", listOf("neighbour")))
        assertNotEquals(identity, other.cameraIdentity("123ABC", emptyList()))
    }

    @Test fun missingDuplicateOrUnverifiableSerialIsConnectionLocal() {
        val anonymous = listOf(null, "", "   ", "000000")
        for (serial in anonymous) {
            assertNotEquals(first.cameraIdentity(serial, emptyList()), first.cameraIdentity(serial, emptyList()))
        }
        for (peer in listOf(null, "", " 123 ")) {
            val selected = first.cameraIdentity("123", listOf(peer))
            assertNotEquals(selected, twin.cameraIdentity("123", listOf(peer)))
            assertNotEquals(selected, first.cameraIdentity("123", emptyList()))
        }
    }
}
