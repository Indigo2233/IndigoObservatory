package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.domain.ObservatoryDomainNative
import com.indigo.mobileobservatory.stacking.PixelTraits
import java.nio.ByteOrder

/** Unstretched science pixels only. Null requests detection, an empty seed list requests no candidates. */
object OpticalPsfSampler {
    fun sample(frame: FrameData, traits: PixelTraits?, centers: List<Pair<Double, Double>>? = null): List<OpticalStarPsf> {
        require(!frame.pixelFormat.isRgb) { "Use a raw auxiliary pixel format" }
        check(ObservatoryDomainNative.available) { "Observatory domain Rust library is unavailable" }
        val seeds = centers?.let {
            DoubleArray(it.size * 2).apply {
                it.forEachIndexed { index, (x, y) ->
                    this[2 * index] = x
                    this[2 * index + 1] = y
                }
            }
        }
        val values = requireNotNull(ObservatoryDomainNative.sampleOpticalPsf(
            frame.data, frame.width, frame.height, frame.bytesPerPixel, frame.pixelFormat.isBayer,
            traits?.byteOrder == ByteOrder.BIG_ENDIAN, seeds
        )) { "Invalid raw frame or PSF input" }
        return List(values.size / 6) { index ->
            val i = index * 6
            OpticalStarPsf(values[i], values[i + 1], values[i + 2], values[i + 3], values[i + 4], values[i + 5])
        }
    }
}
