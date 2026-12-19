package com.indigo.mobileobservatory.astro

enum class OpticsTrainId {
    PRIMARY,
    SECONDARY;

    fun prefValue(): String = if (this == PRIMARY) "primary" else "secondary"

    companion object {
        fun fromPref(value: String?): OpticsTrainId =
            if (value == "primary") PRIMARY else SECONDARY
    }
}
