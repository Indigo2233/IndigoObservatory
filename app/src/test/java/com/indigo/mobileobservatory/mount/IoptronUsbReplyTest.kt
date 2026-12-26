package com.indigo.mobileobservatory.mount

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class IoptronUsbReplyTest {
    private fun reply(count: Int, vararg chunks: String): String {
        val input = chunks.iterator()
        return readIoptronUsbReply(count, 1500, { 0L }) { buffer, _ ->
            check(buffer.size >= 64)
            val bytes = input.next().toByteArray()
            bytes.copyInto(buffer)
            bytes.size
        }
    }

    @Test fun readsModelInOnePacketOrFragments() {
        assertEquals("0025", reply(4, "0025"))
        assertEquals("0025", reply(4, "00", "", "2", "5"))
        assertEquals("0025", reply(4, "0025#"))
    }

    @Test fun readsSingleByteAcknowledgement() {
        assertEquals("1", reply(1, "1"))
    }

    @Test fun preservesDriverFailure() {
        val failure = IOException("USB disconnected")
        val result = runCatching { readIoptronUsbReply(4, 1500, { 0L }) { _, _ -> throw failure } }
        assertSame(failure, result.exceptionOrNull())
    }

    @Test fun partialReplyUsesOriginalDeadline() {
        var now = 0L
        val result = runCatching {
            readIoptronUsbReply(4, 250, { now }) { buffer, timeout ->
                now += timeout
                buffer[0] = 48
                1
            }
        }
        assertEquals(250L, now)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("received 2"))
    }
}
