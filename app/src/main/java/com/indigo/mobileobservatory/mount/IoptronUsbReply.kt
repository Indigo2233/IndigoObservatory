package com.indigo.mobileobservatory.mount

import java.io.IOException

internal fun readIoptronUsbReply(
    count: Int,
    timeoutMs: Int,
    elapsedRealtime: () -> Long,
    read: (ByteArray, Int) -> Int
): String {
    // Allow a full USB bulk packet including FTDI status bytes even for a one-byte ACK.
    val buffer = ByteArray(512)
    val reply = ByteArray(count)
    val deadline = elapsedRealtime() + timeoutMs
    var offset = 0
    while (offset < count) {
        val remaining = deadline - elapsedRealtime()
        if (remaining <= 0) throw IOException("Mount USB timeout: expected $count bytes, received $offset.")
        val size = read(buffer, remaining.coerceAtMost(200L).toInt())
        if (size <= 0) continue
        val length = minOf(size, count - offset)
        buffer.copyInto(reply, offset, 0, length)
        offset += length
    }
    return reply.toString(Charsets.US_ASCII)
}
