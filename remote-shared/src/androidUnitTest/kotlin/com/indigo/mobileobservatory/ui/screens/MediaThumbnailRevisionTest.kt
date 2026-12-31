package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class MediaThumbnailRevisionTest {
    @Test fun resolveVisibleFileBeforeHotHitAndNeverCacheAnUnversionedResponse() = runBlocking<Unit> {
        val cache = MediaThumbnailCache<String>()
        val item = ObservatoryMediaItem("id", "M31.fits", "FITS", 28800L, 1234L)
        var current: String? = "A"
        var reads = 0
        suspend fun thumbnail() = cache.getOrLoad(item, { current }) { resolved ->
            reads++
            assertEquals(current, resolved.contentRevision)
            current
        }
        assertEquals("A", thumbnail())
        assertEquals("A", thumbnail())
        assertEquals(1, reads)
        current = "B"
        assertEquals("B", thumbnail())
        assertEquals("B", thumbnail())
        assertEquals(2, reads)
        current = null
        assertNull(thumbnail())
        assertNull(thumbnail())
        assertEquals(4, reads)
        assertEquals(2, cache.size())
    }
}
