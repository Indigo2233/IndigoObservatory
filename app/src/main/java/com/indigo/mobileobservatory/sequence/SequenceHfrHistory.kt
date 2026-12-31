package com.indigo.mobileobservatory.sequence

import org.json.JSONObject

internal const val HFR_TRIGGER = "AutofocusAfterHFRIncreaseTrigger"

internal data class SequenceHfrSample(val frame: SessionFrame, val windows: JSONObject, val pending: JSONObject)
internal data class SequenceHfrUpdate(val windows: JSONObject, val pending: JSONObject, val source: String?)

/** The triggering frame may precede the latest exposure when filters rotate. Recheck both at dispatch. */
internal class SequenceHfrDecision(
    val due: List<Int>,
    val frame: SessionFrame,
    val filterName: String?,
    val precedingFrameId: String = frame.frameId
)

/**
 * Only a successful LIGHT grants a single read of its own result. Rust owns
 * grouping, trend windows and the choice of a ready result for the next filter.
 * A late completion or a history refresh cannot grant another read.
 */
internal class SequenceHfrHistory {
    private class Light(val target: NinaNode?, val triggers: Set<NinaNode>)

    // NinaNode uses identity: duplicate imported IDs or target names must not
    // merge two distinct trigger instances or parallel target containers.
    private data class Scope(
        val trigger: NinaNode,
        val target: NinaNode?,
        val opticalSignature: String,
        val version: Int
    )

    // Only the on-time decisions for filters not yet revisited. Keep a reference
    // to each named frame, never scan history or retain the image itself.
    private class Deferred(val pending: JSONObject, val frames: Map<String, SessionFrame>)

    private val windows = mutableMapOf<Scope, JSONObject>()
    private val consumed = mutableSetOf<String>()
    private var latest: Light? = null
    private var preparedFor: NinaNode? = null
    private var deferred = emptyMap<Scope, Deferred>()
    var focusSegment = 0
        private set

    fun clear() {
        resetWindow()
        consumed.clear()
        focusSegment = 0
    }

    fun focused(committed: Int) {
        resetWindow()
        focusSegment = committed
    }

    private fun resetWindow() {
        latest = null
        preparedFor = null
        deferred = emptyMap()
        windows.clear()
    }

    fun beforeExposure(node: NinaNode) {
        latest = null
        if (preparedFor !== node) deferred = emptyMap()
        preparedFor = null
    }

    fun noteLight(target: NinaNode?, triggers: List<NinaNode>) {
        latest = Light(target, triggers.filterTo(mutableSetOf()) { it.className == HFR_TRIGGER })
    }

    suspend fun plan(
        port: SequenceDevicePort,
        world: SequenceWorld,
        next: NinaNode,
        target: NinaNode?,
        settings: SequenceSettings,
        entries: List<SequenceTriggerEntry>
    ): Map<Int, SequenceHfrDecision> {
        // Only an uninterrupted chain of committed, timely measurements can
        // carry a deferred decision. A gap keeps the baseline but expires actions.
        val previous = deferred
        deferred = emptyMap()
        preparedFor = null
        val light = latest ?: return emptyMap()
        latest = null
        if (light.target !== target || entries.none { it.node in light.triggers && it.status != "SKIPPED" }) {
            return emptyMap()
        }
        val segment = focusSegment
        val frame = port.hfrFrameBeforeLight(next, target) ?: return emptyMap()
        // Mark non-ready and invalid rows consumed as well. Re-polling them
        // after the decision would let a late result move the focuser.
        if (frame.frameId.isBlank() || !consumed.add(frame.frameId) || frame.decisionMissed ||
            !frame.available || !frame.imageType.equals("LIGHT", ignoreCase = true) ||
            frame.focusSegment != segment || focusSegment != segment ||
            frame.measurementVersion <= 0 || frame.acquisition?.simulated == true
        ) return emptyMap()
        val signature = frame.opticalSignature?.takeIf { it.isNotBlank() } ?: return emptyMap()
        fun scope(trigger: NinaNode) = Scope(trigger, target, signature, frame.measurementVersion)
        val samples = entries.map { entry ->
            if (entry.node !in light.triggers) entry else {
                val key = scope(entry.node)
                entry.copy(hfrSample = SequenceHfrSample(
                    frame, windows[key] ?: JSONObject(), previous[key]?.pending ?: JSONObject()
                ))
            }
        }
        val filter = world.hfrFilterKey()
        val result = SequenceRustPolicy.triggerPlan(
            TriggerMoment.Before, next, SequenceSignals(filterName = filter), settings, samples
        )
        val carry = mutableMapOf<Scope, Deferred>()
        val decisions = mutableMapOf<Int, SequenceHfrDecision>()
        for ((index, update) in result.hfrUpdates) {
            val key = scope(entries[index].node)
            windows[key] = update.windows
            fun resolve(id: String) = if (id == frame.frameId) frame else previous[key]?.frames?.get(id)
            if (update.pending.length() > 0) {
                val retained = buildMap {
                    for (name in update.pending.keys()) {
                        val id = update.pending.getString(name)
                        resolve(id)?.let { put(id, it) }
                    }
                }
                carry[key] = Deferred(update.pending, retained)
            }
            update.source?.let(::resolve)?.let { source ->
                decisions[index] = SequenceHfrDecision(result.due, source, filter, frame.frameId)
            }
        }
        preparedFor = next
        deferred = carry
        return decisions
    }
}
