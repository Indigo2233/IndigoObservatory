package com.indigo.mobileobservatory.camera.uvc

/** Rust owns the transfer curves, frame fingerprints, float accumulation and MONO16 conversion. */
internal interface UvcBurstApi {
    fun linear(pixels: ByteArray, width: Int, height: Int, transfer: Int): ByteArray?
    fun add(sum: ByteArray, seen: LongArray, accepted: Int, pixels: ByteArray,
            width: Int, height: Int, transfer: Int): Int
    fun finish(sum: ByteArray, frames: Int, width: Int, height: Int): ByteArray?

    object Native : UvcBurstApi {
        override fun linear(pixels: ByteArray, width: Int, height: Int, transfer: Int) =
            UvcNative.linearFrame(pixels, width, height, transfer)
        override fun add(sum: ByteArray, seen: LongArray, accepted: Int, pixels: ByteArray,
                         width: Int, height: Int, transfer: Int) =
            UvcNative.burstAdd(sum, seen, accepted, pixels, width, height, transfer)
        override fun finish(sum: ByteArray, frames: Int, width: Int, height: Int) =
            UvcNative.burstFinish(sum, frames, width, height)
    }
}

/** One reader owns the accumulator. Restarts always create an empty exposure.
 * No input contributes to more than one output. The first input is a baseline
 * for detecting repeated USB video frames, including across group boundaries.
 */
internal class UvcBurst(
    private val required: Int,
    private val width: Int,
    private val height: Int,
    private val transfer: Int,
    private val api: UvcBurstApi,
    firstFrameComplete: Boolean = false
) {
    init {
        require(required in 2..120 && width in 1..4096 && height in 1..3072)
    }

    private val sum = ByteArray(width * height * Float.SIZE_BYTES)
    private val seen = LongArray(121)
    // Only a verified physical guide restart enforces a full exposure before
    // the first USB frame. Its first image can serve as both baseline and input.
    private var accepted = if (firstFrameComplete) -2 else -1
    private var startedNs: Long? = null

    fun accept(pixels: ByteArray, receivedNs: Long, single: Boolean = false): ByteArray? {
        val start = startedNs
        if (start == null || receivedNs - start >= 60_000_000_000L) {
            if (start != null) {
                check(!single) { "Timed out waiting for a USB exposure" }
                sum.fill(0)
                accepted = -1
                seen.fill(0)
            }
            startedNs = receivedNs
        }
        when (api.add(sum, seen, accepted, pixels, width, height, transfer)) {
            1 -> accepted = if (accepted == -2) 1 else accepted + 1
            0 -> return null
            else -> error("Invalid USB exposure input")
        }
        if (accepted != required) return null
        val result = checkNotNull(api.finish(sum, required, width, height)) { "Invalid USB exposure" }
        seen[0] = seen[accepted]
        seen.fill(0, 1)
        sum.fill(0)
        accepted = 0
        startedNs = receivedNs
        return result
    }
}
