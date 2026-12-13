package com.indigo.mobileobservatory.camera.dslr

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import com.indigo.mobileobservatory.camera.CameraBrand
import com.indigo.mobileobservatory.util.FileLogger

data class PtpEndpoints(
    val usbInterface: UsbInterface,
    val bulkOut: UsbEndpoint,
    val bulkIn: UsbEndpoint,
    val interruptIn: UsbEndpoint?
)

internal class PtpTransactionCounter(private var nextValue: Int = 0) {
    fun next(): Int = nextValue++

    fun reset() {
        nextValue = 0
    }
}

/**
 * Packet-aligned PTP Bulk IN container reader.
 *
 * Linux/Android usbfs returns -EOVERFLOW (-1 in UsbDeviceConnection.bulkTransfer) whenever
 * the host submits a Bulk IN URB smaller than the USB packet transmitted by the camera
 * (for example, requesting 12 bytes when Nikon sends a 389-byte GetDeviceInfo packet).
 *
 * Every underlying bulkRead call issued by this reader requests an exact integer multiple
 * of [maxPacketSize], while preserving any trailing coalesced bytes for the next container.
 */
internal class PtpPacketContainerReader(
    maxPacketSize: Int,
    chunkTargetBytes: Int = DEFAULT_CHUNK_BYTES,
    private val bulkRead: (buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int) -> Int
) {
    val packetSize: Int = maxPacketSize.coerceAtLeast(64)
    val chunkSize: Int = ((chunkTargetBytes.coerceAtLeast(packetSize) + packetSize - 1) / packetSize) * packetSize

    private val scratch = ByteArray(chunkSize)
    private var scratchOffset = 0
    private var scratchLimit = 0

    fun clearBuffer() {
        scratchOffset = 0
        scratchLimit = 0
    }

    fun readContainer(timeoutMs: Int, operation: String): PtpContainer {
        val header = ByteArray(PtpConstants.HEADER_SIZE)
        var headerFilled = 0
        while (headerFilled < PtpConstants.HEADER_SIZE) {
            ensureScratchBytes(timeoutMs, operation, headerFilled, PtpConstants.HEADER_SIZE)
            val take = minOf(PtpConstants.HEADER_SIZE - headerFilled, scratchLimit - scratchOffset)
            scratch.copyInto(header, destinationOffset = headerFilled, startIndex = scratchOffset, endIndex = scratchOffset + take)
            scratchOffset += take
            headerFilled += take
        }

        val lengthLong = ptpU32(header, 0)
        if (lengthLong < PtpConstants.HEADER_SIZE || lengthLong > PtpConstants.MAX_CONTAINER_BYTES) {
            clearBuffer()
            throw PtpException("$operation PTP container length $lengthLong")
        }
        val length = lengthLong.toInt()
        val type = ptpU16(header, 4)
        val code = ptpU16(header, 6)
        val transactionId = ptpU32(header, 8).toInt()
        if (length == PtpConstants.HEADER_SIZE) {
            return PtpContainer(type, code, transactionId, ByteArray(0))
        }

        // Allocate the payload buffer ONCE (avoids a duplicate 24-55 MB copyOfRange allocation on .NEF RAWs).
        val payloadLength = length - PtpConstants.HEADER_SIZE
        val payload = ByteArray(payloadLength)
        var payloadOffset = 0

        // 1) Drain any payload bytes already received inside the initial packet(s).
        if (scratchOffset < scratchLimit) {
            val take = minOf(payloadLength - payloadOffset, scratchLimit - scratchOffset)
            scratch.copyInto(payload, destinationOffset = payloadOffset, startIndex = scratchOffset, endIndex = scratchOffset + take)
            scratchOffset += take
            payloadOffset += take
        }

        // 2) Drain all remaining container bytes through packet-aligned 16 KiB `scratch` reads
        // (offset = 0, length <= Linux usbfs MAX_USBFS_BUFFER_SIZE = 16,384).
        while (payloadOffset < payloadLength) {
            ensureScratchBytes(timeoutMs, operation, PtpConstants.HEADER_SIZE + payloadOffset, length)
            val take = minOf(payloadLength - payloadOffset, scratchLimit - scratchOffset)
            scratch.copyInto(payload, destinationOffset = payloadOffset, startIndex = scratchOffset, endIndex = scratchOffset + take)
            scratchOffset += take
            payloadOffset += take
        }

        return PtpContainer(type, code, transactionId, payload)
    }

    private fun ensureScratchBytes(timeoutMs: Int, operation: String, offset: Int, total: Int) {
        if (scratchOffset < scratchLimit) return
        scratchOffset = 0
        scratchLimit = 0
        val read = bulkRead(scratch, 0, scratch.size, timeoutMs)
        if (read <= 0) {
            throw PtpException("$operation PTP bulk IN failed: $read at $offset/$total")
        }
        scratchLimit = read
    }

    companion object {
        // Matches Linux kernel drivers/usb/core/devio.c MAX_USBFS_BUFFER_SIZE (16 KiB),
        // an exact multiple of both USB 2.0 (512 B) and USB 3.0 (1024 B) wMaxPacketSize.
        private const val DEFAULT_CHUNK_BYTES = 16_384
    }
}

