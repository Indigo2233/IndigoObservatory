package com.indigo.mobileobservatory.camera.dslr

data class PtpDeviceInfo(
    val standardVersion: Int,
    val vendorExtensionId: Long,
    val vendorExtensionVersion: Int,
    val vendorExtensionDesc: String,
    val functionalMode: Int,
    val operations: List<Int>,
    val events: List<Int>,
    val properties: List<Int>,
    val captureFormats: List<Int>,
    val imageFormats: List<Int>,
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
    val serialNumber: String
) {
    fun hasOperation(code: Int): Boolean = operations.any { it == code }
    fun hasProperty(code: Int): Boolean = properties.any { it == code }

    companion object {
        fun parse(payload: ByteArray): PtpDeviceInfo {
            val reader = PtpReader(payload)
            return PtpDeviceInfo(
                standardVersion = reader.u16(),
                vendorExtensionId = reader.u32(),
                vendorExtensionVersion = reader.u16(),
                vendorExtensionDesc = reader.ptpString(),
                functionalMode = reader.u16(),
                operations = reader.u16Array(),
                events = reader.u16Array(),
                properties = reader.u16Array(),
                captureFormats = reader.u16Array(),
                imageFormats = reader.u16Array(),
                manufacturer = reader.ptpString(),
                model = reader.ptpString(),
                deviceVersion = reader.ptpString(),
                serialNumber = reader.ptpString()
            )
        }

        fun encode(info: PtpDeviceInfo): ByteArray {
            val writer = PtpWriter()
            writer.u16(info.standardVersion)
            writer.u32(info.vendorExtensionId)
            writer.u16(info.vendorExtensionVersion)
            writer.ptpString(info.vendorExtensionDesc)
            writer.u16(info.functionalMode)
            writer.u16Array(info.operations)
            writer.u16Array(info.events)
            writer.u16Array(info.properties)
            writer.u16Array(info.captureFormats)
            writer.u16Array(info.imageFormats)
            writer.ptpString(info.manufacturer)
            writer.ptpString(info.model)
            writer.ptpString(info.deviceVersion)
            writer.ptpString(info.serialNumber)
            return writer.toByteArray()
        }
    }
}

data class PtpObjectInfo(
    val storageId: Long,
    val objectFormat: Int,
    val protectionStatus: Int,
    val objectCompressedSize: Long,
    val filename: String
) {
    val isRaw: Boolean
        get() = filename.endsWith(".NEF", ignoreCase = true) ||
            filename.endsWith(".NRW", ignoreCase = true) ||
            filename.endsWith(".DNG", ignoreCase = true) ||
            filename.endsWith(".TIF", ignoreCase = true) ||
            filename.endsWith(".TIFF", ignoreCase = true) ||
            objectFormat == PtpConstants.OFC_NEF ||
            objectFormat == PtpConstants.OFC_TIFF_EP ||
            (objectFormat == PtpConstants.OFC_UNDEFINED &&
                !filename.endsWith(".JPG", ignoreCase = true) &&
                !filename.endsWith(".JPEG", ignoreCase = true) &&
                filename.isNotBlank())

    /**
     * Note: Nikon DSLRs (e.g. D610 in SDRAM mode) report objectFormat = 0x3800 (OFC_JFIF) even on
     * 24 MB `DSC_0000.NEF` RAW objects! Always exclude [isRaw] so `.NEF` is never misclassified as JPEG.
     */
    val isJpeg: Boolean
        get() = !isRaw && (
            filename.endsWith(".JPG", ignoreCase = true) ||
                filename.endsWith(".JPEG", ignoreCase = true) ||
                objectFormat == PtpConstants.OFC_EXIF_JPEG ||
                objectFormat == PtpConstants.OFC_JFIF
            )

    companion object {
        fun parse(payload: ByteArray): PtpObjectInfo {
            val reader = PtpReader(payload)
            val storageId = reader.u32()
            val objectFormat = reader.u16()
            val protectionStatus = reader.u16()
            val compressedSize = reader.u32()
            // Skip thumbFormat(2), thumbCompressedSize(4), thumbPixW(4), thumbPixH(4),
            // imagePixW(4), imagePixH(4), imageBitDepth(4), parentObject(4),
            // associationType(2), associationDesc(4), sequenceNumber(4) = 40 bytes.
            if (reader.remaining() >= 40) {
                reader.bytes(40)
            }
            val filename = if (reader.remaining() > 0) reader.ptpString() else ""
            return PtpObjectInfo(
                storageId = storageId,
                objectFormat = objectFormat,
                protectionStatus = protectionStatus,
                objectCompressedSize = compressedSize,
                filename = filename
            )
        }
    }
}

data class PtpEventRecord(
    val code: Int,
    val param: Long
)

