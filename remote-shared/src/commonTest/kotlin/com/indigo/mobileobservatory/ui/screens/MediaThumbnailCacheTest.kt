package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class MediaThumbnailCacheTest {
    @Test
    fun gridConstantsMatch256x256x9Spec() {
        assertEquals(3, MEDIA_GRID_COLUMNS)
        assertEquals(256, MEDIA_GRID_THUMBNAIL_PX)
        assertEquals(9, MEDIA_GRID_VISIBLE_CELLS)
    }

    @Test
    fun cacheEvictsLeastRecentlyUsedEntry() {
        val cache = MediaThumbnailCache<String>(maxEntries = 2)
        cache.put("a", "thumb-a")
        cache.put("b", "thumb-b")
        assertEquals("thumb-a", cache.get("a"))
        cache.put("c", "thumb-c")
        assertNull(cache.get("b"))
        assertEquals("thumb-a", cache.get("a"))
        assertEquals("thumb-c", cache.get("c"))
        assertEquals(2, cache.size())
    }

    @Test
    fun cacheKeyChangesWhenFileMetadataOrSizeChanges() {
        val base = ObservatoryMediaItem(
            id = "m31.fits",
            name = "m31.fits",
            kind = "FITS",
            sizeBytes = 1024L,
            modifiedMs = 1000L
        )
        val modified = base.copy(modifiedMs = 2000L)
        val resized = base.copy(sizeBytes = 2048L)
        assertNotEquals(mediaThumbnailCacheKey(base, 256), mediaThumbnailCacheKey(modified, 256))
        assertNotEquals(mediaThumbnailCacheKey(base, 256), mediaThumbnailCacheKey(resized, 256))
        assertNotEquals(mediaThumbnailCacheKey(base, 256), mediaThumbnailCacheKey(base, 128))
        assertNotEquals(mediaThumbnailCacheKey(base.copy(contentRevision = "a")),
            mediaThumbnailCacheKey(base.copy(contentRevision = "b")))
    }
}