object DslrUsb {
    private const val TAG = "DslrUsb"

    fun brandForVendor(vendorId: Int): CameraBrand? = when (vendorId) {
        PtpConstants.NIKON_VENDOR_ID -> CameraBrand.NIKON
        PtpConstants.CANON_VENDOR_ID -> CameraBrand.CANON
        PtpConstants.SONY_VENDOR_ID -> CameraBrand.SONY
        else -> null
    }

    fun isGuideForbidden(brand: CameraBrand): Boolean = when (brand) {
        CameraBrand.NIKON, CameraBrand.CANON, CameraBrand.SONY -> true
        else -> false
    }

    fun displayName(device: UsbDevice): String = when (brandForVendor(device.vendorId)) {
        CameraBrand.NIKON -> NikonUsbModels.modelName(device.productId, device.productName)
        else -> device.productName?.takeIf { it.isNotBlank() } ?: "PTP Camera"
    }

    fun findPtpInterface(device: UsbDevice): PtpEndpoints? {
        for (index in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(index)
            if (usbInterface.interfaceClass != PtpConstants.USB_CLASS_STILL_IMAGE) continue
            if (usbInterface.interfaceSubclass != PtpConstants.USB_STILL_IMAGE_SUBCLASS) continue
            if (usbInterface.interfaceProtocol != PtpConstants.USB_STILL_IMAGE_PROTOCOL) continue
            var bulkOut: UsbEndpoint? = null
            var bulkIn: UsbEndpoint? = null
            var interruptIn: UsbEndpoint? = null
            for (epIndex in 0 until usbInterface.endpointCount) {
                val endpoint = usbInterface.getEndpoint(epIndex)
                when {
                    endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                        endpoint.direction == UsbConstants.USB_DIR_OUT -> bulkOut = endpoint
                    endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                        endpoint.direction == UsbConstants.USB_DIR_IN -> bulkIn = endpoint
                    endpoint.type == UsbConstants.USB_ENDPOINT_XFER_INT &&
                        endpoint.direction == UsbConstants.USB_DIR_IN -> interruptIn = endpoint
                }
            }
            if (bulkOut != null && bulkIn != null) {
                return PtpEndpoints(usbInterface, bulkOut, bulkIn, interruptIn)
            }
        }
        FileLogger.w(
            TAG,
            "No PTP still-image interface on VID=0x${device.vendorId.toString(16)} " +
                "PID=0x${device.productId.toString(16)}"
        )
        return null
    }

