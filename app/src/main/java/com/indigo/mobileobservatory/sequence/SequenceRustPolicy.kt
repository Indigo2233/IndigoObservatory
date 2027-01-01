package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.domain.observatoryBoolean
import com.indigo.mobileobservatory.domain.observatoryDouble
import com.indigo.mobileobservatory.domain.observatoryInt
import com.indigo.mobileobservatory.domain.observatoryObject
import com.indigo.mobileobservatory.domain.observatoryString
import org.json.JSONArray
import org.json.JSONObject

internal data class SequenceNodeDecision(
    val className: String,
    val kind: String,
    val knownCondition: Boolean,
    val knownTrigger: Boolean,
    val unsupportedExpression: Boolean,
    val attempts: Int,
    val errorBehavior: Int
) {
    val isContainer: Boolean get() = kind == "container" || kind == "parallel"
}

internal data class SequenceLimitDecision(
    val allows: Boolean,
    val unavailable: String?
)

internal data class SequenceContainerDecision(
    val allows: Boolean,
    val unknownCondition: String?,
    val unavailable: String?
)

internal data class SequenceTriggerEntry(
    val node: NinaNode,
    val status: String,
    val lightCount: Int,
    val meridianFired: Boolean,
    val hfrSample: SequenceHfrSample? = null
)

internal data class SequenceTriggerPlan(
    val unknown: List<Int>,
    val unsupportedExpression: List<Int>,
    val due: List<Int>,
    val hfrUpdates: Map<Int, SequenceHfrUpdate>
)

internal data class SequenceTriggerRunner(
    val present: Boolean,
    val classNames: List<String>
)

/**
 * Stateless sequence policy backed by the Rust observatory domain.
 *
 * Kotlin keeps the mutable execution state and supplies snapshots. Rust returns the next
 * deterministic decision. Device access, coroutines, persistence, and STOP control remain in
 * Kotlin.
 */
internal object SequenceRustPolicy {
    fun classifyNode(node: NinaNode): SequenceNodeDecision {
        val value = call("classifyNode") { put("node", node.toRustJson()) }.observatoryObject()
            ?: throw IllegalStateException("Rust sequence classification returned no object")
        return SequenceNodeDecision(
            className = value.getString("className"),
            kind = value.getString("kind"),
            knownCondition = value.getBoolean("knownCondition"),
            knownTrigger = value.getBoolean("knownTrigger"),
            unsupportedExpression = value.getBoolean("unsupportedExpression"),
            attempts = value.getInt("attempts"),
            errorBehavior = value.getInt("errorBehavior")
        )
    }

    fun knownCondition(className: String): Boolean =
        call("knownCondition") {
            put("node", JSONObject().put("\$type", className))
        }.observatoryBoolean() ?: false

    fun knownTrigger(className: String): Boolean =
        call("knownTrigger") {
            put("node", JSONObject().put("\$type", className))
        }.observatoryBoolean() ?: false

    fun isContainer(className: String): Boolean =
        call("isContainer") { put("className", className) }.observatoryBoolean() ?: false

    fun loopAllows(condition: NinaNode, completed: Int): Boolean =
        call("loopAllows") {
            put("node", condition.toRustJson())
            put("completed", completed)
        }.observatoryBoolean() ?: false

    fun limitAllows(
        condition: NinaNode,
        signals: SequenceSignals,
        startedAtMillis: Long,
        deadlineMillis: Long? = null
    ): SequenceLimitDecision {
        val value = call("limitAllows") {
            put("node", condition.toRustJson())
            put("signals", signals.toRustJson(deadlineMillis))
            put("startedAtMillis", startedAtMillis)
        }.observatoryObject()
            ?: throw IllegalStateException("Rust sequence limit decision returned no object")
        return SequenceLimitDecision(
            allows = value.getBoolean("allows"),
            unavailable = value.opt("unavailable").observatoryString()
        )
    }

    fun compareOrdered(value: Double, threshold: Double, comparator: Int): Boolean =
        call("compareOrdered") {
            put("value", value)
            put("threshold", threshold)
            put("comparator", comparator)
        }.observatoryBoolean() ?: false

    fun altitudeComparator(condition: NinaNode): Int =
        call("altitudeComparator") { put("node", condition.toRustJson()) }
            .observatoryInt()
            ?: throw IllegalStateException("Rust sequence altitude comparator returned no integer")

    fun altitudeOffset(condition: NinaNode): Double =
        call("altitudeOffset") { put("node", condition.toRustJson()) }
            .observatoryDouble()
            ?: throw IllegalStateException("Rust sequence altitude offset returned no number")

