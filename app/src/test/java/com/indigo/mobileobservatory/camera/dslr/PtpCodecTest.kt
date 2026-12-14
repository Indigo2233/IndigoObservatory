package com.indigo.mobileobservatory.camera.dslr

import com.indigo.mobileobservatory.camera.CameraBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PtpContainerTest {

    @Test
    fun `command container round-trips header and parameters`() {
        val original = PtpContainer.command(
            PtpConstants.OC_OPEN_SESSION,
            transactionId = 7,
            params = longArrayOf(1L, 0x12345678L)
        )
        val parsed = PtpContainer.parse(original.toBytes())

        assertEquals(PtpConstants.CONTAINER_COMMAND, parsed.type)
        assertEquals(PtpConstants.OC_OPEN_SESSION, parsed.code)
        assertEquals(7, parsed.transactionId)
        assertEquals(8, parsed.payload.size)
        assertEquals(1, ptpU32(parsed.payload, 0).toInt())
        assertEquals(0x12345678, ptpU32(parsed.payload, 4).toInt())
    }

    @Test
    fun `device info dataset round-trips strings and opcode lists`() {
        val original = PtpDeviceInfo(
            standardVersion = 0x0064,
            vendorExtensionId = 10,
            vendorExtensionVersion = 0x0064,
            vendorExtensionDesc = "Nikon",
            functionalMode = 0,
            operations = listOf(
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_OPEN_SESSION,
                0x9201
            ),
            events = listOf(0x4002),
            properties = listOf(
                PtpConstants.PROP_EXPOSURE_INDEX,
                PtpConstants.PROP_EXPOSURE_TIME
            ),
            captureFormats = listOf(0x3001),
            imageFormats = listOf(0x3000, 0x3001),
            manufacturer = "Nikon Corporation",
            model = "D5100",
            deviceVersion = "1.01",
            serialNumber = "ABC123"
        )

        val parsed = PtpDeviceInfo.parse(PtpDeviceInfo.encode(original))
        assertEquals(original, parsed)
        assertTrue(parsed.hasOperation(0x9201))
        assertTrue(parsed.hasProperty(PtpConstants.PROP_EXPOSURE_INDEX))
    }

    @Test
    fun `property desc parses writable ISO enumeration`() {
        val payload = PtpWriter().apply {
            u16(PtpConstants.PROP_EXPOSURE_INDEX)
            u16(PtpConstants.TYPE_UINT16)
            u8(1)
            u16(100)
            u16(400)
            u8(PtpConstants.FORM_ENUM)
            u16(4)
            u16(100)
            u16(200)
            u16(400)
            u16(800)
        }.toByteArray()

        val desc = PtpPropertyDesc.parse(payload)
        assertEquals(PtpConstants.PROP_EXPOSURE_INDEX, desc.code)
        assertTrue(desc.writable)
        assertEquals(100L, desc.defaultValue)
        assertEquals(400L, desc.currentValue)
        assertEquals(listOf(100L, 200L, 400L, 800L), desc.enumValues)
    }
}

class PtpSessionTest {

    @Test
    fun `transaction IDs start at zero and reset for each session`() {
        val ids = PtpTransactionCounter()

        assertEquals(0, ids.next())
        assertEquals(1, ids.next())
        ids.reset()
        assertEquals(0, ids.next())
    }

    @Test
    fun `open session reads device info and ISO desc`() {
        val info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 10,
            vendorExtensionVersion = 100,
            vendorExtensionDesc = "",
            functionalMode = 0,
            operations = listOf(PtpConstants.OC_GET_DEVICE_INFO, PtpConstants.OC_OPEN_SESSION),
            events = emptyList(),
            properties = listOf(PtpConstants.PROP_EXPOSURE_INDEX),
            captureFormats = emptyList(),
            imageFormats = emptyList(),
            manufacturer = "Nikon Corporation",
            model = "D5100",
            deviceVersion = "1.00",
            serialNumber = "1"
        )
        val isoPayload = PtpWriter().apply {
            u16(PtpConstants.PROP_EXPOSURE_INDEX)
            u16(PtpConstants.TYPE_UINT16)
            u8(1)
            u16(100)
            u16(200)
            u8(PtpConstants.FORM_ENUM)
            u16(2)
            u16(100)
            u16(200)
        }.toByteArray()
        val wire = RecordingPtpWire(info, mapOf(PtpConstants.PROP_EXPOSURE_INDEX to isoPayload))
        val session = PtpSession(wire)

        val opened = session.open()
        assertEquals("D5100", opened.model)
        val iso = session.getPropertyDesc(PtpConstants.PROP_EXPOSURE_INDEX)
        assertEquals(listOf(100L, 200L), iso.enumValues)
        session.close()
        assertEquals(
            listOf(
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_GET_DEVICE_PROP_DESC,
                PtpConstants.OC_CLOSE_SESSION
            ),
            wire.codes
        )
    }

    @Test
    fun `open session accepts already-open response`() {
        val info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 0,
            vendorExtensionVersion = 0,
            vendorExtensionDesc = "",
            functionalMode = 0,
            operations = emptyList(),
            events = emptyList(),
            properties = emptyList(),
            captureFormats = emptyList(),
            imageFormats = emptyList(),
            manufacturer = "Nikon",
            model = "D5100",
            deviceVersion = "",
            serialNumber = ""
        )
        val wire = RecordingPtpWire(
            info,
            openResponse = PtpConstants.RC_SESSION_ALREADY_OPEN
        )
        val session = PtpSession(wire)
        assertEquals("D5100", session.open().model)
    }

    @Test
    fun `failed open session does not close an unowned session`() {
        val wire = RecordingPtpWire(
            emptyInfo(),
            openResponse = PtpConstants.RC_SESSION_NOT_OPEN
        )

        val error = runCatching { PtpSession(wire).open() }.exceptionOrNull()

        assertTrue(error is PtpException)
        assertEquals(listOf(PtpConstants.OC_OPEN_SESSION), wire.codes)
        assertFalse(wire.codes.contains(PtpConstants.OC_CLOSE_SESSION))
    }
}

class DslrUsbTest {

    @Test
    fun `only Nikon is treated as a supported main-camera vendor for M0`() {
        assertEquals(CameraBrand.NIKON, DslrUsb.brandForVendor(PtpConstants.NIKON_VENDOR_ID))
        assertEquals(CameraBrand.CANON, DslrUsb.brandForVendor(PtpConstants.CANON_VENDOR_ID))
        assertEquals(CameraBrand.SONY, DslrUsb.brandForVendor(PtpConstants.SONY_VENDOR_ID))
        assertEquals(null, DslrUsb.brandForVendor(0x03C3))
        assertTrue(DslrUsb.isGuideForbidden(CameraBrand.NIKON))
        assertFalse(DslrUsb.isGuideForbidden(CameraBrand.ZWO))
    }
}

class PtpHelpersTest {

    @Test
    fun `jpeg extract skips a live view header`() {
        val jpeg = ByteArray(32) { 0x11 }
        jpeg[0] = 0xFF.toByte()
        jpeg[1] = 0xD8.toByte()
        jpeg[30] = 0xFF.toByte()
        jpeg[31] = 0xD9.toByte()
        val payload = ByteArray(64) + jpeg
        val extracted = PtpJpeg.extract(payload)
        assertTrue(extracted.contentEquals(jpeg))
    }

    @Test
    fun `exposure time uses microseconds when the max native value is large`() {
        val values = listOf(125L, 10_000L, 30_000_000L)
        assertEquals(10_000f, PtpExposureTime.toMicroseconds(10_000L, values), 0f)
        assertEquals(10_000L, PtpExposureTime.fromMicroseconds(9_500f, values))
    }

    @Test
    fun `exposure time scales 0_0001 second Nikon units`() {
        val values = listOf(100L, 10_000L, 300_000L)
        assertEquals(10_000f, PtpExposureTime.toMicroseconds(100L, values), 0f)
        assertEquals(30_000_000f, PtpExposureTime.toMicroseconds(300_000L, values), 0f)
        assertEquals(100L, PtpExposureTime.fromMicroseconds(10_000f, values))
    }

