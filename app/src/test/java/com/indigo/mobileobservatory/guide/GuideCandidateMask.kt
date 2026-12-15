package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.camera.FrameData

/** Test-only copy of the pre-migration candidate prefilter used by reconstruction regressions. */
internal class GuideCandidateMask(
    private val frame: FrameData,
    phaseMeans: DoubleArray,
    threshold: Double
) {
    private val phaseLevels = IntArray(4) { kotlin.math.floor(phaseMeans[it]).toInt() }
    private val phaseAverage = Math.floorDiv(phaseLevels.sum(), 4)
    private val limits = IntArray(4) {
        phaseLevels[it] + kotlin.math.floor(threshold).toInt() - phaseAverage
    }
    private var top = BooleanArray(frame.width)
    private var bottom = BooleanArray(frame.width)
    private var row = -2

    fun prepareRow(y: Int) {
        if (row == y - 1) {
            val old = top
            top = bottom
            bottom = old
        } else {
            fill(top, y)
        }
        fill(bottom, y + 1)
        row = y
    }

    fun mayContainSignal(x: Int): Boolean = top[x] || top[x + 1] || bottom[x] || bottom[x + 1]

    private fun fill(flags: BooleanArray, y: Int) {
        val phaseRow = (y and 1) * 2
        val data = frame.data
        val offset = y * frame.width
        if (frame.pixelFormat.bytesPerPixel == 1) {
            for (x in flags.indices) {
                flags[x] = (data[offset + x].toInt() and 255) >
                    limits[phaseRow + (x and 1)]
            }
        } else {
            var byteOffset = offset * 2
            for (x in flags.indices) {
                val value = (data[byteOffset].toInt() and 255) or
                    ((data[byteOffset + 1].toInt() and 255) shl 8)
                flags[x] = value > limits[phaseRow + (x and 1)]
                byteOffset += 2
            }
        }
    }
}
