package com.indigo.mobileobservatory.horizon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HorizonStreamSelectionTest {
    private val small = HorizonStreamSize(320, 240)
    private val wide = HorizonStreamSize(640, 360)
    private val standardPreview = HorizonStreamSize(1280, 960)
    private val widePreview = HorizonStreamSize(1280, 720)

    @Test
    fun useMatchedPairEvenWhenPreferredYuvSizeHasNoPreview() {
        assertEquals(
            HorizonStreamPair(wide, widePreview),
            selectHorizonStreams(listOf(small, wide), listOf(widePreview))
        )
    }

    @Test
    fun keepPreferredPairAndLookOutsidePreviewShortlistBeforeGivingUp() {
        assertEquals(
            HorizonStreamPair(small, standardPreview),
            selectHorizonStreams(listOf(small, wide), listOf(widePreview, standardPreview))
        )
        val unusual = HorizonStreamSize(512, 384)
        assertEquals(
            HorizonStreamPair(small, unusual),
            selectHorizonStreams(listOf(small), listOf(widePreview, unusual))
        )
    }

    @Test
    fun missingOrOnlyApproximatelyMatchingStreamsNeverUseSharedCrop() {
        for (preview in listOf(widePreview, HorizonStreamSize(1280, 958), HorizonStreamSize(960, 1280))) {
            assertNull(selectHorizonStreams(listOf(small), listOf(preview)))
        }
        assertNull(selectHorizonStreams(listOf(small), emptyList()))
        assertNull(selectHorizonStreams(emptyList(), listOf(widePreview)))
    }
}
