package com.indigo.mobileobservatory.guide

import java.nio.ByteBuffer
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideStarDetectionRustReferenceTest {
    @Test fun completeDetectionMatchesThePreMigrationKotlinFloatBitBaseline() {
        val digest = MessageDigest.getInstance("SHA-256")
        for (fixture in Phd2StarFixture.load()) {
            val stars = GuideModule().detectStars(
                fixture.frame(),
                maxStars = 16,
                includeRejected = true
            )
            digest.update(ByteBuffer.allocate(4).putInt(stars.size).array())
            for (star in stars) {
                val values = floatArrayOf(
                    star.x,
                    star.y,
                    star.snr,
                    star.flux,
                    star.radiusPx,
                    if (star.saturated) 1f else 0f,
                    star.hfdPx,
                    star.peakFraction
                )
                val bytes = ByteBuffer.allocate(values.size * 4)
                values.forEach { bytes.putInt(it.toRawBits()) }
                digest.update(bytes.array())
            }
        }
        assertEquals(
            "f3d1303b5b3d772b21fd0524f7ed2269c8304614f474cd685c77203d0a181178",
            digest.digest().joinToString("") { "%02x".format(it) }
        )
    }
}
