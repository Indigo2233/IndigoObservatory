package com.indigo.mobileobservatory.domain

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.accessories.oasis.OasisHidProtocol
import com.indigo.mobileobservatory.accessories.power.GeminiPowerProtocol
import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.RefractionParameters
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.mount.MountProtocolCodec
import com.indigo.mobileobservatory.polar.PolarAlignmentCalculator
import com.indigo.mobileobservatory.pointing.WideFieldStarExtractor
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ObservatoryDomainInstrumentedTest {
    @Test
    fun protocolFixturesRunThroughAndroidRustLibrary() {
        assertTrue(ObservatoryDomainNative.available)

        assertArrayEquals(
            byteArrayOf(3, 126, 90, 2, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            com.indigo.mobileobservatory.accessories.zwo.ZwoEafProtocol.query(3)
        )
        val oasis = OasisHidProtocol.encode(0x36, OasisHidProtocol.int32(0x12345678))
        assertEquals(65, oasis.size)
        assertEquals(0x36, oasis[1].toInt() and 0xFF)

        val goto = MountProtocolCodec.encodeLx200Goto(
            MountCoordinates(raHours = 25.5, decDeg = -8.25)
        )
        assertEquals(":Sr01:30:00#", goto.ra)
        assertEquals(":Sd-08*15:00#", goto.dec)

        val gemini = GeminiPowerProtocol.parseStatus(
            "*G1111101011A10B2S117T 26.60H\n69.50#"
        )
        assertNotNull(gemini)
        assertEquals(11.7, gemini?.deviceTemperatureC ?: Double.NaN, 0.0)
    }

    @Test
    fun astronomyAndStarExtractionRunThroughAndroidRustLibrary() {
        val site = ObserverSite(40.0, 0.0, 250.0)
        val refraction = RefractionParameters(1005.0, 7.0, 0.8, 0.55)
        val observed = CoordinateTransform.j2000ToTopocentric(
            EquatorialCoordinates(186.417909440, 27.753756453),
            Instant.parse("2000-01-01T00:00:00Z"),
            site,
            refraction
        )
        assertEquals(20.0, observed.altitudeDeg, 1.0 / 3600.0)
        assertEquals(
            3600.0,
            PolarAlignmentCalculator.declinationSpreadArcsec(listOf(10.0, 10.5, 11.0)),
            1e-9
        )

        val width = 64
        val pixels = FloatArray(width * width) { 80f }
        for (dy in -2..2) {
            for (dx in -2..2) {
                pixels[(32 + dy) * width + 32 + dx] += 300f - 20f * (dx * dx + dy * dy)
            }
        }
        val extraction = WideFieldStarExtractor.extract(pixels, width, width, maxStars = 8)
        assertTrue(extraction.stars.any { star ->
            kotlin.math.hypot(star.x - 32f, star.y - 32f) < 1f
        })

        assertArrayEquals(
            floatArrayOf(4660f, 43981f),
            WideFieldStarExtractor.frameToFloatPixels(
                FrameData(
                    byteArrayOf(0x34, 0x12, 0xCD.toByte(), 0xAB.toByte()),
                    2,
                    1,
                    PixelFormat.MONO12,
                    1,
                    2
                )
            ),
            0f
        )
    }
}
