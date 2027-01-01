package com.indigo.mobileobservatory.sequence

import org.json.JSONObject

internal const val HFR_TRIGGER = "AutofocusAfterHFRIncreaseTrigger"

internal data class SequenceHfrSample(
    val frame: SessionFrame, val windows: JSONObject, val pending: JSONObject, val nextBin: Int
)
internal data class SequenceHfrUpdate(val windows: JSONObject, val pending: JSONObject, val source: String?)

/** The triggering frame may precede the latest exposure when filters rotate. Recheck both at dispatch. */
internal class SequenceHfrDecision(
    val due: List<Int>,
    val frame: SessionFrame,
    filterName: String?,
    val precedingFrameId: String = frame.frameId,
    // A rotating sequence is still on the previous LIGHT's layout before the upcoming exposure.
    val dispatchSignature: String? = frame.opticalSignature
) {
    private val originalFilter = filterName
    val originalSlot = originalFilter?.substringBefore(':')?.toIntOrNull()
    private var train: String? = null
    fun matchesTrain(current: String?) = train != null && train == current
    var filterName = filterName
        private set
    // A later restore is allowed across only this runner's own successful sweep.
    var committedSegment: Int? = null
        private set

    // A verification LIGHT can advance the frame cursor after AF. Permit only
    // the paired return to the original slot while we still own the intermediate one.
    fun restoresFilter(name: String, slot: Int?, current: String?): Boolean {
        val original = originalFilter ?: return false
        if (filterName == original || current != filterName) return false
        return if (name.isNotBlank()) name.equals(original.substringAfter(':'), ignoreCase = true)
        else slot != null && slot == original.substringBefore(':').toIntOrNull()
    }

    fun switchedFilter(verifiedKey: String, trainSignature: String) {
        filterName = verifiedKey
        train = trainSignature
    }
    fun committedFocus(segment: Int) { committedSegment = segment }
}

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
        val bin: Int,
        val version: Int
    )

    // Only the on-time decisions for filters not yet revisited. Keep a reference
    // to each named frame, never scan history or retain the image itself.
    private class Deferred(val scope: Scope, val pending: JSONObject, val frames: Map<String, SessionFrame>) {
        fun continues(key: Scope, frame: SessionFrame): Boolean {
            if (scope == key) return true
            if (scope.target !== key.target || scope.version != key.version || scope.bin == key.bin) return false
            // Crossing a bin boundary must have been witnessed by the same camera
            // under the capture lock. Do not bridge an unrelated layout change.
            if (scope.opticalSignature != (frame.hfrLayoutBeforeBinChange ?: key.opticalSignature)) return false
            return frames.values.none {
                (it.acquisition?.bin ?: 1) == key.bin && it.opticalSignature != key.opticalSignature
            }
        }
    }

    private val windows = mutableMapOf<Scope, JSONObject>()
    private val consumed = mutableSetOf<String>()
    private var latest: Light? = null
    private var preparedFor: NinaNode? = null
    private var deferred = emptyMap<NinaNode, Deferred>()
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

    fun resetWindow() {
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
        val bin = frame.acquisition?.bin ?: 1
        val binning = (next.fields["Binning"] as? NinaValue.Obj)?.node
        val nextBin = binning?.intField("X") ?: 1
        if (bin < 1 || nextBin < 1 || (binning?.intField("Y") ?: nextBin) != nextBin) return emptyMap()
        fun scope(trigger: NinaNode) = Scope(trigger, target, signature, bin, frame.measurementVersion)
        val continuing = previous.filter { (trigger, pending) -> pending.continues(scope(trigger), frame) }
        val samples = entries.map { entry ->
            if (entry.node !in light.triggers) entry else {
                val key = scope(entry.node)
                entry.copy(hfrSample = SequenceHfrSample(
                    frame, windows[key] ?: JSONObject(), continuing[entry.node]?.pending ?: JSONObject(), nextBin
                ))
            }
        }
        val filter = world.hfrFilterKey()
        val result = SequenceRustPolicy.triggerPlan(
            TriggerMoment.Before, next, SequenceSignals(filterName = filter), settings, samples
        )
        val carry = mutableMapOf<NinaNode, Deferred>()
        val decisions = mutableMapOf<Int, SequenceHfrDecision>()
        for ((index, update) in result.hfrUpdates) {
            val key = scope(entries[index].node)
            windows[key] = update.windows
            fun resolve(id: String) = if (id == frame.frameId) frame else continuing[key.trigger]?.frames?.get(id)
            if (update.pending.length() > 0) {
                val retained = buildMap {
                    for (name in update.pending.keys()) {
                        val id = update.pending.getString(name)
                        resolve(id)?.let { put(id, it) }
                    }
                }
                carry[key.trigger] = Deferred(key, update.pending, retained)
            }
            update.source?.let(::resolve)?.let { source ->
                decisions[index] = SequenceHfrDecision(result.due, source, filter, frame.frameId, signature)
            }
        }
        preparedFor = next
        deferred = carry
        return decisions
    }
}