    fun aboveHorizonOffset(condition: NinaNode): Double =
        call("aboveHorizonOffset") { put("node", condition.toRustJson()) }
            .observatoryDouble()
            ?: throw IllegalStateException("Rust sequence above-horizon offset returned no number")

    fun insertedInstructions(trigger: NinaNode, settings: SequenceSettings): List<String> {
        val array = call("insertedInstructions") {
            put("node", trigger.toRustJson())
            put("settings", settings.toRustJson())
        } as? JSONArray ?: throw IllegalStateException("Rust inserted instructions returned no array")
        return List(array.length()) { array.getString(it) }
    }

    fun triggerRunner(trigger: NinaNode): SequenceTriggerRunner {
        val value = call("triggerRunner") { put("node", trigger.toRustJson()) }.observatoryObject()
            ?: throw IllegalStateException("Rust trigger runner returned no object")
        val classes = value.getJSONArray("classNames")
        return SequenceTriggerRunner(
            present = value.getBoolean("present"),
            classNames = List(classes.length()) { classes.getString(it) }
        )
    }

    fun triggerPlan(
        moment: TriggerMoment,
        next: NinaNode?,
        signals: SequenceSignals,
        settings: SequenceSettings,
        triggers: List<SequenceTriggerEntry>
    ): SequenceTriggerPlan {
        val entries = JSONArray()
        triggers.forEach { entry ->
            entries.put(
                JSONObject()
                    .put("node", entry.node.toRustJson())
                    .put("status", entry.status)
                    .put("lightCount", entry.lightCount)
                    .put("meridianFired", entry.meridianFired)
                    .put("hfrSample", entry.hfrSample?.toRustJson())
            )
        }
        val value = call("triggerPlan") {
            put("moment", if (moment == TriggerMoment.Before) "before" else "after")
            if (next != null) put("next", next.toRustJson())
            put("signals", signals.toRustJson())
            put("settings", settings.toRustJson())
            put("triggers", entries)
        }.observatoryObject()
            ?: throw IllegalStateException("Rust trigger plan returned no object")
        return SequenceTriggerPlan(
            unknown = value.getJSONArray("unknown").toIntList(),
            unsupportedExpression = value.getJSONArray("unsupportedExpression").toIntList(),
            due = value.getJSONArray("due").toIntList(),
            hfrUpdates = buildMap {
                val updates = value.getJSONArray("hfrUpdates")
                for (i in 0 until updates.length()) {
                    val update = updates.getJSONObject(i)
                    put(update.getInt("index"), SequenceHfrUpdate(
                        update.getJSONObject("windows"), update.getJSONObject("pending"),
                        if (update.isNull("source")) null else update.getString("source")
                    ))
                }
            }
        )
    }

    fun canContinue(containers: List<ContainerSnapshot>): SequenceContainerDecision {
        val values = JSONArray()
        containers.forEach { container ->
            val conditions = JSONArray()
            container.conditions.forEach { condition ->
                val value = JSONObject()
                    .put("node", condition.node.toRustJson())
                    .put("status", condition.status)
                if (condition.className == "LoopCondition") {
                    value.put("completedIterations", condition.completedIterations)
                } else {
                    value.put("signals", condition.signals.toRustJson(condition.deadlineMillis))
                }
                condition.deadlineMillis?.let { value.put("deadlineMillis", it) }
                conditions.put(value)
            }
            values.put(
                JSONObject()
                    .put("iterations", container.iterations)
                    .put("startedAtMillis", container.startedAtMillis)
                    .put("conditions", conditions)
            )
        }
        val value = call("canContinue") { put("containers", values) }.observatoryObject()
            ?: throw IllegalStateException("Rust container decision returned no object")
        return SequenceContainerDecision(
            allows = value.getBoolean("allows"),
            unknownCondition = value.opt("unknown").observatoryString(),
            unavailable = value.opt("unavailable").observatoryString()
        )
    }

    fun nextChild(statuses: List<String>): Int? =
        call("nextChild") { put("statuses", JSONArray(statuses)) }.observatoryInt()

    fun errorOutcome(node: NinaNode): String =
        call("errorOutcome") { put("node", node.toRustJson()) }.observatoryString()
            ?: throw IllegalStateException("Rust sequence error outcome returned no value")

    fun meridianFlipDue(minutesToMeridian: Double, settings: SequenceSettings): Boolean =
        call("meridianFlipDue") {
            put("minutesToMeridian", minutesToMeridian)
            put("settings", settings.toRustJson())
        }.observatoryBoolean() ?: false