data class PtpPropertyDesc(
    val code: Int,
    val dataType: Int,
    val writable: Boolean,
    val defaultValue: Long,
    val currentValue: Long,
    val enumValues: List<Long> = emptyList(),
    val rangeMin: Long? = null,
    val rangeMax: Long? = null,
    val rangeStep: Long? = null,
    val defaultString: String? = null,
    val currentString: String? = null
) {
    companion object {
        fun parse(payload: ByteArray): PtpPropertyDesc {
            val reader = PtpReader(payload)
            val code = reader.u16()
            val dataType = reader.u16()
            val writable = reader.u8() != 0
            if (dataType == PtpConstants.TYPE_STR) {
                val defStr = reader.ptpString()
                val curStr = reader.ptpString()
                return PtpPropertyDesc(
                    code = code,
                    dataType = dataType,
                    writable = writable,
                    defaultValue = 0L,
                    currentValue = 0L,
                    defaultString = defStr,
                    currentString = curStr
                )
            }
            val defaultValue = readValue(reader, dataType)
            val currentValue = readValue(reader, dataType)
            val form = if (reader.remaining() > 0) reader.u8() else PtpConstants.FORM_NONE
            var enumValues = emptyList<Long>()
            var rangeMin: Long? = null
            var rangeMax: Long? = null
            var rangeStep: Long? = null
            when (form) {
                PtpConstants.FORM_RANGE -> {
                    if (reader.remaining() > 0) {
                        rangeMin = readValue(reader, dataType)
                        rangeMax = readValue(reader, dataType)
                        rangeStep = readValue(reader, dataType)
                    }
                }
                PtpConstants.FORM_ENUM -> {
                    if (reader.remaining() >= 2) {
                        val count = reader.u16()
                        enumValues = List(count) { readValue(reader, dataType) }
                    }
                }
            }
            return PtpPropertyDesc(
                code = code,
                dataType = dataType,
                writable = writable,
                defaultValue = defaultValue,
                currentValue = currentValue,
                enumValues = enumValues,
                rangeMin = rangeMin,
                rangeMax = rangeMax,
                rangeStep = rangeStep
            )
        }

        private fun readValue(reader: PtpReader, dataType: Int): Long {
            if ((dataType and PtpConstants.TYPE_ARRAY_MASK) != 0) {
                val elemType = dataType and 0x0FFF
                val count = reader.u32().toInt().coerceAtLeast(0)
                var first = 0L
                for (i in 0 until count) {
                    val v = readScalar(reader, elemType)
                    if (i == 0) first = v
                }
                return first
            }
            return readScalar(reader, dataType)
        }

        private fun readScalar(reader: PtpReader, dataType: Int): Long = when (dataType) {
            PtpConstants.TYPE_INT8 -> reader.u8().toByte().toLong()
            PtpConstants.TYPE_UINT8 -> reader.u8().toLong()
            PtpConstants.TYPE_INT16 -> reader.u16().toShort().toLong()
            PtpConstants.TYPE_UINT16 -> reader.u16().toLong()
            PtpConstants.TYPE_INT32 -> reader.u32().toInt().toLong()
            PtpConstants.TYPE_UINT32 -> reader.u32()
            PtpConstants.TYPE_INT64, PtpConstants.TYPE_UINT64 -> {
                val lo = reader.u32()
                val hi = reader.u32()
                lo or (hi shl 32)
            }
            PtpConstants.TYPE_INT128, PtpConstants.TYPE_UINT128 -> {
                val lo = reader.u32()
                val mid1 = reader.u32()
                reader.u32()
                reader.u32()
                lo or (mid1 shl 32)
            }
            PtpConstants.TYPE_STR -> {
                reader.ptpString()
                0L
            }
            else -> error("Unsupported PTP data type 0x${dataType.toString(16)}")
        }

        fun encodeValue(dataType: Int, value: Long): ByteArray {
            val writer = PtpWriter()
            when (dataType) {
                PtpConstants.TYPE_INT8, PtpConstants.TYPE_UINT8 -> writer.u8(value.toInt())
                PtpConstants.TYPE_INT16, PtpConstants.TYPE_UINT16 -> writer.u16(value.toInt())
                PtpConstants.TYPE_INT32, PtpConstants.TYPE_UINT32 -> writer.u32(value)
                PtpConstants.TYPE_INT64, PtpConstants.TYPE_UINT64 -> {
                    writer.u32(value and 0xFFFFFFFFL)
                    writer.u32((value ushr 32) and 0xFFFFFFFFL)
                }
                else -> error("Unsupported PTP data type 0x${dataType.toString(16)}")
            }
            return writer.toByteArray()
        }

        fun decodeValue(dataType: Int, payload: ByteArray): Long =
            readValue(PtpReader(payload), dataType)
    }
}
