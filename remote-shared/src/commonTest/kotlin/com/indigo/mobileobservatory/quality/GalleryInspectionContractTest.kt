package com.indigo.mobileobservatory.quality

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GalleryInspectionContractTest {
    @Test fun steppingUsesOnlyTheRequestedMembersRevision() {
        val members = listOf(
            InspectionSource.Original("a.fit", "first"),
            InspectionSource.Original("B.FITS", "second")
        )
        val saved = InspectionSource.Saved("/local/recording", "run", 0, 42L, members, "directory-1")
        val next = requireNotNull(saved.copy(member = 1).arguments())
        assertEquals("1", next["member"])
        assertEquals("2", next["expectedCount"])
        assertEquals("directory-1", next["expectedDirectory"])
        assertEquals("B.FITS", next["expectedName"])
        assertEquals("second", next["expectedRevision"])
        assertEquals("first", requireNotNull(saved.arguments())["expectedRevision"])
        assertNull(saved.copy(member = members.size).arguments())
        assertNull(saved.copy(member = -1).arguments())
        assertNull(saved.copy(originals = emptyList()).arguments())
        assertNull(saved.copy(originals = listOf(InspectionSource.Original("missing", ""))).arguments())
    }

    @Test fun hostIssuedSourceCarriesNeitherLocalFileIdentityNorDisplayName() {
        val source = InspectionSource.Saved("host-123", "export.png", 0, 17L)
        assertEquals(
            mapOf("source" to "saved", "id" to "host-123", "member" to "0", "modified" to "17"),
            source.arguments()
        )
    }
}
