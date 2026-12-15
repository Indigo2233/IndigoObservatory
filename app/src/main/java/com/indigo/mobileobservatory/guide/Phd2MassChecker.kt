package com.indigo.mobileobservatory.guide

/** Native PHD2 mass-history state. */
internal class Phd2MassChecker {
    private val state = NativeMassState().also { state ->
        NativePhd2.load()
        state.attach(NativePhd2.createMassChecker())
    }
    internal val nativeHandle: Long get() = state.nativeHandle

    @Synchronized
    fun reset() = state.use(NativePhd2::resetMassChecker)

    @Synchronized
    fun setExposure(milliseconds: Int, autoExposure: Boolean = false) {
        require(milliseconds > 0)
        state.use { handle -> NativePhd2.setMassExposure(handle, milliseconds, autoExposure) }
    }

    @Synchronized
    fun append(mass: Double, nowMs: Long) = state.use { handle -> NativePhd2.appendMass(handle, mass, nowMs) }

    @Synchronized
    fun checkMass(mass: Double, threshold: Double, limits: DoubleArray): Boolean {
        require(limits.size >= 4)
        val result = state.use { handle -> NativePhd2.checkMass(handle, mass, threshold) }
        require(result.size == 5) { "Invalid native mass-checker payload" }
        limits[0] = result[1]
        limits[1] = result[2]
        limits[2] = result[3]
        limits[3] = result[4]
        return result[0] != 0.0
    }

    @Synchronized
    fun close() = state.close()

    private class NativeMassState {
        private var handle = 0L

        fun attach(value: Long) {
            check(value != 0L) { "Unable to create PHD2 mass checker" }
            handle = value
        }

        fun <T> use(block: (Long) -> T): T {
            check(handle != 0L) { "PHD2 mass checker is closed" }
            return block(handle)
        }

        val nativeHandle: Long get() {
            check(handle != 0L) { "PHD2 mass checker is closed" }
            return handle
        }

        fun close() {
            if (handle != 0L) {
                NativePhd2.destroyMassChecker(handle)
                handle = 0L
            }
        }
    }
}
