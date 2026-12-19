package com.indigo.mobileobservatory.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class ObservatoryExposureTest {
    @Test
    fun formatsAndParsesExposureValues() {
        assertEquals("1.00s", ObservatoryExposureFormat.format(1_000_000f))
        assertEquals("10ms", ObservatoryExposureFormat.format(10_000f))
        assertEquals("10.5ms", ObservatoryExposureFormat.format(10_500f))
        assertEquals(500_000f, ObservatoryExposureFormat.parseUs("0.5s"))
        assertEquals(30_000f, ObservatoryExposureFormat.parseUs("30ms"))
        assertEquals(500f, ObservatoryExposureFormat.parseUs("500us"))
    }

    @Test
    fun filtersPresetsByModeAndLimit() {
        assertEquals(6, ObservatoryExposurePresets.presets(false, 1_000_000f).size)
        assertEquals(
            listOf(1_000_000f, 5_000_000f, 10_000_000f, 20_000_000f, 30_000_000f),
            ObservatoryExposurePresets.presets(true, 30_000_000f)
        )
    }
}
