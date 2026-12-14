package com.indigo.mobileobservatory.camera.dslr

object PtpConstants {
    const val CONTAINER_COMMAND = 1
    const val CONTAINER_DATA = 2
    const val CONTAINER_RESPONSE = 3
    const val CONTAINER_EVENT = 4

    const val HEADER_SIZE = 12
    /** Up to 128 MiB so 45+ MP uncompressed 14-bit NEF RAW files transfer cleanly. */
    const val MAX_CONTAINER_BYTES = 134_217_728

    const val OC_GET_DEVICE_INFO = 0x1001
    const val OC_OPEN_SESSION = 0x1002
    const val OC_CLOSE_SESSION = 0x1003
    const val OC_GET_STORAGE_IDS = 0x1004
    const val OC_GET_STORAGE_INFO = 0x1005
    const val OC_GET_NUM_OBJECTS = 0x1006
    const val OC_GET_OBJECT_HANDLES = 0x1007
    const val OC_GET_OBJECT_INFO = 0x1008
    const val OC_GET_OBJECT = 0x1009
    const val OC_DELETE_OBJECT = 0x100B
    const val OC_INITIATE_CAPTURE = 0x100E
    const val OC_GET_DEVICE_PROP_DESC = 0x1014
    const val OC_GET_DEVICE_PROP_VALUE = 0x1015
    const val OC_SET_DEVICE_PROP_VALUE = 0x1016
    const val OC_GET_PARTIAL_OBJECT = 0x101B

    /** Nikon vendor operations across D5000/D90, D5100/D610/D750/D810A, and D850/D6/Z-series. */
    const val OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM = 0x90C0
    const val OC_NIKON_AFC_DRIVE = 0x90C1
    const val OC_NIKON_CHANGE_CAMERA_MODE = 0x90C2
    const val OC_NIKON_DELETE_IMAGES_IN_SDRAM = 0x90C3
    const val OC_NIKON_GET_LARGE_THUMB = 0x90C4
    const val OC_NIKON_GET_EVENT = 0x90C7
    const val OC_NIKON_DEVICE_READY = 0x90C8
    const val OC_NIKON_GET_VENDOR_PROP_CODES = 0x90CA
    const val OC_NIKON_START_LIVE_VIEW = 0x9201
    const val OC_NIKON_END_LIVE_VIEW = 0x9202
    const val OC_NIKON_GET_LIVE_VIEW_IMAGE = 0x9203
    const val OC_NIKON_MF_DRIVE = 0x9204
    const val OC_NIKON_CHANGE_AF_AREA = 0x9205
    const val OC_NIKON_AF_DRIVE_CANCEL = 0x9206
    const val OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA = 0x9207
    const val OC_NIKON_END_MOVIE_REC = 0x920A
    const val OC_NIKON_TERMINATE_CAPTURE = 0x920C

    const val EVENT_OBJECT_ADDED = 0x4002
    const val EVENT_STORE_ADDED = 0x4004
    const val EVENT_DEVICE_PROP_CHANGED = 0x4006
    const val EVENT_CAPTURE_COMPLETE = 0x400D
    const val EVENT_NIKON_OBJECT_ADDED_IN_SDRAM = 0xC101
    const val EVENT_NIKON_CAPTURE_COMPLETE_REC_IN_SDRAM = 0xC102

    const val OFC_UNDEFINED = 0x3000
    const val OFC_ASSOCIATION = 0x3001
    const val OFC_NEF = 0x300D
    const val OFC_JFIF = 0x3800
    const val OFC_EXIF_JPEG = 0x3801
    const val OFC_TIFF_EP = 0x380D

    const val RC_OK = 0x2001
    const val RC_GENERAL_ERROR = 0x2002
    const val RC_SESSION_NOT_OPEN = 0x2003
    const val RC_INVALID_TRANSACTION_ID = 0x2004
    const val RC_OPERATION_NOT_SUPPORTED = 0x2005
    const val RC_PARAMETER_NOT_SUPPORTED = 0x2006
    const val RC_INVALID_OBJECT_HANDLE = 0x2009
    const val RC_DEVICE_PROP_NOT_SUPPORTED = 0x200A
    const val RC_STORE_FULL = 0x200C
    const val RC_ACCESS_DENIED = 0x200F
    const val RC_STORE_NOT_AVAILABLE = 0x2013
    const val RC_DEVICE_BUSY = 0x2019
    const val RC_INVALID_DEVICE_PROP_VALUE = 0x201C
    const val RC_INVALID_PARAMETER = 0x201D
    const val RC_SESSION_ALREADY_OPEN = 0x201E
    const val RC_NIKON_HARDWARE_ERROR = 0xA001
    const val RC_NIKON_OUT_OF_FOCUS = 0xA002
    const val RC_NIKON_CHANGE_CAMERA_MODE_FAILED = 0xA003
    const val RC_NIKON_INVALID_STATUS = 0xA004
    const val RC_NIKON_BUFFER_NOT_AVAILABLE = 0xA008
    const val RC_NIKON_NOT_LIVE_VIEW = 0xA00B
    const val RC_NIKON_BULB_RELEASE_BUSY = 0xA200

    const val PROP_COMPRESSION_SETTING = 0x5004
    const val PROP_F_NUMBER = 0x5007
    const val PROP_EXPOSURE_TIME = 0x500D
    const val PROP_EXPOSURE_PROGRAM_MODE = 0x500E
    const val PROP_EXPOSURE_INDEX = 0x500F
    const val PROP_STILL_CAPTURE_MODE = 0x5013

    const val PROP_NIKON_LONG_EXP_NR = 0xD06B
    const val PROP_NIKON_SHUTTER_SPEED = 0xD100
    const val PROP_NIKON_REMAIN_COUNT_IN_MEDIA = 0xD103
    const val PROP_NIKON_RECORDING_MEDIA = 0xD10B
    const val PROP_NIKON_AF_MODE = 0xD161
    const val PROP_NIKON_LIVE_VIEW_STATUS = 0xD1A2
    const val PROP_NIKON_LIVE_VIEW_PROHIBIT = 0xD1A4

    const val NIKON_AF_MODE_MANUAL = 4L

    const val EXPOSURE_PROGRAM_MANUAL = 1L
    const val NIKON_MEDIA_CARD = 0L
    const val NIKON_MEDIA_SDRAM = 1L
    const val NIKON_MEDIA_CARD_AND_SDRAM = 2L
    const val NIKON_SDRAM_DEFAULT_HANDLE = 0xFFFF0001L
    const val SHUTTER_BULB = 0xFFFFFFFFL

    const val TYPE_INT8 = 0x0001
    const val TYPE_UINT8 = 0x0002
    const val TYPE_INT16 = 0x0003
    const val TYPE_UINT16 = 0x0004
    const val TYPE_INT32 = 0x0005
    const val TYPE_UINT32 = 0x0006
    const val TYPE_INT64 = 0x0007
    const val TYPE_UINT64 = 0x0008
    const val TYPE_INT128 = 0x0009
    const val TYPE_UINT128 = 0x000A
    const val TYPE_ARRAY_MASK = 0x4000
    const val TYPE_STR = 0xFFFF

    const val FORM_NONE = 0
    const val FORM_RANGE = 1
    const val FORM_ENUM = 2

    const val USB_CLASS_STILL_IMAGE = 6
    const val USB_STILL_IMAGE_SUBCLASS = 1
    const val USB_STILL_IMAGE_PROTOCOL = 1

    const val NIKON_VENDOR_ID = 0x04B0
    const val CANON_VENDOR_ID = 0x04A9
    const val SONY_VENDOR_ID = 0x054C
}
