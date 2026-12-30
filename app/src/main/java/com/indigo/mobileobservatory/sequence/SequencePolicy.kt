package com.indigo.mobileobservatory.sequence

data class SequenceSignals(
    val nowMillis: Long = 0L,
    val altitudeDeg: Double? = null,
    val altitudeRising: Boolean? = null,
    val minutesToMeridian: Double? = null,
    val temperatureC: Double? = null,
    val lastHfr: Double? = null,
    val filterName: String? = null,
    val sunAltitudeDeg: Double? = null,
    val moonAltitudeDeg: Double? = null,
    val moonIlluminationPct: Double? = null,
    val minutesSinceAutofocus: Double = Double.POSITIVE_INFINITY,
    val temperatureAtAutofocus: Double? = null,
    val filterAtAutofocus: String? = null,
    val hfrAtAutofocus: Double? = null,
    val azimuthDeg: Double? = null,
    val horizonAltitudeDeg: Double? = null
)

enum class TriggerMoment { Before, After }

class TriggerMemory {
    val meridianFired = mutableSetOf<NinaNode>()
    private val lights = mutableMapOf<NinaNode, Int>()

    fun clear() {
        lights.clear()
        meridianFired.clear()
    }

    fun noteLight(triggers: List<NinaNode>) {
        if (triggers.isEmpty()) return
        val counts = SequenceRustPolicy.noteLight(triggers.map { it to lightCount(it) })
        triggers.indices.forEach { index -> lights[triggers[index]] = counts[index] }
    }

    fun lightCount(trigger: NinaNode): Int = lights[trigger] ?: 0

    fun fired(trigger: NinaNode) {
        lights.remove(trigger)
        if (trigger.className == "MeridianFlipTrigger") meridianFired += trigger
    }

    fun resetInterval(className: String) {
        lights.keys.removeAll { it.className == className }
    }
}

fun knownCondition(className: String): Boolean = SequenceRustPolicy.knownCondition(className)

fun knownTrigger(className: String): Boolean = SequenceRustPolicy.knownTrigger(className)

fun loopAllows(condition: NinaNode, completed: Int): Boolean =
    SequenceRustPolicy.loopAllows(condition, completed)

fun limitAllows(condition: NinaNode, signals: SequenceSignals, startedAtMillis: Long): Boolean =
    SequenceRustPolicy.limitAllows(condition, signals, startedAtMillis).allows

fun compareOrdered(value: Double, threshold: Double, comparator: Int): Boolean =
    SequenceRustPolicy.compareOrdered(value, threshold, comparator)

fun altitudeComparator(condition: NinaNode): Int = SequenceRustPolicy.altitudeComparator(condition)

fun altitudeOffset(condition: NinaNode): Double = SequenceRustPolicy.altitudeOffset(condition)

fun aboveHorizonOffset(node: NinaNode): Double = SequenceRustPolicy.aboveHorizonOffset(node)

fun insertedInstructions(trigger: NinaNode, settings: SequenceSettings = SequenceSettings()): List<String> =
    SequenceRustPolicy.insertedInstructions(trigger, settings)

fun triggerRunnerItems(trigger: NinaNode): List<NinaNode> {
    require(!trigger.hasUnreadableTriggerRunner()) { "sequence_center_invalid" }
    val runner = SequenceRustPolicy.triggerRunner(trigger)
    val items = trigger.triggerInstructions()
    require(runner.present == items.isNotEmpty() && runner.classNames == items.map { it.className }) {
        "sequence_center_invalid"
    }
    return items
}

internal fun nextIsLight(next: NinaNode?): Boolean =
    SequenceRustPolicy.nextIsLight(next)
