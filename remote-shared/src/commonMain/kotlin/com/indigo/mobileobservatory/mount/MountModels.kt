package com.indigo.mobileobservatory.mount

enum class MountDirection(val command: String, val stopCommand: String, private val axis: Char) {
    NORTH(":Mn#", ":Qn#", 'n'),
    SOUTH(":Ms#", ":Qs#", 's'),
    EAST(":Me#", ":Qe#", 'e'),
    WEST(":Mw#", ":Qw#", 'w');

    fun timedPulse(durationMs: Int) = ":MG$axis$durationMs#"
}

/**
 * Manual move rates aligned with OnStep `:R0#`…`:R9#`.
 *
 * Stable OnStep: 0.25x, 0.5x, 1x, 2x, 4x, 8x, 16x, 24x, 40x, 60x(Max).
 * [classicCommand] maps each step to the nearest named LX200 alias
 * (`:RG#` / `:RC#` / `:RM#` / `:RS#`) for documentation and legacy prefs.
 */
enum class MountSlewRate(val label: String, val index: Int) {
    RATE_0_25X("0.25×", 0),
    RATE_0_5X("0.5×", 1),
    RATE_1X("1×", 2),
    RATE_2X("2×", 3),
    RATE_4X("4×", 4),
    RATE_8X("8×", 5),
    RATE_16X("16×", 6),
    RATE_24X("24×", 7),
    RATE_HALF("½ Max", 8),
    RATE_MAX("Max", 9);

    val command: String get() = ":R$index#"

    val classicCommand: String
        get() = when (index) {
            0, 1, 2 -> ":RG#"
            3, 4 -> ":RC#"
            5, 6 -> ":RM#"
            else -> ":RS#"
        }

    val ioptronValue: Int get() = (index + 1).coerceIn(1, 9)

    val skyWatcherRate: Int get() = index.coerceIn(0, 9)

    val guideRateMultiplier: Float get() = when (this) {
        RATE_0_25X -> .25f
        RATE_0_5X -> .5f
        RATE_1X -> 1f
        else -> 1f
    }

    companion object {
        val DEFAULT = RATE_8X
        val GUIDE = RATE_1X

        fun forGuideRateSidereal(multiplier: Float): MountSlewRate {
            require(multiplier.isFinite() && multiplier > 0f) { "Guide rate must be positive" }
            return when {
                multiplier <= .25f -> RATE_0_25X
                multiplier <= .75f -> RATE_0_5X
                else -> RATE_1X
            }
        }

        fun fromStoredName(raw: String?): MountSlewRate {
            if (raw.isNullOrBlank()) return DEFAULT
            return when (raw) {
                "GUIDE" -> RATE_1X
                "CENTER" -> RATE_4X
                "MOVE" -> RATE_8X
                "SLEW" -> RATE_MAX
                else -> runCatching { valueOf(raw) }.getOrDefault(DEFAULT)
            }
        }
    }
}

enum class MountMotionType {
    IDLE,
    GOTO,
    HOME,
    RA_MOVE,
    SOLAR_SWEEP,
    MANUAL,
    PLANET_TRACKING
}

data class MountMotionState(
    val type: MountMotionType = MountMotionType.IDLE,
    val label: String = "",
    val isStopping: Boolean = false,
    val slewing: Boolean = false,
    val holdStop: Boolean = false,
    val manualDirection: MountDirection? = null,
    val ownerToken: String? = null
) {
    val isActive: Boolean get() = type != MountMotionType.IDLE
    fun permitsManualRelease(direction: MountDirection?) = type == MountMotionType.MANUAL &&
        (direction == null || direction == manualDirection)

    val showsGlobalStop: Boolean
        get() = when (type) {
            MountMotionType.IDLE, MountMotionType.MANUAL -> false
            MountMotionType.GOTO -> holdStop || slewing
            else -> isActive
        }

    companion object {
        val Idle = MountMotionState()
    }
}
