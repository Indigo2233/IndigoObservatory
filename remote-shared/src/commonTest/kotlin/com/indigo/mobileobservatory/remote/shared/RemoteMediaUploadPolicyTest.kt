package com.indigo.mobileobservatory.remote.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteMediaUploadPolicyTest {
    @Test
    fun sanitizesNamesAndPreservesSupportedExtensions() {
        assertEquals("M42_猎户_.fit", sanitizeRemoteUploadName("C:\\captures\\M42:猎户?.fit"))
        assertEquals("photo.jpg", sanitizeRemoteUploadName("../../photo.jpg"))
        assertEquals("upload.bin", sanitizeRemoteUploadName(" . . "))

        val truncated = sanitizeRemoteUploadName("a".repeat(300) + ".fits")
        assertEquals(255, truncated.length)
        assertTrue(truncated.endsWith(".fits"))
        assertTrue(truncated.none { it in "/\\:*?\"<>|" || it.code < 0x20 || it.code in 0x7f..0x9f })
    }

    @Test
    fun uploadLimitMatchesTheHostProtocolAndWebPicker() {
        assertEquals(8L * 1024L * 1024L * 1024L, REMOTE_MEDIA_UPLOAD_LIMIT_BYTES)
        assertEquals(8589934592L, REMOTE_MEDIA_UPLOAD_LIMIT_BYTES)
    }

    @Test
    fun queryEncodesNameAndDropsInvalidMimeCharacters() {
        val query = remoteMediaUploadQuery("M42 猎户.fit", "IMAGE/JPEG")
        assertTrue(query.startsWith("name="))
        assertTrue(query.contains("mime=image"))
        assertFalse(query.contains("M42 猎户"))
        assertEquals(1, query.count { it == '&' })
        assertFalse(query.contains('\r'))
        assertFalse(query.contains('\n'))

        val invalidMime = remoteMediaUploadQuery("M42.fit", "image/jpeg\r\nX-Test: 1")
        assertTrue(invalidMime.startsWith("name="))
        assertFalse(invalidMime.contains("mime="))
    }
}
