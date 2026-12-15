package com.indigo.mobileobservatory.guide

import com.indigo.mobileobservatory.mount.MountDirection

/** DEC backlash state commits only after the mount accepts the command. */
class GuideBacklashCompensation {
    private val state = NativeBacklashState().also { state ->
        NativePhd2.load()
        state.attach(NativePhd2.createBacklash())
    }
    internal val nativeHandle: Long get() = state.nativeHandle

    @Synchronized
    fun reset() = state.use(NativePhd2::resetBacklash)

    @Synchronized
    fun accepted(direction: MountDirection) {
        require(direction == MountDirection.NORTH || direction == MountDirection.SOUTH)
        state.use { handle -> NativePhd2.acceptBacklashDirection(handle, direction.ordinal) }
    }

    @Synchronized
    fun pulse(baseMs: Int, direction: MountDirection?, backlashMs: Int, enabled: Boolean): Int =
        state.use { handle ->
            NativePhd2.backlashPulse(handle, baseMs, direction?.ordinal ?: -1, backlashMs, enabled)
        }

    @Synchronized
    fun close() = state.close()

    private class NativeBacklashState {
        private var handle = 0L

        fun attach(value: Long) {
            check(value != 0L) { "Unable to create PHD2 backlash state" }
            handle = value
        }

        fun <T> use(block: (Long) -> T): T {
            check(handle != 0L) { "PHD2 backlash state is closed" }
            return block(handle)
        }

        val nativeHandle: Long get() {
            check(handle != 0L) { "PHD2 backlash state is closed" }
            return handle
        }

        fun close() {
            if (handle != 0L) {
                NativePhd2.destroyBacklash(handle)
                handle = 0L
            }
        }
    }
}