    @Test
    fun `nikon live view uses listed opcodes then falls back for Nikon bodies`() {
        val listed = emptyInfo().copy(
            manufacturer = "Canon",
            operations = listOf(0x9201, 0x9202, 0x9203)
        )
        assertEquals(NikonLiveViewOps(0x9201, 0x9202, 0x9203), NikonLiveView.detect(listed))

        val fallback = emptyInfo().copy(manufacturer = "Nikon Corporation", vendorExtensionId = 10)
        assertEquals(
            NikonLiveViewOps(
                PtpConstants.OC_NIKON_START_LIVE_VIEW,
                PtpConstants.OC_NIKON_END_LIVE_VIEW,
                PtpConstants.OC_NIKON_GET_LIVE_VIEW_IMAGE
            ),
            NikonLiveView.detect(fallback)
        )
        assertEquals(null, NikonLiveView.detect(emptyInfo().copy(manufacturer = "Canon")))
    }

}

private fun emptyInfo() = PtpDeviceInfo(
    standardVersion = 100,
    vendorExtensionId = 0,
    vendorExtensionVersion = 0,
    vendorExtensionDesc = "",
    functionalMode = 0,
    operations = emptyList(),
    events = emptyList(),
    properties = emptyList(),
    captureFormats = emptyList(),
    imageFormats = emptyList(),
    manufacturer = "",
    model = "",
    deviceVersion = "",
    serialNumber = ""
)

class PtpSessionWriteTest {

    @Test
    fun `set property value writes a typed data phase`() {
        val info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 10,
            vendorExtensionVersion = 100,
            vendorExtensionDesc = "",
            functionalMode = 0,
            operations = emptyList(),
            events = emptyList(),
            properties = emptyList(),
            captureFormats = emptyList(),
            imageFormats = emptyList(),
            manufacturer = "Nikon",
            model = "D5100",
            deviceVersion = "",
            serialNumber = ""
        )
        val wire = RecordingPtpWire(info)
        val session = PtpSession(wire)
        session.setPropertyValue(PtpConstants.PROP_EXPOSURE_INDEX, PtpConstants.TYPE_UINT16, 400L)
        assertEquals(listOf(PtpConstants.OC_SET_DEVICE_PROP_VALUE), wire.codes)
        assertEquals(PtpConstants.PROP_EXPOSURE_INDEX.toLong(), wire.lastParams.first())
        val encoded = requireNotNull(wire.lastDataOut)
        assertEquals(2, encoded.size)
        assertEquals(400, ptpU16(encoded, 0))
        val read = session.getPropertyValue(PtpConstants.PROP_EXPOSURE_INDEX)
        assertEquals(400L, PtpPropertyDesc.decodeValue(PtpConstants.TYPE_UINT16, read.data))
    }

    @Test
    fun `object handles request all associations with zero`() {
        val info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 0,
            vendorExtensionVersion = 0,
            vendorExtensionDesc = "",
            functionalMode = 0,
            operations = emptyList(),
            events = emptyList(),
            properties = emptyList(),
            captureFormats = emptyList(),
            imageFormats = emptyList(),
            manufacturer = "Nikon",
            model = "D5100",
            deviceVersion = "",
            serialNumber = ""
        )
        val wire = RecordingPtpWire(info)
        val handles = PtpSession(wire).objectHandles()
        assertEquals(listOf(0x12L), handles)
        assertEquals(0L, wire.lastParams[2])
    }
}

