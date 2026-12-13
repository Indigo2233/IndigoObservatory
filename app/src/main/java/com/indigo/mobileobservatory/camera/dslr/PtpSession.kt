package com.indigo.mobileobservatory.camera.dslr

data class PtpResult(
    val responseCode: Int,
    val data: ByteArray = ByteArray(0)
) {
    val ok: Boolean get() = responseCode == PtpConstants.RC_OK

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PtpResult) return false
        return responseCode == other.responseCode && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * responseCode + data.contentHashCode()
}

interface PtpWire {
    fun beginSession() = Unit

    fun transact(code: Int, params: LongArray = longArrayOf(), dataOut: ByteArray? = null): PtpResult

    fun transact(
        code: Int,
        params: LongArray = longArrayOf(),
        dataOut: ByteArray? = null,
        timeoutMs: Int
    ): PtpResult = transact(code, params, dataOut)
}

class PtpException(message: String, val responseCode: Int? = null) : RuntimeException(message)

class PtpSession(
    private val wire: PtpWire,
    private val sessionId: Long = 1L
) {
    var deviceInfo: PtpDeviceInfo? = null
        private set
    var isSessionOpen: Boolean = false
        private set

    fun open(): PtpDeviceInfo {
        wire.beginSession()
        var opened = wire.transact(PtpConstants.OC_OPEN_SESSION, longArrayOf(sessionId))
        if (opened.responseCode == PtpConstants.RC_SESSION_ALREADY_OPEN ||
            opened.responseCode == PtpConstants.RC_INVALID_TRANSACTION_ID
        ) {
            // Android's system MTP service or an interrupted previous connection left a stale
            // PTP session open at an arbitrary TransactionID. Close it and reopen at tx=0 so
            // subsequent commands do not fail with 0x2004 (InvalidTransactionID).
            runCatching { wire.transact(PtpConstants.OC_CLOSE_SESSION) }
            wire.beginSession()
            val reopened = wire.transact(PtpConstants.OC_OPEN_SESSION, longArrayOf(sessionId))
            if (reopened.ok || reopened.responseCode == PtpConstants.RC_SESSION_ALREADY_OPEN) {
                opened = reopened
            }
        }
        if (!opened.ok && opened.responseCode != PtpConstants.RC_SESSION_ALREADY_OPEN) {
            throw PtpException(
                "OpenSession failed: 0x${opened.responseCode.toString(16)}",
                opened.responseCode
            )
        }
        isSessionOpen = true
        var infoResult = wire.transact(PtpConstants.OC_GET_DEVICE_INFO)
        if (infoResult.responseCode == PtpConstants.RC_INVALID_TRANSACTION_ID) {
            runCatching { wire.transact(PtpConstants.OC_CLOSE_SESSION) }
            wire.beginSession()
            val reopened = wire.transact(PtpConstants.OC_OPEN_SESSION, longArrayOf(sessionId))
            if (reopened.ok) {
                infoResult = wire.transact(PtpConstants.OC_GET_DEVICE_INFO)
            }
        }
        if (!infoResult.ok) {
            close()
            throw PtpException(
                "GetDeviceInfo failed: 0x${infoResult.responseCode.toString(16)}",
                infoResult.responseCode
            )
        }
        return try {
            PtpDeviceInfo.parse(infoResult.data).also { deviceInfo = it }
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    fun close() {
        runCatching { wire.transact(PtpConstants.OC_CLOSE_SESSION) }
        deviceInfo = null
        isSessionOpen = false
    }

    fun getPropertyDesc(propertyCode: Int): PtpPropertyDesc {
        val result = wire.transact(
            PtpConstants.OC_GET_DEVICE_PROP_DESC,
            longArrayOf(propertyCode.toLong() and 0xFFFF)
        )
        if (!result.ok) {
            throw PtpException(
                "GetDevicePropDesc 0x${propertyCode.toString(16)} failed: 0x${result.responseCode.toString(16)}",
                result.responseCode
            )
        }
        return PtpPropertyDesc.parse(result.data)
    }

    fun getPropertyValue(propertyCode: Int): PtpResult {
        return requireOk(
            wire.transact(
                PtpConstants.OC_GET_DEVICE_PROP_VALUE,
                longArrayOf(propertyCode.toLong() and 0xFFFF)
            ),
            "GetDevicePropValue 0x${propertyCode.toString(16)}"
        )
    }

    fun setPropertyValue(propertyCode: Int, dataType: Int, value: Long): PtpResult {
        return requireOk(
            wire.transact(
                PtpConstants.OC_SET_DEVICE_PROP_VALUE,
                longArrayOf(propertyCode.toLong() and 0xFFFF),
                PtpPropertyDesc.encodeValue(dataType, value)
            ),
            "SetDevicePropValue 0x${propertyCode.toString(16)}"
        )
    }

    fun operation(
        code: Int,
        params: LongArray = longArrayOf(),
        dataOut: ByteArray? = null,
        timeoutMs: Int? = null
    ): PtpResult =
        if (timeoutMs != null) wire.transact(code, params, dataOut, timeoutMs)
        else wire.transact(code, params, dataOut)

    fun nikonVendorProperties(): Set<Int> {
        val info = deviceInfo
        if (info != null && !info.hasOperation(PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES)) {
            return emptySet()
        }
        val result = runCatching {
            wire.transact(PtpConstants.OC_NIKON_GET_VENDOR_PROP_CODES)
        }.getOrNull() ?: return emptySet()
        if (!result.ok || result.data.size < 4) return emptySet()
        return runCatching { PtpReader(result.data).u16Array().toSet() }.getOrDefault(emptySet())
    }

    fun nikonEvents(): List<PtpEventRecord> {
        val info = deviceInfo
        if (info != null && !info.hasOperation(PtpConstants.OC_NIKON_GET_EVENT)) {
            return emptyList()
        }
        val result = runCatching {
            wire.transact(PtpConstants.OC_NIKON_GET_EVENT)
        }.getOrNull() ?: return emptyList()
        if (!result.ok || result.data.size < 2) return emptyList()
        return runCatching {
            val reader = PtpReader(result.data)
            val count = reader.u16()
            val records = ArrayList<PtpEventRecord>(count)
            repeat(count) {
                if (reader.remaining() >= 6) {
                    records += PtpEventRecord(code = reader.u16(), param = reader.u32())
                }
            }
            records
        }.getOrDefault(emptyList())
    }

    fun nikonDeviceReady(): Int {
        val info = deviceInfo
        if (info != null && !info.hasOperation(PtpConstants.OC_NIKON_DEVICE_READY)) {
            return PtpConstants.RC_OK
        }
        return runCatching {
            wire.transact(PtpConstants.OC_NIKON_DEVICE_READY).responseCode
        }.getOrDefault(PtpConstants.RC_GENERAL_ERROR)
    }

    fun waitForNikonReady(
        maxWaitMs: Long = 1_500L,
        pollIntervalMs: Long = 60L,
        allowBulbBusy: Boolean = false
    ): Boolean {
        val info = deviceInfo
        if (info != null && !info.hasOperation(PtpConstants.OC_NIKON_DEVICE_READY)) {
            Thread.sleep(200L.coerceAtMost(maxWaitMs))
            return true
        }
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val res = try {
                wire.transact(PtpConstants.OC_NIKON_DEVICE_READY)
            } catch (_: java.io.IOException) {
                return false
            } catch (_: Throwable) {
                null
            }
            if (res != null) {
                if (res.ok) return true
                val busy = res.responseCode == PtpConstants.RC_DEVICE_BUSY ||
                    (allowBulbBusy && res.responseCode == PtpConstants.RC_NIKON_BULB_RELEASE_BUSY)
                if (!busy) return false
            }
            Thread.sleep(pollIntervalMs)
        }
        return false
    }

    /**
     * Flushes any unread images from Nikon camera SDRAM (`0x90C3` takes 1 param `0L` on D610/Z6/D850,
     * or 0 params on legacy D200/D90). Prevents `0x2019`/`0xA008` (`BufferNotAvailable`) and
     * `0xD1A4=0x1000` (`ImageInSDRAM` LiveView prohibit) after interrupted sessions.
     */
    fun flushNikonSdram(): Boolean {
        val info = deviceInfo
        if (info != null && !info.hasOperation(PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM)) {
            return false
        }
        var res = runCatching {
            wire.transact(PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM, longArrayOf(0L))
        }.getOrNull() ?: return false
        if (res.responseCode == PtpConstants.RC_PARAMETER_NOT_SUPPORTED ||
            res.responseCode == PtpConstants.RC_INVALID_PARAMETER
        ) {
            res = runCatching {
                wire.transact(PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM)
            }.getOrNull() ?: return false
        }
        return res.ok || res.responseCode == PtpConstants.RC_DEVICE_BUSY
    }

    fun storageIds(): List<Long> =
        u32List(requireOk(wire.transact(PtpConstants.OC_GET_STORAGE_IDS), "GetStorageIDs").data)

    /**
     * Filters out unmounted/empty card slots on multi-slot Nikon bodies
     * (e.g. D610 empty Slot 2 reports 0x00020000 while mounted Slot 1 reports 0x00010001).
     */
    fun mountedStorageIds(): List<Long> =
        runCatching { storageIds().filter { (it and 0xFFFFL) != 0L } }.getOrDefault(emptyList())

    fun objectHandles(storageId: Long = 0xFFFFFFFFL, format: Int = 0): List<Long> =
        u32List(
            requireOk(
                wire.transact(
                    PtpConstants.OC_GET_OBJECT_HANDLES,
                    longArrayOf(storageId, format.toLong() and 0xFFFF, 0L)
                ),
                "GetObjectHandles"
            ).data
        )

    fun allObjectHandles(): List<Long> {
        val mounted = mountedStorageIds()
        if (mounted.isNotEmpty()) {
            val fromMounted = mounted.flatMap { id ->
                runCatching { objectHandles(id) }.getOrDefault(emptyList())
            }
            if (fromMounted.isNotEmpty()) return fromMounted
        }
        val combined = runCatching { objectHandles() }.getOrNull()
        if (!combined.isNullOrEmpty()) return combined
        return emptyList()
    }

    fun getObjectInfo(handle: Long): PtpObjectInfo? {
        val res = runCatching {
            wire.transact(
                PtpConstants.OC_GET_OBJECT_INFO,
                longArrayOf(handle and 0xFFFFFFFFL)
            )
        }.getOrNull() ?: return null
        if (!res.ok || res.data.size < 12) return null
        return runCatching { PtpObjectInfo.parse(res.data) }.getOrNull()
    }

    fun getObject(
        handle: Long,
        timeoutMs: Int = 90_000,
        expectedSize: Long = 0L
    ): ByteArray {
        // Retry 0x2019 (RC_DEVICE_BUSY) while camera finishes image pipeline / buffer assembly.
        var lastResult: PtpResult? = null
        repeat(30) { attempt ->
            val result = runCatching {
                wire.transact(
                    PtpConstants.OC_GET_OBJECT,
                    longArrayOf(handle and 0xFFFFFFFFL),
                    null,
                    timeoutMs
                )
            }.getOrElse { err ->
                // Fallback to chunked 0x101B GetPartialObject if 0x1009 failed and size is known
                if (expectedSize > 0L && deviceInfo?.hasOperation(PtpConstants.OC_GET_PARTIAL_OBJECT) == true) {
                    return getObjectPartialLoop(handle, expectedSize, timeoutMs)
                }
                throw err
            }
            if (result.ok) return result.data
            lastResult = result
            if (result.responseCode != PtpConstants.RC_DEVICE_BUSY) {
                if (expectedSize > 0L && deviceInfo?.hasOperation(PtpConstants.OC_GET_PARTIAL_OBJECT) == true) {
                    return getObjectPartialLoop(handle, expectedSize, timeoutMs)
                }
                throw PtpException(
                    "GetObject failed: 0x${result.responseCode.toString(16)}",
                    result.responseCode
                )
            }
            if (attempt < 29) {
                Thread.sleep(200L)
            }
        }
        return requireOk(lastResult ?: PtpResult(PtpConstants.RC_DEVICE_BUSY), "GetObject").data
    }

    private fun getObjectPartialLoop(handle: Long, totalSize: Long, timeoutMs: Int): ByteArray {
        require(totalSize in 1L..PtpConstants.MAX_CONTAINER_BYTES.toLong()) {
            "Invalid partial object size: $totalSize"
        }
        val sizeInt = totalSize.toInt()
        val out = ByteArray(sizeInt)
        var offset = 0
        val chunkBytes = 2 * 1024 * 1024 // 2 MiB slice
        while (offset < sizeInt) {
            val ask = minOf(chunkBytes, sizeInt - offset)
            val res = requireOk(
                wire.transact(
                    PtpConstants.OC_GET_PARTIAL_OBJECT,
                    longArrayOf(handle and 0xFFFFFFFFL, offset.toLong(), ask.toLong()),
                    null,
                    timeoutMs
                ),
                "GetPartialObject"
            )
            if (res.data.isEmpty()) break
            val copyLen = minOf(res.data.size, sizeInt - offset)
            res.data.copyInto(out, destinationOffset = offset, startIndex = 0, endIndex = copyLen)
            offset += copyLen
        }
        // Note: 0x101B does not auto-free Nikon SDRAM handles, so delete explicitly after full read.
        deleteObject(handle)
        return if (offset == sizeInt) out else out.copyOf(offset)
    }

    fun deleteObject(handle: Long): Boolean {
        val res = runCatching {
            wire.transact(PtpConstants.OC_DELETE_OBJECT, longArrayOf(handle and 0xFFFFFFFFL, 0L))
        }.getOrNull() ?: return false
        return res.ok
    }

    private fun requireOk(result: PtpResult, label: String): PtpResult {
        if (!result.ok) {
            throw PtpException("$label failed: 0x${result.responseCode.toString(16)}", result.responseCode)
        }
        return result
    }

    private fun u32List(payload: ByteArray): List<Long> {
        val reader = PtpReader(payload)
        val count = reader.u32().toInt().coerceAtLeast(0)
        return List(count) { reader.u32() }
    }
}