    fun isSupportedMainCamera(device: UsbDevice): Boolean {
        val brand = brandForVendor(device.vendorId) ?: return false
        if (brand != CameraBrand.NIKON) return false
        return findPtpInterface(device) != null
    }
}

class PtpTransport(
    private val connection: UsbDeviceConnection,
    private val endpoints: PtpEndpoints,
    private val timeoutMs: Int = 10_000
) : PtpWire {
    private val lock = Any()
    private val transactionIds = PtpTransactionCounter()
    private val reader = PtpPacketContainerReader(
        maxPacketSize = endpoints.bulkIn.maxPacketSize.coerceAtLeast(512)
    ) { buffer, offset, length, timeout ->
        bulkInWithRetry(buffer, offset, length, timeout)
    }

    fun claim() {
        if (!connection.claimInterface(endpoints.usbInterface, true)) {
            throw PtpException("Failed to claim PTP interface ${endpoints.usbInterface.id}")
        }
        reader.clearBuffer()
    }

    fun release() {
        reader.clearBuffer()
        runCatching { connection.releaseInterface(endpoints.usbInterface) }
    }

    /**
     * Last-resort USB Still Image class reset, used ONLY after a clean PTP OpenSession
     * attempt has failed at the USB transport layer. Unconditional reset or CLEAR_FEATURE(HALT)
     * before the first OpenSession desynchronizes USB data toggles on Nikon DSLRs/mirrorless bodies.
     */
    fun recoverTransport() {
        reader.clearBuffer()
        val interfaceNumber = endpoints.usbInterface.id
        val resetResult = runCatching {
            connection.controlTransfer(
                PTP_CONTROL_REQUEST_TYPE_CLASS_OUT,
                PTP_CLASS_REQUEST_DEVICE_RESET,
                0,
                interfaceNumber,
                null,
                0,
                timeoutMs
            )
        }.getOrElse { result ->
            FileLogger.w(TAG, "PTP device reset failed: ${result.message}")
            -1
        }
        FileLogger.i(TAG, "PTP device reset iface=$interfaceNumber result=$resetResult")
        if (resetResult >= 0) {
            try {
                Thread.sleep(NIKON_RESET_SETTLE_MS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw PtpException("PTP reset interrupted")
            }
        }
        clearEndpointHalt(endpoints.bulkIn, "IN")
        clearEndpointHalt(endpoints.bulkOut, "OUT")
        drainInput()
    }

    override fun beginSession() {
        synchronized(lock) {
            transactionIds.reset()
            reader.clearBuffer()
        }
    }

    override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult =
        transact(code, params, dataOut, timeoutMs)

    override fun transact(code: Int, params: LongArray, dataOut: ByteArray?, timeoutMs: Int): PtpResult {
        synchronized(lock) {
            val transactionId = transactionIds.next()
            val operation = "0x${code.toString(16).padStart(4, '0')} tx=$transactionId"
            writeFully(PtpContainer.command(code, transactionId, params).toBytes(), timeoutMs, operation)
            if (dataOut != null) {
                writeFully(PtpContainer.data(code, transactionId, dataOut).toBytes(), timeoutMs, operation)
            }
            val first = readContainerSkippingEvents(timeoutMs, operation)
            return when (first.type) {
                PtpConstants.CONTAINER_DATA -> {
                    val response = readContainerSkippingEvents(timeoutMs, operation)
                    if (response.type != PtpConstants.CONTAINER_RESPONSE) {
                        throw PtpException(
                            "$operation expected PTP response after data, got type ${response.type}"
                        )
                    }
                    PtpResult(response.code, first.payload)
                }
                PtpConstants.CONTAINER_RESPONSE -> PtpResult(first.code, ByteArray(0))
                else -> throw PtpException("$operation unexpected PTP container type ${first.type}")
            }
        }
    }

    private fun writeFully(bytes: ByteArray, timeoutMs: Int, operation: String) {
        var offset = 0
        var recoveryAttempted = false
        while (offset < bytes.size) {
            val remaining = bytes.size - offset
            val written = connection.bulkTransfer(
                endpoints.bulkOut,
                bytes,
                offset,
                remaining,
                timeoutMs
            )
            if (written <= 0) {
                if (!recoveryAttempted) {
                    recoveryAttempted = true
                    clearEndpointHalt(endpoints.bulkOut, "OUT")
                    continue
                }
                throw PtpException("$operation PTP bulk OUT failed: $written")
            }
            offset += written
        }
    }

    private fun readContainerSkippingEvents(timeoutMs: Int, operation: String): PtpContainer {
        repeat(16) {
            val container = reader.readContainer(timeoutMs, operation)
            if (container.type != PtpConstants.CONTAINER_EVENT) return container
        }
        throw PtpException("$operation PTP bulk IN filled with events")
    }

    private fun bulkInWithRetry(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        val t0 = System.nanoTime()
        val read = connection.bulkTransfer(endpoints.bulkIn, buffer, offset, length, timeoutMs)
        if (read > 0) return read
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        if (elapsedMs >= (timeoutMs - 250).coerceAtLeast(500)) {
            // Genuine timeout (e.g. slow SD card flush): do NOT send CLEAR_FEATURE(ENDPOINT_HALT),
            // which resets the host DATA0/DATA1 toggle mid-transfer and wedges Nikon PTP sessions.
            return connection.bulkTransfer(endpoints.bulkIn, buffer, offset, length, timeoutMs)
        }
        // Immediate endpoint stall (< timeout): clear halt only if the USB connection is still alive.
        if (!clearEndpointHalt(endpoints.bulkIn, "IN")) {
            return read
        }
        val retryTimeoutMs = minOf(timeoutMs, 1_500)
        return connection.bulkTransfer(endpoints.bulkIn, buffer, offset, length, retryTimeoutMs)
    }

    private fun clearEndpointHalt(endpoint: UsbEndpoint, direction: String): Boolean {
        val result = runCatching {
            connection.controlTransfer(
                USB_CONTROL_REQUEST_TYPE_STANDARD_OUT,
                USB_STANDARD_REQUEST_CLEAR_FEATURE,
                USB_FEATURE_ENDPOINT_HALT,
                endpoint.address,
                null,
                0,
                timeoutMs
            )
        }.getOrElse { -1 }
        FileLogger.i(
            TAG,
            "PTP bulk $direction clear halt address=0x${endpoint.address.toString(16)} result=$result"
        )
        return result >= 0
    }

    fun drainInput() {
        reader.clearBuffer()
        val buffer = ByteArray(endpoints.bulkIn.maxPacketSize.coerceAtLeast(512))
        var total = 0
        repeat(MAX_DRAIN_PACKETS) {
            val read = runCatching {
                connection.bulkTransfer(
                    endpoints.bulkIn,
                    buffer,
                    buffer.size,
                    DRAIN_TIMEOUT_MS
                )
            }.getOrDefault(-1)
            if (read <= 0) {
                if (total > 0) FileLogger.i(TAG, "PTP bulk IN drained $total stale bytes")
                return
            }
            total += read
        }
        FileLogger.w(TAG, "PTP bulk IN drain reached packet limit after $total bytes")
    }

    companion object {
        private const val TAG = "PtpTransport"
        private const val PTP_CONTROL_REQUEST_TYPE_CLASS_OUT = 0x21
        private const val PTP_CLASS_REQUEST_DEVICE_RESET = 0x66
        private const val USB_CONTROL_REQUEST_TYPE_STANDARD_OUT = 0x02
        private const val USB_STANDARD_REQUEST_CLEAR_FEATURE = 0x01
        private const val USB_FEATURE_ENDPOINT_HALT = 0x00
        private const val NIKON_RESET_SETTLE_MS = 1_500L
        private const val MAX_DRAIN_PACKETS = 8
        private const val DRAIN_TIMEOUT_MS = 80
    }
}