private class RecordingPtpWire(
    private val info: PtpDeviceInfo,
    private val propertyPayloads: Map<Int, ByteArray> = emptyMap(),
    private val openResponse: Int = PtpConstants.RC_OK
) : PtpWire {
    val codes = mutableListOf<Int>()
    var lastParams: LongArray = longArrayOf()
    var lastDataOut: ByteArray? = null
    private val writtenValues = mutableMapOf<Int, ByteArray>()

    override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult {
        codes += code
        lastParams = params
        lastDataOut = dataOut
        return when (code) {
            PtpConstants.OC_OPEN_SESSION -> PtpResult(openResponse)
            PtpConstants.OC_CLOSE_SESSION -> PtpResult(PtpConstants.RC_OK)
            PtpConstants.OC_GET_DEVICE_INFO -> PtpResult(PtpConstants.RC_OK, PtpDeviceInfo.encode(info))
            PtpConstants.OC_GET_DEVICE_PROP_DESC -> {
                val property = params.first().toInt() and 0xFFFF
                val payload = propertyPayloads[property] ?: return PtpResult(0x200A)
                PtpResult(PtpConstants.RC_OK, payload)
            }
            PtpConstants.OC_SET_DEVICE_PROP_VALUE -> {
                val property = params.first().toInt() and 0xFFFF
                if (dataOut != null) writtenValues[property] = dataOut
                PtpResult(PtpConstants.RC_OK)
            }
            PtpConstants.OC_GET_DEVICE_PROP_VALUE -> {
                val property = params.first().toInt() and 0xFFFF
                PtpResult(PtpConstants.RC_OK, writtenValues[property] ?: byteArrayOf(0, 0))
            }
            PtpConstants.OC_GET_OBJECT_HANDLES -> {
                val writer = PtpWriter()
                writer.u32(1)
                writer.u32(0x12)
                PtpResult(PtpConstants.RC_OK, writer.toByteArray())
            }
            PtpConstants.OC_GET_STORAGE_IDS -> {
                val writer = PtpWriter()
                writer.u32(1)
                writer.u32(0x00010001)
                PtpResult(PtpConstants.RC_OK, writer.toByteArray())
            }
            PtpConstants.OC_GET_OBJECT -> PtpResult(PtpConstants.RC_OK, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            else -> PtpResult(0x2005)
        }
    }
}

class PtpPacketContainerReaderTest {

    @Test
    fun `every USB bulk read is packet-aligned and handles single-packet Nikon DeviceInfo`() {
        // Real Nikon D610 GetDeviceInfo is 377 payload bytes + 12-byte header = 389 bytes (< 512 maxPacketSize).
        val d610Payload = ByteArray(377) { (it and 0xFF).toByte() }
        val dataContainer = PtpContainer.data(PtpConstants.OC_GET_DEVICE_INFO, 1, d610Payload).toBytes()
        val respContainer = PtpContainer.response(PtpConstants.RC_OK, 1).toBytes()
        val packets = ArrayDeque<ByteArray>().apply {
            addLast(dataContainer)
            addLast(respContainer)
        }
        val requestedLengths = mutableListOf<Int>()

        val reader = PtpPacketContainerReader(maxPacketSize = 512) { buf, off, len, _ ->
            requestedLengths += len
            // Simulate Linux usbfs EOVERFLOW (-1) if caller ever requests fewer bytes than the USB packet!
            val pkt = packets.removeFirst()
            if (len < pkt.size) return@PtpPacketContainerReader -1
            pkt.copyInto(buf, destinationOffset = off)
            pkt.size
        }

        val first = reader.readContainer(5_000, "GetDeviceInfo")
        val second = reader.readContainer(5_000, "GetDeviceInfo")

        assertEquals(PtpConstants.CONTAINER_DATA, first.type)
        assertTrue(first.payload.contentEquals(d610Payload))
        assertEquals(PtpConstants.CONTAINER_RESPONSE, second.type)
        assertEquals(PtpConstants.RC_OK, second.code)
        assertTrue(requestedLengths.all { it % 512 == 0 && it >= 512 })
    }

    @Test
    fun `handles split 12-byte header packet and multi-packet large NEF payload`() {
        val nefPayload = ByteArray(70_123) { ((it * 31) and 0xFF).toByte() }
        val fullBytes = PtpContainer.data(PtpConstants.OC_GET_OBJECT, 4, nefPayload).toBytes()
        // Split into 12-byte short header packet followed by 1024-byte USB3 SuperSpeed packets (Nikon Z 6).
        val packets = ArrayDeque<ByteArray>()
        packets.addLast(fullBytes.copyOfRange(0, 12))
        var pos = 12
        while (pos < fullBytes.size) {
            val end = minOf(pos + 1024, fullBytes.size)
            packets.addLast(fullBytes.copyOfRange(pos, end))
            pos = end
        }
        val requestedLengths = mutableListOf<Int>()
        val reader = PtpPacketContainerReader(maxPacketSize = 1024) { buf, off, len, _ ->
            requestedLengths += len
            var written = 0
            while (packets.isNotEmpty() && written + packets.first().size <= len) {
                val pkt = packets.removeFirst()
                pkt.copyInto(buf, destinationOffset = off + written)
                written += pkt.size
                if (pkt.size < 1024) break // USB short packet ends current URB
            }
            written
        }

        val parsed = reader.readContainer(10_000, "GetObject")
        assertEquals(PtpConstants.CONTAINER_DATA, parsed.type)
        assertEquals(nefPayload.size, parsed.payload.size)
        assertTrue(parsed.payload.contentEquals(nefPayload))
        assertTrue(requestedLengths.all { it % 1024 == 0 && it >= 1024 })
    }
}

class NikonHardwareRegressionTest {

    @Test
    fun `Nikon Z 6 shutter sentinels 0xFFFFFFFD and 0xFFFFFFFF do not corrupt 0_1ms exposure scaling`() {
        // Captured directly from live Nikon Z 6 (PID 0x0443, FW V3.80) PropDesc 0x500D:
        val z6Values = listOf(
            1L, 2L, 4L, 10L, 100L, 10_000L, 150_000L, 300_000L,
            0xFFFFFFFFL, // Bulb
            0xFFFFFFFDL  // Time / Extended
        )
        assertTrue(PtpExposureTime.hasBulb(z6Values))
        // cur=10 on Z 6 is 1/1000 s = 1,000 us (10 * 100 us), NOT 10 us!
        assertEquals(1_000f, PtpExposureTime.toMicroseconds(10L, z6Values), 0.1f)
        assertEquals(30_000_000f, PtpExposureTime.toMicroseconds(300_000L, z6Values), 1f)
        assertEquals(300_000L, PtpExposureTime.fromMicroseconds(30_000_000f, z6Values))
    }

    @Test
    fun `Nikon 0xD100 rational shutter decodes fractional speeds and ignores Bulb and Time sentinels`() {
        // 1/4000 s = (1 << 16) | 4000 = 69536 -> 250 us
        assertEquals(250f, PtpExposureTime.nikonRationalToMicroseconds(69_536L)!!, 0.1f)
        // 30/1 s = (30 << 16) | 1 = 1966081 -> 30,000,000 us
        assertEquals(30_000_000f, PtpExposureTime.nikonRationalToMicroseconds(1_966_081L)!!, 1f)
        // 65535/65535 (Bulb) and 65535/65534 (Time) -> null
        assertEquals(null, PtpExposureTime.nikonRationalToMicroseconds(0xFFFFFFFFL))
        assertEquals(null, PtpExposureTime.nikonRationalToMicroseconds(0xFFFFFFFEL))
    }

    @Test
    fun `jpeg extract preserves full image past embedded EXIF thumbnail EOI and 384-byte LV header`() {
        val header384 = ByteArray(384) { 0x22 }
        // Stray 0xFF 0xD8 without third 0xFF inside binary header coordinates must not fool SOI detector.
        header384[40] = 0xFF.toByte()
        header384[41] = 0xD8.toByte()
        header384[42] = 0x00

        val fullJpeg = ByteArray(120) { 0x55 }
        // Real JPEG SOI: FF D8 FF E1
        fullJpeg[0] = 0xFF.toByte()
        fullJpeg[1] = 0xD8.toByte()
        fullJpeg[2] = 0xFF.toByte()
        fullJpeg[3] = 0xE1.toByte()
        // Embedded EXIF thumbnail EOI early in the file:
        fullJpeg[28] = 0xFF.toByte()
        fullJpeg[29] = 0xD9.toByte()
        // Real main image EOI at the very end:
        fullJpeg[118] = 0xFF.toByte()
        fullJpeg[119] = 0xD9.toByte()

        val extracted = requireNotNull(PtpJpeg.extract(header384 + fullJpeg))
        assertEquals(fullJpeg.size, extracted.size)
        assertTrue(extracted.contentEquals(fullJpeg))
    }

    @Test
    fun `stale SessionAlreadyOpen closes and reopens cleanly to synchronize TransactionID`() {
        var sessionOpenOnDevice = true
        var deviceExpectedTx = 19 // Stale TransactionID from Android MTP service
        val info = emptyInfo().copy(manufacturer = "Nikon Corporation", model = "D610")

        val strictWire = object : PtpWire {
            var nextTx = 0
            override fun beginSession() {
                nextTx = 0
            }

            override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult {
                val tx = nextTx++
                return when (code) {
                    PtpConstants.OC_OPEN_SESSION -> {
                        if (sessionOpenOnDevice) {
                            PtpResult(PtpConstants.RC_SESSION_ALREADY_OPEN)
                        } else {
                            sessionOpenOnDevice = true
                            deviceExpectedTx = 1
                            PtpResult(PtpConstants.RC_OK)
                        }
                    }
                    PtpConstants.OC_CLOSE_SESSION -> {
                        sessionOpenOnDevice = false
                        deviceExpectedTx = 0
                        PtpResult(PtpConstants.RC_OK)
                    }
                    PtpConstants.OC_GET_DEVICE_INFO -> {
                        if (tx != deviceExpectedTx) {
                            PtpResult(PtpConstants.RC_INVALID_TRANSACTION_ID)
                        } else {
                            deviceExpectedTx++
                            PtpResult(PtpConstants.RC_OK, PtpDeviceInfo.encode(info))
                        }
                    }
                    else -> PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
                }
            }
        }

        val opened = PtpSession(strictWire).open()
        assertEquals("D610", opened.model)
    }

    @Test
    fun `DslrCamera unlocks Z 6 Host Mode Manual exposure and captures RAW NEF and SDRAM stills`() {
        val z6Info = PtpDeviceInfo(
            standardVersion = 0x0064,
            vendorExtensionId = 0xFFFFFFFFL,
            vendorExtensionVersion = 0x0064,
            vendorExtensionDesc = "Microsoft.com/DeviceServices: 1.0",
            functionalMode = 0,
            operations = listOf(
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_GET_STORAGE_IDS,
                PtpConstants.OC_GET_OBJECT_HANDLES,
                PtpConstants.OC_GET_OBJECT_INFO,
                PtpConstants.OC_GET_OBJECT,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_GET_DEVICE_PROP_DESC,
                PtpConstants.OC_GET_DEVICE_PROP_VALUE,
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM,
                PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE,
                PtpConstants.OC_NIKON_GET_EVENT,
                PtpConstants.OC_NIKON_DEVICE_READY,
                PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES,
                PtpConstants.OC_NIKON_START_LIVE_VIEW,
                PtpConstants.OC_NIKON_END_LIVE_VIEW,
                PtpConstants.OC_NIKON_GET_LIVE_VIEW_IMAGE,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
                PtpConstants.OC_NIKON_TERMINATE_CAPTURE
            ),
            events = listOf(PtpConstants.EVENT_OBJECT_ADDED, PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM),
            properties = listOf(
                PtpConstants.PROP_COMPRESSION_SETTING,
                PtpConstants.PROP_EXPOSURE_TIME,
                PtpConstants.PROP_EXPOSURE_PROGRAM_MODE,
                PtpConstants.PROP_EXPOSURE_INDEX
            ),
            captureFormats = listOf(PtpConstants.OFC_EXIF_JPEG),
            imageFormats = listOf(PtpConstants.OFC_EXIF_JPEG, PtpConstants.OFC_NEF),
            manufacturer = "Nikon Corporation",
            model = "Z 6",
            deviceVersion = "V3.80",
            serialNumber = "00000000000000000000000008051521"
        )

        var hostMode = 0L
        var programMode = 32849L // Z 6 U2 user mode
        var shutterVal = 10L
        val fakeNefBytes = ByteArray(1024) { (it and 0xFF).toByte() }
        val pendingEvents = mutableListOf<PtpEventRecord>()

        val wire = object : PtpWire {
            override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult {
                return when (code) {
                    PtpConstants.OC_OPEN_SESSION, PtpConstants.OC_CLOSE_SESSION,
                    PtpConstants.OC_NIKON_DEVICE_READY, PtpConstants.OC_DELETE_OBJECT ->
                        PtpResult(PtpConstants.RC_OK)
                    PtpConstants.OC_GET_DEVICE_INFO ->
                        PtpResult(PtpConstants.RC_OK, PtpDeviceInfo.encode(z6Info))
                    PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES -> {
                        val w = PtpWriter().apply {
                            u16Array(listOf(PtpConstants.PROP_NIKON_SHUTTER_SPEED, PtpConstants.PROP_NIKON_RECORDING_MEDIA))
                        }
                        PtpResult(PtpConstants.RC_OK, w.toByteArray())
                    }
                    PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE -> {
                        hostMode = params.firstOrNull() ?: 0L
                        PtpResult(PtpConstants.RC_OK)
                    }
                    PtpConstants.OC_GET_DEVICE_PROP_DESC -> {
                        when (params.first().toInt() and 0xFFFF) {
                            PtpConstants.PROP_EXPOSURE_PROGRAM_MODE -> {
                                val w = PtpWriter().apply {
                                    u16(PtpConstants.PROP_EXPOSURE_PROGRAM_MODE)
                                    u16(PtpConstants.TYPE_UINT16)
                                    u8(if (hostMode == 1L) 1 else 0)
                                    u16(1)
                                    u16(programMode.toInt())
                                    u8(PtpConstants.FORM_ENUM)
                                    u16(2)
                                    u16(1)
                                    u16(32849)
                                }
                                PtpResult(PtpConstants.RC_OK, w.toByteArray())
                            }
                            PtpConstants.PROP_EXPOSURE_TIME -> {
                                val w = PtpWriter().apply {
                                    u16(PtpConstants.PROP_EXPOSURE_TIME)
                                    u16(PtpConstants.TYPE_UINT32)
                                    u8(if (programMode == 1L) 1 else 0)
                                    u32(10L)
                                    u32(shutterVal)
                                    u8(PtpConstants.FORM_ENUM)
                                    u16(5)
                                    u32(10L)
                                    u32(10_000L)
                                    u32(300_000L)
                                    u32(0xFFFFFFFFL)
                                    u32(0xFFFFFFFDL)
                                }
                                PtpResult(PtpConstants.RC_OK, w.toByteArray())
                            }
                            PtpConstants.PROP_EXPOSURE_INDEX -> {
                                val w = PtpWriter().apply {
                                    u16(PtpConstants.PROP_EXPOSURE_INDEX)
                                    u16(PtpConstants.TYPE_UINT16)
                                    u8(1)
                                    u16(100)
                                    u16(800)
                                    u8(PtpConstants.FORM_ENUM)
                                    u16(3)
                                    u16(100)
                                    u16(800)
                                    u16(3200)
                                }
                                PtpResult(PtpConstants.RC_OK, w.toByteArray())
                            }
                            PtpConstants.PROP_COMPRESSION_SETTING -> {
                                val w = PtpWriter().apply {
                                    u16(PtpConstants.PROP_COMPRESSION_SETTING)
                                    u16(PtpConstants.TYPE_UINT8)
                                    u8(1)
                                    u8(4)
                                    u8(4)
                                    u8(PtpConstants.FORM_ENUM)
                                    u16(2)
                                    u8(2)
                                    u8(4)
                                }
                                PtpResult(PtpConstants.RC_OK, w.toByteArray())
                            }
                            else -> PtpResult(PtpConstants.RC_DEVICE_PROP_NOT_SUPPORTED)
                        }
                    }
                    PtpConstants.OC_SET_DEVICE_PROP_VALUE -> {
                        val prop = params.first().toInt() and 0xFFFF
                        val payload = requireNotNull(dataOut)
                        when (prop) {
                            PtpConstants.PROP_EXPOSURE_PROGRAM_MODE -> programMode = ptpU16(payload, 0).toLong()
                            PtpConstants.PROP_EXPOSURE_TIME -> shutterVal = ptpU32(payload, 0)
                        }
                        PtpResult(PtpConstants.RC_OK)
                    }
                    PtpConstants.OC_GET_STORAGE_IDS -> {
                        // Simulate unmounted slot 0x00010000 -> forces card-less SDRAM capture path!
                        val w = PtpWriter().apply {
                            u32(1)
                            u32(0x00010000L)
                        }
                        PtpResult(PtpConstants.RC_OK, w.toByteArray())
                    }
                    PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM -> {
                        pendingEvents += PtpEventRecord(
                            PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM,
                            PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE
                        )
                        PtpResult(PtpConstants.RC_OK)
                    }
                    PtpConstants.OC_NIKON_GET_EVENT -> {
                        val w = PtpWriter().apply {
                            u16(pendingEvents.size)
                            pendingEvents.forEach {
                                u16(it.code)
                                u32(it.param)
                            }
                        }
                        pendingEvents.clear()
                        PtpResult(PtpConstants.RC_OK, w.toByteArray())
                    }
                    PtpConstants.OC_GET_OBJECT_INFO -> {
                        val w = PtpWriter().apply {
                            u32(0x00010000L)
                            u16(PtpConstants.OFC_NEF)
                            u16(0)
                            u32(fakeNefBytes.size.toLong())
                            repeat(10) { u32(0) } // 40 bytes thumb/image/association metadata
                            ptpString("DSC_0001.NEF")
                        }
                        PtpResult(PtpConstants.RC_OK, w.toByteArray())
                    }
                    PtpConstants.OC_GET_OBJECT -> PtpResult(PtpConstants.RC_OK, fakeNefBytes)
                    else -> PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
                }
            }
        }

        val camera = DslrCamera()
        assertTrue(camera.openForTest(wire))
        assertEquals("Nikon Z 6", camera.cameraInfo?.name)
        assertEquals("8051521", camera.cameraInfo?.serialNumber)
        assertEquals(1L, hostMode)
        assertEquals(1L, programMode)
        assertEquals(30_000_000f, camera.hwExposureMaxUs, 1f)

        camera.setExposureTime(1_000_000f)
        assertEquals(10_000L, shutterVal)

        val tempDir = java.nio.file.Files.createTempDirectory("nikon-raw-test").toFile()
        try {
            val result = camera.captureStill(com.indigo.mobileobservatory.camera.DslrStillFormat.RAW, tempDir)
            val rawFile = requireNotNull(result.rawFile)
            assertEquals("nef", rawFile.extension)
            assertTrue(rawFile.readBytes().contentEquals(fakeNefBytes))
        } finally {
            tempDir.deleteRecursively()
        }

        camera.close()
        // Verify original U2 program mode (32849) and Host Mode=0 were restored on close!
        assertEquals(32849L, programMode)
        assertEquals(0L, hostMode)
    }

    @Test
    fun `D610 in Bulb exits Bulb before LiveView, avoids mirror cycle on setExposureTime, and applies deferred shutter on captureStill`() {
        var shutterVal = PtpConstants.SHUTTER_BULB
        var liveViewActive = false
        var startLvCount = 0
        var endLvCount = 0
        var capturedAtShutter = -1L
        val pendingEvents = ArrayList<PtpEventRecord>()
        val fakeJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()
        ) + ByteArray(32) { 0x22 } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

        val d610Info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 6,
            vendorExtensionVersion = 100,
            vendorExtensionDesc = "Nikon",
            functionalMode = 0,
            operations = listOf(
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_GET_STORAGE_IDS,
                PtpConstants.OC_GET_OBJECT_INFO,
                PtpConstants.OC_GET_OBJECT,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_GET_DEVICE_PROP_DESC,
                PtpConstants.OC_GET_DEVICE_PROP_VALUE,
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                PtpConstants.OC_NIKON_START_LIVE_VIEW,
                PtpConstants.OC_NIKON_END_LIVE_VIEW,
                PtpConstants.OC_NIKON_GET_LIVE_VIEW_IMAGE,
                PtpConstants.OC_NIKON_DEVICE_READY,
                PtpConstants.OC_NIKON_GET_EVENT,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM
            ),
            events = listOf(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM),
            properties = listOf(PtpConstants.PROP_EXPOSURE_TIME),
            captureFormats = listOf(PtpConstants.OFC_EXIF_JPEG),
            imageFormats = listOf(PtpConstants.OFC_EXIF_JPEG),
            manufacturer = "Nikon Corporation",
            model = "D610",
            deviceVersion = "V1.04",
            serialNumber = "9053323"
        )
        val deviceInfoBytes = PtpDeviceInfo.encode(d610Info)

        val wire = object : PtpWire {
            override fun transact(
                code: Int,
                params: LongArray,
                dataOut: ByteArray?
            ): PtpResult = when (code) {
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_NIKON_DEVICE_READY -> PtpResult(PtpConstants.RC_OK)
                PtpConstants.OC_GET_DEVICE_INFO -> PtpResult(PtpConstants.RC_OK, deviceInfoBytes)
                PtpConstants.OC_GET_STORAGE_IDS -> PtpResult(
                    PtpConstants.RC_OK,
                    PtpWriter().apply { u32(0) }.toByteArray()
                )
                PtpConstants.OC_GET_DEVICE_PROP_VALUE -> {
                    val w = PtpWriter().apply { u32(shutterVal) }
                    PtpResult(PtpConstants.RC_OK, w.toByteArray())
                }
                PtpConstants.OC_GET_DEVICE_PROP_DESC -> {
                    val enums = listOf(100L, 333L, 10_000L, 50_000L, 300_000L, PtpConstants.SHUTTER_BULB)
                    val w = PtpWriter().apply {
                        u16(PtpConstants.PROP_EXPOSURE_TIME)
                        u16(PtpConstants.TYPE_UINT32)
                        u8(1)
                        u32(333L)
                        u32(shutterVal)
                        u8(PtpConstants.FORM_ENUM)
                        u16(enums.size)
                        enums.forEach { u32(it) }
                    }
                    PtpResult(PtpConstants.RC_OK, w.toByteArray())
                }
                PtpConstants.OC_SET_DEVICE_PROP_VALUE -> {
                    // Simulate D610 rejecting 0x500D changes with 0x2019 (DeviceBusy) while mirror is up in Live View
                    if (liveViewActive) {
                        PtpResult(PtpConstants.RC_DEVICE_BUSY)
                    } else {
                        shutterVal = PtpReader(requireNotNull(dataOut)).u32()
                        PtpResult(PtpConstants.RC_OK)
                    }
                }
                PtpConstants.OC_NIKON_START_LIVE_VIEW -> {
                    // Simulate D610 rc=0xA004 prohibit=0x8000 if body is still in Bulb!
                    if (shutterVal == PtpConstants.SHUTTER_BULB) {
                        PtpResult(0xA004)
                    } else {
                        startLvCount++
                        liveViewActive = true
                        PtpResult(PtpConstants.RC_OK)
                    }
                }
                PtpConstants.OC_NIKON_END_LIVE_VIEW -> {
                    endLvCount++
                    liveViewActive = false
                    PtpResult(PtpConstants.RC_OK)
                }
                PtpConstants.OC_NIKON_GET_LIVE_VIEW_IMAGE -> {
                    val lvPayload = ByteArray(384) + fakeJpeg
                    PtpResult(PtpConstants.RC_OK, lvPayload)
                }
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM -> {
                    capturedAtShutter = shutterVal
                    pendingEvents += PtpEventRecord(
                        PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM,
                        PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE
                    )
                    PtpResult(PtpConstants.RC_OK)
                }
                PtpConstants.OC_NIKON_GET_EVENT -> {
                    val w = PtpWriter().apply {
                        u16(pendingEvents.size)
                        pendingEvents.forEach {
                            u16(it.code)
                            u32(it.param)
                        }
                    }
                    pendingEvents.clear()
                    PtpResult(PtpConstants.RC_OK, w.toByteArray())
                }
                PtpConstants.OC_GET_OBJECT_INFO -> {
                    val w = PtpWriter().apply {
                        u32(0x00010000L)
                        u16(PtpConstants.OFC_EXIF_JPEG)
                        u16(0)
                        u32(fakeJpeg.size.toLong())
                        repeat(10) { u32(0) }
                        ptpString("DSC_0002.JPG")
                    }
                    PtpResult(PtpConstants.RC_OK, w.toByteArray())
                }
                PtpConstants.OC_GET_OBJECT -> PtpResult(PtpConstants.RC_OK, fakeJpeg)
                else -> PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
            }
        }

        val camera = DslrCamera()
        assertTrue(camera.openForTest(wire))
        assertTrue(camera.bulbSupported)
        assertEquals(
            com.indigo.mobileobservatory.camera.ExposureLimits.BULB_MAX_US,
            com.indigo.mobileobservatory.camera.ExposureLimits.uiMaxUs(camera, longExposure = true),
            1f
        )

        // Start Live View even though D610 started in Bulb (0xFFFFFFFF): must auto-exit Bulb and start LV!
        camera.startCapture(object : com.indigo.mobileobservatory.camera.FrameCallback {
            override fun onFrame(frame: com.indigo.mobileobservatory.camera.FrameData) = Unit
        })
        val deadline = System.currentTimeMillis() + 2_000L
        while (!liveViewActive && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertTrue("Live View must start cleanly even when D610 dial was in Bulb", liveViewActive)
        assertEquals(1, startLvCount)
        assertEquals(0, endLvCount)

        // Change exposure to 5 s (50,000 in 0.1ms units) while Live View is active:
        // must NOT stop/restart Live View (zero mirror actuation!), and must remember 5s for still capture!
        camera.setExposureTime(5_000_000f)
        assertEquals(5_000_000f, camera.currentExposureUs, 1f)
        assertEquals(1, startLvCount)
        assertEquals(0, endLvCount)

        val tempDir = java.nio.file.Files.createTempDirectory("nikon-d610-exp").toFile()
        try {
            val res = camera.captureStill(com.indigo.mobileobservatory.camera.DslrStillFormat.JPEG, tempDir)
            assertTrue(res.jpegFile?.isFile == true)
            assertEquals("Deferred 5s shutter must be applied before InitiateCapture", 50_000L, capturedAtShutter)
        } finally {
            tempDir.deleteRecursively()
            camera.close()
        }
    }

    @Test
    fun `24MB NEF readContainer streams strictly in 16KiB offset-0 chunks and getObject retries slow SD card 0x2019`() {
        val payloadSize = 23_571_310 // 23,571,322 total container bytes (matches live D610 14-bit NEF)
        val header = PtpWriter().apply {
            u32((PtpConstants.HEADER_SIZE + payloadSize).toLong())
            u16(PtpConstants.CONTAINER_DATA)
            u16(PtpConstants.OC_GET_OBJECT)
            u32(2061L)
        }.toByteArray()

        var streamPos = 0
        val totalLen = header.size + payloadSize
        val reader = PtpPacketContainerReader(maxPacketSize = 512) { buf, offset, length, _ ->
            // Enforce Android usbfs invariant: offset must always be 0 and length <= 16384!
            assertEquals("bulkTransfer offset must be 0 to avoid 24MB JNI array pin", 0, offset)
            assertTrue("bulkTransfer length ($length) must be <= 16384", length <= 16_384)
            val rem = totalLen - streamPos
            val n = minOf(length, rem)
            for (i in 0 until n) {
                val pos = streamPos + i
                buf[offset + i] = if (pos < header.size) header[pos] else ((pos * 31) and 0xFF).toByte()
            }
            streamPos += n
            n
        }

        val container = reader.readContainer(timeoutMs = 60_000, operation = "0x1009 tx=2061")
        assertEquals(payloadSize, container.payload.size)
        assertEquals(((header.size + 12345) * 31 and 0xFF).toByte(), container.payload[12345])

        // Also verify PtpSession.getObject retries 0x2019 (RC_DEVICE_BUSY) while slow SD card finishes flushing
        var getObjAttempts = 0
        val session = PtpSession(object : PtpWire {
            override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult {
                if (code == PtpConstants.OC_GET_OBJECT) {
                    getObjAttempts++
                    return if (getObjAttempts < 3) {
                        PtpResult(PtpConstants.RC_DEVICE_BUSY)
                    } else {
                        PtpResult(PtpConstants.RC_OK, byteArrayOf(1, 2, 3, 4))
                    }
                }
                return PtpResult(PtpConstants.RC_OK)
            }
        })
        val obj = session.getObject(0x29100001L)
        assertEquals(3, getObjAttempts)
        assertEquals(4, obj.size)
    }

    @Test
    fun `ZWO SDRAM capture bypasses mounted SD card, handles D610 0x3800 NEF quirk, 2-stage RAW+JPEG, and 0x920C Bulb`() {
        var stuckInBulb = true
        var sdramFlushCount = 0
        var cardHandlesScanned = 0
        var recordingMedia = 0L // Card initially
        var compression = 2L
        var shutterVal = 100L // 10 ms (0.1ms units), max timed in this mock = 1000L (100 ms) so 200 ms triggers Bulb fast!
        var last9207Media = -1L
        var mirrorSettleBusyRemaining = 2 // First 2 attempts return 0x2019 (mirror dropping after EndLiveView)!
        var terminate920cCalled = 0
        val pendingEvents = ArrayDeque<PtpEventRecord>()
        var emitSecondRawAfterFirstRead = false

        val jpegBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte()
        ) + ByteArray(40) { 0x33 } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        // Real Nikon D610 .NEF starts with big-endian TIFF magic 4D 4D 00 2A
        val nefBytes = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A) + ByteArray(80) { 0x77 }

        val d610FullInfo = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 6,
            vendorExtensionVersion = 100,
            vendorExtensionDesc = "microsoft.com: 1.0",
            functionalMode = 0,
            operations = listOf(
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_GET_STORAGE_IDS,
                PtpConstants.OC_GET_OBJECT_HANDLES,
                PtpConstants.OC_GET_OBJECT_INFO,
                PtpConstants.OC_GET_OBJECT,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_GET_DEVICE_PROP_DESC,
                PtpConstants.OC_GET_DEVICE_PROP_VALUE,
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM,
                PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE,
                PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM,
                PtpConstants.OC_NIKON_GET_EVENT,
                PtpConstants.OC_NIKON_DEVICE_READY,
                PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
                PtpConstants.OC_NIKON_END_MOVIE_REC, // 0x920A must NOT be called for Bulb termination!
                PtpConstants.OC_NIKON_TERMINATE_CAPTURE // 0x920C
            ),
            events = listOf(PtpConstants.EVENT_OBJECT_ADDED, PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM),
            properties = listOf(
                PtpConstants.PROP_COMPRESSION_SETTING,
                PtpConstants.PROP_EXPOSURE_TIME
            ),
            captureFormats = listOf(PtpConstants.OFC_EXIF_JPEG),
            imageFormats = listOf(PtpConstants.OFC_EXIF_JPEG, PtpConstants.OFC_NEF),
            manufacturer = "Nikon Corporation",
            model = "D610",
            deviceVersion = "V1.04",
            serialNumber = "90533230000000000000000000000000"
        )

        val wire = object : PtpWire {
            override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult = when (code) {
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE,
                PtpConstants.OC_DELETE_OBJECT -> PtpResult(PtpConstants.RC_OK)
                PtpConstants.OC_GET_DEVICE_INFO -> PtpResult(PtpConstants.RC_OK, PtpDeviceInfo.encode(d610FullInfo))
                PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES -> PtpResult(
                    PtpConstants.RC_OK,
                    PtpWriter().apply { u16Array(listOf(PtpConstants.PROP_NIKON_RECORDING_MEDIA)) }.toByteArray()
                )
                PtpConstants.OC_NIKON_DEVICE_READY ->
                    if (stuckInBulb) PtpResult(PtpConstants.RC_NIKON_BULB_RELEASE_BUSY)
                    else PtpResult(PtpConstants.RC_OK)
                PtpConstants.OC_NIKON_END_MOVIE_REC ->
                    // Real D610 behavior verified on hardware: 0x920A with 2 params returns 0x2006!
                    if (params.isEmpty()) PtpResult(PtpConstants.RC_NIKON_NOT_LIVE_VIEW)
                    else PtpResult(PtpConstants.RC_PARAMETER_NOT_SUPPORTED)
                PtpConstants.OC_NIKON_TERMINATE_CAPTURE -> {
                    assertEquals("0x920C TerminateCapture requires 2 params (0, 0)", 2, params.size)
                    terminate920cCalled++
                    if (!stuckInBulb) {
                        // Ending an active Bulb capture produces SDRAM NEF handle
                        pendingEvents.addLast(PtpEventRecord(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM, 0x0B000099L))
                    }
                    stuckInBulb = false
                    PtpResult(PtpConstants.RC_OK)
                }
                PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM -> {
                    // Real D610 behavior: 0 params -> 0x2006, 1 param (0) -> 0x2001
                    if (params.size != 1) PtpResult(PtpConstants.RC_PARAMETER_NOT_SUPPORTED)
                    else {
                        sdramFlushCount++
                        PtpResult(PtpConstants.RC_OK)
                    }
                }
                PtpConstants.OC_GET_STORAGE_IDS -> PtpResult(
                    PtpConstants.RC_OK,
                    // Mounted Slot 1 SD card IS present (0x00010001), Slot 2 empty (0x00020000)
                    PtpWriter().apply {
                        u32(2)
                        u32(0x00010001L)
                        u32(0x00020000L)
                    }.toByteArray()
                )
                PtpConstants.OC_GET_OBJECT_HANDLES -> {
                    cardHandlesScanned++
                    PtpResult(PtpConstants.RC_OK, PtpWriter().apply { u32(0) }.toByteArray())
                }
                PtpConstants.OC_GET_DEVICE_PROP_DESC -> when (params.first().toInt() and 0xFFFF) {
                    PtpConstants.PROP_COMPRESSION_SETTING -> PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply {
                            u16(PtpConstants.PROP_COMPRESSION_SETTING)
                            u16(PtpConstants.TYPE_UINT8)
                            u8(1)
                            u8(2)
                            u8(compression.toInt())
                            u8(PtpConstants.FORM_ENUM)
                            u16(3)
                            u8(2)
                            u8(4)
                            u8(7)
                        }.toByteArray()
                    )
                    PtpConstants.PROP_NIKON_RECORDING_MEDIA -> PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply {
                            u16(PtpConstants.PROP_NIKON_RECORDING_MEDIA)
                            u16(PtpConstants.TYPE_UINT8)
                            u8(1)
                            u8(0)
                            u8(recordingMedia.toInt())
                            u8(PtpConstants.FORM_RANGE)
                            u8(0)
                            u8(2)
                            u8(1)
                        }.toByteArray()
                    )
                    PtpConstants.PROP_EXPOSURE_TIME -> PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply {
                            u16(PtpConstants.PROP_EXPOSURE_TIME)
                            u16(PtpConstants.TYPE_UINT32)
                            u8(1)
                            u32(100L)
                            u32(shutterVal)
                            u8(PtpConstants.FORM_ENUM)
                            u16(3)
                            u32(100L)
                            u32(1_000L) // 100 ms max timed in mock
                            u32(PtpConstants.SHUTTER_BULB)
                        }.toByteArray()
                    )
                    else -> PtpResult(PtpConstants.RC_DEVICE_PROP_NOT_SUPPORTED)
                }
                PtpConstants.OC_GET_DEVICE_PROP_VALUE -> when (params.first().toInt() and 0xFFFF) {
                    PtpConstants.PROP_EXPOSURE_TIME -> PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply { u32(shutterVal) }.toByteArray()
                    )
                    else -> PtpResult(PtpConstants.RC_DEVICE_PROP_NOT_SUPPORTED)
                }
                PtpConstants.OC_SET_DEVICE_PROP_VALUE -> {
                    val prop = params.first().toInt() and 0xFFFF
                    val d = requireNotNull(dataOut)
                    when (prop) {
                        PtpConstants.PROP_COMPRESSION_SETTING -> compression = ptpU8(d, 0).toLong()
                        PtpConstants.PROP_NIKON_RECORDING_MEDIA -> recordingMedia = ptpU8(d, 0).toLong()
                        PtpConstants.PROP_EXPOSURE_TIME -> shutterVal = ptpU32(d, 0)
                    }
                    PtpResult(PtpConstants.RC_OK)
                }
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA -> {
                    assertEquals(0xFFFFFFFFL, params[0])
                    last9207Media = params[1]
                    // Simulate D610 ~180 ms post-LiveView reflex mirror settle returning 0x2019 on attempt #1
                    // before firing shutter cleanly with 0x2001 on attempt #2!
                    if (mirrorSettleBusyRemaining > 0) {
                        mirrorSettleBusyRemaining--
                        PtpResult(PtpConstants.RC_DEVICE_BUSY)
                    } else {
                        if (shutterVal != PtpConstants.SHUTTER_BULB) {
                            when (compression) {
                                4L -> pendingEvents.addLast(
                                    PtpEventRecord(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM, 0x0B000007L)
                                )
                                7L -> {
                                    // Real D610 RAW+JPEG in SDRAM: emits JPEG first, emits NEF ONLY after JPEG is read!
                                    pendingEvents.addLast(
                                        PtpEventRecord(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM, 0x2F000008L)
                                    )
                                    emitSecondRawAfterFirstRead = true
                                }
                                else -> pendingEvents.addLast(
                                    PtpEventRecord(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM, 0x2B000005L)
                                )
                            }
                        }
                        PtpResult(PtpConstants.RC_OK)
                    }
                }
                PtpConstants.OC_NIKON_GET_EVENT -> {
                    val out = PtpWriter().apply {
                        u16(pendingEvents.size)
                        while (pendingEvents.isNotEmpty()) {
                            val ev = pendingEvents.removeFirst()
                            u16(ev.code)
                            u32(ev.param)
                        }
                    }.toByteArray()
                    PtpResult(PtpConstants.RC_OK, out)
                }
                PtpConstants.OC_GET_OBJECT_INFO -> {
                    val h = params.first()
                    val isJpgHandle = (h == 0x2B000005L || h == 0x2F000008L)
                    // Reproduce real D610 SDRAM quirk: NEF handle reports fmt=0x3800 (OFC_JFIF) with fname='DSC_0000.NEF'!
                    val fmt = if (isJpgHandle) PtpConstants.OFC_EXIF_JPEG else PtpConstants.OFC_JFIF
                    val fname = if (isJpgHandle) "DSC_0000.JPG" else "DSC_0000.NEF"
                    val sz = if (isJpgHandle) jpegBytes.size else nefBytes.size
                    PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply {
                            u32(0x00010000L)
                            u16(fmt)
                            u16(0)
                            u32(sz.toLong())
                            repeat(10) { u32(0) }
                            ptpString(fname)
                        }.toByteArray()
                    )
                }
                PtpConstants.OC_GET_OBJECT -> {
                    val h = params.first()
                    if (h == 0x2F000008L && emitSecondRawAfterFirstRead) {
                        emitSecondRawAfterFirstRead = false
                        pendingEvents.addLast(
                            PtpEventRecord(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM, 0x0F000008L)
                        )
                    }
                    val bytes = if (h == 0x2B000005L || h == 0x2F000008L) jpegBytes else nefBytes
                    PtpResult(PtpConstants.RC_OK, bytes)
                }
                else -> PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
            }
        }

        val camera = DslrCamera()
        assertTrue(camera.openForTest(wire))
        assertFalse("Startup recovery must clear stuck Bulb 0xA200 via 0x920C", stuckInBulb)
        assertTrue("Startup recovery must flush unread SDRAM via 0x90C3(0)", sdramFlushCount >= 1)

        val tempDir = java.nio.file.Files.createTempDirectory("nikon-zwo-sdram").toFile()
        try {
            // 1) RAW capture MUST retry across post-LiveView mirror-settle 0x2019, use SDRAM (media=1) even though SD card
            // 0x00010001 is mounted, and never scan card handles!
            val rawRes = camera.captureStill(com.indigo.mobileobservatory.camera.DslrStillFormat.RAW, tempDir)
            assertEquals("0x9207 must retry until mirror settles and returns 0x2001", 0, mirrorSettleBusyRemaining)
            assertEquals(1L, last9207Media)
            assertEquals("ZWO SDRAM mode must never scan slow SD card handles", 0, cardHandlesScanned)
            assertTrue(requireNotNull(rawRes.rawFile).readBytes().contentEquals(nefBytes))
            assertEquals("RecordingMedia 0xD10B must restore to 0 (Card) after capture", 0L, recordingMedia)

            // 2) Sequential 2-stage SDRAM RAW+JPEG (handle 2 arrives only after handle 1 is read!)
            val bothRes = camera.captureStill(com.indigo.mobileobservatory.camera.DslrStillFormat.JPEG_PLUS_RAW, tempDir)
            assertTrue(requireNotNull(bothRes.jpegFile).readBytes().contentEquals(jpegBytes))
            assertTrue(requireNotNull(bothRes.rawFile).readBytes().contentEquals(nefBytes))

            // 3) Bulb capture (> 100ms mock hwMax -> 180ms Bulb) terminates via 0x920C(0, 0) and restores timed shutter
            val prev920c = terminate920cCalled
            camera.setExposureTime(180_000f)
            val bulbRes = camera.captureStill(com.indigo.mobileobservatory.camera.DslrStillFormat.RAW, tempDir)
            assertTrue(bulbRes.bulb)
            assertEquals(prev920c + 1, terminate920cCalled)
            assertTrue(requireNotNull(bulbRes.rawFile).readBytes().contentEquals(nefBytes))
            assertTrue("Timed shutter must be restored after Bulb capture", PtpExposureTime.isTimedValue(shutterVal))
        } finally {
            tempDir.deleteRecursively()
            camera.close()
        }
    }

    @Test
    fun `Legacy Nikon D5000 0-param 0x90C0 SDRAM capture recovers from 0xA002 OutOfFocus by switching 0xD161 to MF`() {
        var afMode = 3L // AF-A
        val pendingEvents = ArrayDeque<PtpEventRecord>()
        val jpegBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()
        ) + ByteArray(32) { 0x44 } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

        val d5000Info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 10,
            vendorExtensionVersion = 100,
            vendorExtensionDesc = "Nikon",
            functionalMode = 0,
            operations = listOf(
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_GET_OBJECT_INFO,
                PtpConstants.OC_GET_OBJECT,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_GET_DEVICE_PROP_DESC,
                PtpConstants.OC_GET_DEVICE_PROP_VALUE,
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM,
                PtpConstants.OC_NIKON_GET_EVENT,
                PtpConstants.OC_NIKON_DEVICE_READY,
                PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES
            ),
            events = listOf(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM),
            properties = listOf(PtpConstants.PROP_EXPOSURE_TIME),
            captureFormats = listOf(PtpConstants.OFC_EXIF_JPEG),
            imageFormats = listOf(PtpConstants.OFC_EXIF_JPEG),
            manufacturer = "Nikon Corporation",
            model = "D5000",
            deviceVersion = "V1.00",
            serialNumber = "5000123"
        )

        val wire = object : PtpWire {
            override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult = when (code) {
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_NIKON_DEVICE_READY,
                PtpConstants.OC_DELETE_OBJECT -> PtpResult(PtpConstants.RC_OK)
                PtpConstants.OC_GET_DEVICE_INFO -> PtpResult(PtpConstants.RC_OK, PtpDeviceInfo.encode(d5000Info))
                PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES -> PtpResult(
                    PtpConstants.RC_OK,
                    PtpWriter().apply { u16Array(listOf(PtpConstants.PROP_NIKON_AF_MODE)) }.toByteArray()
                )
                PtpConstants.OC_GET_DEVICE_PROP_DESC -> when (params.first().toInt() and 0xFFFF) {
                    PtpConstants.PROP_EXPOSURE_TIME -> PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply {
                            u16(PtpConstants.PROP_EXPOSURE_TIME)
                            u16(PtpConstants.TYPE_UINT32)
                            u8(1)
                            u32(100L)
                            u32(100L)
                            u8(PtpConstants.FORM_ENUM)
                            u16(1)
                            u32(100L)
                        }.toByteArray()
                    )
                    PtpConstants.PROP_NIKON_AF_MODE -> PtpResult(
                        PtpConstants.RC_OK,
                        PtpWriter().apply {
                            u16(PtpConstants.PROP_NIKON_AF_MODE)
                            u16(PtpConstants.TYPE_UINT8)
                            u8(1)
                            u8(3)
                            u8(afMode.toInt())
                            u8(PtpConstants.FORM_RANGE)
                            u8(0)
                            u8(4)
                            u8(1)
                        }.toByteArray()
                    )
                    else -> PtpResult(PtpConstants.RC_DEVICE_PROP_NOT_SUPPORTED)
                }
                PtpConstants.OC_SET_DEVICE_PROP_VALUE -> {
                    if ((params.first().toInt() and 0xFFFF) == PtpConstants.PROP_NIKON_AF_MODE) {
                        afMode = ptpU8(requireNotNull(dataOut), 0).toLong()
                    }
                    PtpResult(PtpConstants.RC_OK)
                }
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM -> {
                    // Legacy D5000 requires 0 params on 0x90C0, and fails with 0xA002 unless 0xD161 == 4 (MF)
                    if (params.isNotEmpty()) {
                        PtpResult(PtpConstants.RC_PARAMETER_NOT_SUPPORTED)
                    } else if (afMode != PtpConstants.NIKON_AF_MODE_MANUAL) {
                        PtpResult(PtpConstants.RC_NIKON_OUT_OF_FOCUS)
                    } else {
                        pendingEvents.addLast(
                            PtpEventRecord(
                                PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM,
                                PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE
                            )
                        )
                        PtpResult(PtpConstants.RC_OK)
                    }
                }
                PtpConstants.OC_NIKON_GET_EVENT -> {
                    val out = PtpWriter().apply {
                        u16(pendingEvents.size)
                        while (pendingEvents.isNotEmpty()) {
                            val ev = pendingEvents.removeFirst()
                            u16(ev.code)
                            u32(ev.param)
                        }
                    }.toByteArray()
                    PtpResult(PtpConstants.RC_OK, out)
                }
                PtpConstants.OC_GET_OBJECT_INFO -> PtpResult(
                    PtpConstants.RC_OK,
                    PtpWriter().apply {
                        u32(0x00010000L)
                        u16(PtpConstants.OFC_EXIF_JPEG)
                        u16(0)
                        u32(jpegBytes.size.toLong())
                        repeat(10) { u32(0) }
                        ptpString("DSC_0001.JPG")
                    }.toByteArray()
                )
                PtpConstants.OC_GET_OBJECT -> PtpResult(PtpConstants.RC_OK, jpegBytes)
                else -> PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
            }
        }

        val camera = DslrCamera()
        assertTrue(camera.openForTest(wire))
        val tempDir = java.nio.file.Files.createTempDirectory("nikon-d5000-mf").toFile()
        try {
            val res = camera.captureStill(com.indigo.mobileobservatory.camera.DslrStillFormat.JPEG, tempDir)
            assertTrue(requireNotNull(res.jpegFile).readBytes().contentEquals(jpegBytes))
            assertEquals("Original AF mode must be restored after capture", 3L, afMode)
        } finally {
            tempDir.deleteRecursively()
            camera.close()
        }
    }

    @Test
    fun `captureStill emits Integrating at shutter open and ReadingOut at readout, and JPEG_PLUS_RAW extracts embedded preview if body is RAW-locked`() {
        val embeddedJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()
        ) + ByteArray(32) { 0x55 } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        // Big-endian TIFF RAW header embedding a full-size JPEG preview stream
        val rawWithEmbeddedJpeg = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08) +
            ByteArray(24) { 0x11 } + embeddedJpeg

        val pendingEvents = ArrayDeque<PtpEventRecord>()
        val info = PtpDeviceInfo(
            standardVersion = 100,
            vendorExtensionId = 6,
            vendorExtensionVersion = 100,
            vendorExtensionDesc = "microsoft.com: 1.0",
            functionalMode = 0,
            operations = listOf(
                PtpConstants.OC_GET_DEVICE_INFO,
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_GET_OBJECT_INFO,
                PtpConstants.OC_GET_OBJECT,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_GET_DEVICE_PROP_DESC,
                PtpConstants.OC_GET_DEVICE_PROP_VALUE,
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                PtpConstants.OC_NIKON_GET_EVENT,
                PtpConstants.OC_NIKON_DEVICE_READY,
                PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM,
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
                PtpConstants.OC_NIKON_TERMINATE_CAPTURE
            ),
            events = listOf(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM),
            properties = listOf(PtpConstants.PROP_EXPOSURE_TIME),
            captureFormats = listOf(PtpConstants.OFC_NEF),
            imageFormats = listOf(PtpConstants.OFC_NEF),
            manufacturer = "Nikon Corporation",
            model = "Z 6",
            deviceVersion = "V3.80",
            serialNumber = "8051521"
        )

        val wire = object : PtpWire {
            override fun transact(code: Int, params: LongArray, dataOut: ByteArray?): PtpResult = when (code) {
                PtpConstants.OC_OPEN_SESSION,
                PtpConstants.OC_CLOSE_SESSION,
                PtpConstants.OC_DELETE_OBJECT,
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM,
                PtpConstants.OC_NIKON_DEVICE_READY -> PtpResult(PtpConstants.RC_OK)
                PtpConstants.OC_GET_DEVICE_INFO -> PtpResult(PtpConstants.RC_OK, PtpDeviceInfo.encode(info))
                PtpConstants.OC_GET_DEVICE_PROP_DESC -> PtpResult(
                    PtpConstants.RC_OK,
                    PtpWriter().apply {
                        u16(PtpConstants.PROP_EXPOSURE_TIME)
                        u16(PtpConstants.TYPE_UINT32)
                        u8(1)
                        u32(300_000L)
                        u32(300_000L) // 30.0 s in 0.1ms units
                        u8(PtpConstants.FORM_ENUM)
                        u16(3)
                        u32(10_000L) // 1s
                        u32(300_000L) // 30s
                        u32(PtpConstants.SHUTTER_BULB)
                    }.toByteArray()
                )
                PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA -> {
                    pendingEvents.addLast(PtpEventRecord(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM, 0x2B000001L))
                    PtpResult(PtpConstants.RC_OK)
                }
                PtpConstants.OC_NIKON_GET_EVENT -> {
                    val out = PtpWriter().apply {
                        u16(pendingEvents.size)
                        while (pendingEvents.isNotEmpty()) {
                            val ev = pendingEvents.removeFirst()
                            u16(ev.code)
                            u32(ev.param)
                        }
                    }.toByteArray()
                    PtpResult(PtpConstants.RC_OK, out)
                }
                PtpConstants.OC_GET_OBJECT_INFO -> PtpResult(
                    PtpConstants.RC_OK,
                    PtpWriter().apply {
                        u32(0x00010000L)
                        u16(PtpConstants.OFC_NEF)
                        u16(0)
                        u32(rawWithEmbeddedJpeg.size.toLong())
                        repeat(10) { u32(0) }
                        ptpString("DSC_0001.NEF")
                    }.toByteArray()
                )
                PtpConstants.OC_GET_OBJECT -> PtpResult(PtpConstants.RC_OK, rawWithEmbeddedJpeg)
                else -> PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
            }
        }

        val camera = DslrCamera()
        assertTrue(camera.openForTest(wire))
        camera.setExposureTime(30_000_000f)
        val phases = mutableListOf<com.indigo.mobileobservatory.camera.DslrExposurePhase>()
        val tempDir = java.nio.file.Files.createTempDirectory("nikon-z6-phase").toFile()
        try {
            val res = camera.captureStill(
                com.indigo.mobileobservatory.camera.DslrStillFormat.JPEG_PLUS_RAW,
                tempDir
            ) { phase -> phases += phase }
            assertEquals("Must emit Integrating followed by ReadingOut", 2, phases.size)
            val integrating = phases[0] as com.indigo.mobileobservatory.camera.DslrExposurePhase.Integrating
            assertEquals(30_000L, integrating.durationMs)
            assertTrue(integrating.startedAtMonotonicMs > 0L)
            assertEquals(com.indigo.mobileobservatory.camera.DslrExposurePhase.ReadingOut, phases[1])
            assertTrue("RAW file must be saved", res.rawFile?.isFile == true)
            assertTrue(
                "Embedded preview JPEG must be extracted when RAW-locked body returns only NEF",
                requireNotNull(res.jpegFile).readBytes().contentEquals(embeddedJpeg)
            )
        } finally {
            tempDir.deleteRecursively()
            camera.close()
        }
    }
}

