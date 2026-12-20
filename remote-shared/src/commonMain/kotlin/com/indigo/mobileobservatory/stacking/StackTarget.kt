package com.indigo.mobileobservatory.stacking

/** The object being stacked, independent of whether frames arrive live or from a recording. */
enum class StackTarget { DEEP_SKY, PLANETARY }

enum class LiveStackPhase { EMPTY, RUNNING, PAUSING, PAUSED, RESET_REQUIRED, FAILED, CLOSED }