    fun meridianWindowOpen(minutesToMeridian: Double, settings: SequenceSettings): Boolean =
        call("meridianWindowOpen") {
            put("minutesToMeridian", minutesToMeridian)
            put("settings", settings.toRustJson())
        }.observatoryBoolean() ?: false

    fun equatorialSeparationArcmin(
        raHours1: Double,
        decDeg1: Double,
        raHours2: Double,
        decDeg2: Double
    ): Double =
        call("equatorialSeparation") {
            put("raHours1", raHours1)
            put("decDeg1", decDeg1)
            put("raHours2", raHours2)
            put("decDeg2", decDeg2)
        }.observatoryDouble()
            ?: throw IllegalStateException("Rust equatorial separation returned no number")

    fun nextIsLight(node: NinaNode?): Boolean {
        node ?: return false
        return call("nextIsLight") { put("node", node.toRustJson()) }
            .observatoryBoolean() ?: false
    }

    fun noteLight(triggers: List<Pair<NinaNode, Int>>): List<Int> {
        val entries = JSONArray()
        triggers.forEach { (node, count) ->
            entries.put(JSONObject().put("node", node.toRustJson()).put("lightCount", count))
        }
        return call("noteLight") { put("triggers", entries) }
            .let { value -> (value as? JSONArray)?.toIntList() }
            ?: throw IllegalStateException("Rust trigger light counts returned no array")
    }

    private fun call(action: String, build: JSONObject.() -> Unit): Any? =
        callObservatoryDomain("sequence.evaluate", JSONObject().put("action", action).apply(build))
}

internal data class ContainerSnapshot(
    val iterations: Int,
    val startedAtMillis: Long,
    val conditions: List<ConditionSnapshot>
)

internal data class ConditionSnapshot(
    val node: NinaNode,
    val status: String,
    val completedIterations: Int,
    val signals: SequenceSignals,
    val deadlineMillis: Long?
) {
    val className: String get() = node.className
}

internal fun SequenceSettings.toRustJson(): JSONObject = JSONObject()
    .put("minutesAfterMeridian", minutesAfterMeridian)
    .put("maxMinutesAfterMeridian", maxMinutesAfterMeridian)
    .put("pauseTimeBeforeMeridian", pauseTimeBeforeMeridian)
    .put("recenterAfterFlip", recenterAfterFlip)
    .put("autofocusAfterFlip", autofocusAfterFlip)
    .put("settleTimeSeconds", settleTimeSeconds)
    .put("ditherPixels", ditherPixels)

internal fun SequenceSignals.toRustJson(deadlineMillis: Long? = null): JSONObject =
    JSONObject().apply {
        put("nowMillis", nowMillis)
        rustNumber("altitudeDeg", altitudeDeg)
        altitudeRising?.let { put("altitudeRising", it) }
        rustNumber("minutesToMeridian", minutesToMeridian)
        rustNumber("temperatureC", temperatureC)
        filterName?.let { put("filterName", it) }
        rustNumber("sunAltitudeDeg", sunAltitudeDeg)
        rustNumber("moonAltitudeDeg", moonAltitudeDeg)
        rustNumber("moonIlluminationPct", moonIlluminationPct)
        rustNumber("minutesSinceAutofocus", minutesSinceAutofocus)
        rustNumber("temperatureAtAutofocus", temperatureAtAutofocus)
        filterAtAutofocus?.let { put("filterAtAutofocus", it) }
        rustNumber("azimuthDeg", azimuthDeg)
        rustNumber("horizonAltitudeDeg", horizonAltitudeDeg)
        deadlineMillis?.let { put("timeDeadlineMillis", it) }
    }

private fun SequenceHfrSample.toRustJson(): JSONObject = JSONObject().apply {
    put("measurement", frame.measurement)
    put("filterKnown", frame.filterKnown)
    put("bin", frame.acquisition?.bin ?: 1)
    put("nextBin", nextBin)
    put("filter", frame.hfrFilterKey ?: JSONObject.NULL)
    put("frameId", frame.frameId)
    rustNumber("value", frame.hfr)
    put("windows", windows)
    put("pending", pending)
}

private fun JSONObject.rustNumber(name: String, value: Double?) {
    value ?: return
    put(
        name,
        when {
            value.isFinite() -> value
            value.isNaN() -> "NaN"
            value > 0.0 -> "Infinity"
            else -> "-Infinity"
        }
    )
}

private fun NinaNode.toRustJson(): JSONObject = runtimeJson()

private fun JSONArray.toIntList(): List<Int> = List(length()) { getInt(it) }
