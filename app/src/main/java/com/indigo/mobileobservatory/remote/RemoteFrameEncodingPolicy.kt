package com.indigo.mobileobservatory.remote

internal const val REMOTE_FRAME_DEMAND_TTL_MS = 5_000L

internal data class RemoteFrameEncodingPlan(
    val shouldEncode: Boolean,
    val intervalMs: Long?,
    val previewDemand: Boolean,
    val liveDemand: Boolean,
    val livePausedForThermal: Boolean
)

/**
 * Host-side cadence policy for remote JPEG frames. Ordinary preview requests
 * are short-lived demand; an active Live broadcast creates demand only for
 * its public sources. Live is capped at 1 FPS and yields before preview when
 * the device thermal status rises.
 */
internal object RemoteFrameEncodingPolicy {
    private val frameKinds = setOf("main", "stack", "guide")

    fun isFrameKind(kind: String): Boolean = kind in frameKinds

    fun previewIntervalMs(thermalStatus: Int): Long = when {
        thermalStatus >= 5 -> 5_000L
        thermalStatus >= 4 -> 2_500L
        thermalStatus >= 3 -> 1_000L
        else -> 500L
    }

    fun liveIntervalMs(thermalStatus: Int): Long? = when {
        thermalStatus >= 4 -> null
        thermalStatus >= 3 -> 2_000L
        else -> 1_000L
    }

    fun previewFps(thermalStatus: Int): Double =
        1_000.0 / previewIntervalMs(thermalStatus).toDouble()

    fun previewRenderFps(
        localUiVisible: Boolean,
        previewDemand: Boolean,
        thermalStatus: Int
    ): Int = when {
        localUiVisible -> 30
        previewDemand && thermalStatus < 3 -> 3
        previewDemand -> 2
        else -> 1
    }

    fun plan(
        thermalStatus: Int,
        previewDemand: Boolean,
        liveDemand: Boolean
    ): RemoteFrameEncodingPlan {
        val previewInterval = previewIntervalMs(thermalStatus)
        val liveInterval = liveIntervalMs(thermalStatus)
        if (!previewDemand && !liveDemand) {
            return RemoteFrameEncodingPlan(
                shouldEncode = false,
                intervalMs = null,
                previewDemand = false,
                liveDemand = false,
                livePausedForThermal = false
            )
        }
        if (previewDemand && liveDemand) {
            val livePaused = liveInterval == null
            return RemoteFrameEncodingPlan(
                shouldEncode = true,
                intervalMs = if (liveInterval == null) {
                    previewInterval
                } else {
                    maxOf(previewInterval, liveInterval)
                },
                previewDemand = true,
                liveDemand = true,
                livePausedForThermal = livePaused
            )
        }
        if (previewDemand) {
            return RemoteFrameEncodingPlan(
                shouldEncode = true,
                intervalMs = previewInterval,
                previewDemand = true,
                liveDemand = false,
                livePausedForThermal = false
            )
        }
        if (liveInterval == null) {
            return RemoteFrameEncodingPlan(
                shouldEncode = false,
                intervalMs = null,
                previewDemand = false,
                liveDemand = true,
                livePausedForThermal = true
            )
        }
        return RemoteFrameEncodingPlan(
            shouldEncode = true,
            intervalMs = liveInterval,
            previewDemand = false,
            liveDemand = true,
            livePausedForThermal = false
        )
    }
}

/**
 * Records the last direct image request for each preview channel. Status
 * polling does not touch this tracker.
 */
internal class RemoteFrameDemandTracker(
    private val ttlMs: Long = REMOTE_FRAME_DEMAND_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val lastRequestAtMs = mutableMapOf<String, Long>()

    /**
     * Records a direct frame request and slides its expiry window. Returns
     * true when the channel transitioned from inactive to active demand.
     */
    fun record(kind: String, nowMs: Long = clock()): Boolean {
        if (!RemoteFrameEncodingPolicy.isFrameKind(kind)) return false
        synchronized(lock) {
            val wasActive = isActiveLocked(kind, nowMs)
            val previous = lastRequestAtMs[kind]
            if (previous == null || nowMs > previous) lastRequestAtMs[kind] = nowMs
            return !wasActive
        }
    }

    fun isActive(kind: String, nowMs: Long = clock()): Boolean {
        if (!RemoteFrameEncodingPolicy.isFrameKind(kind)) return false
        synchronized(lock) {
            return isActiveLocked(kind, nowMs)
        }
    }

    fun hasAnyActive(nowMs: Long = clock()): Boolean {
        synchronized(lock) {
            return lastRequestAtMs.keys.any { isActiveLocked(it, nowMs) }
        }
    }

    fun pruneExpired(nowMs: Long = clock()) {
        synchronized(lock) {
            lastRequestAtMs.entries.removeIf { !isActiveLocked(it.key, nowMs) }
        }
    }

    fun clear() {
        synchronized(lock) {
            lastRequestAtMs.clear()
        }
    }

    private fun isActiveLocked(kind: String, nowMs: Long): Boolean {
        val last = lastRequestAtMs[kind] ?: return false
        val elapsed = nowMs - last
        return elapsed >= 0L && elapsed <= ttlMs.coerceAtLeast(0L)
    }
}

/**
 * Allows at most one in-flight encode per channel and enforces the cadence
 * required by the current preview/Live/thermal plan. Multiple clients share
 * the published cache instead of starting independent encodes.
 */
internal class RemoteFrameEncodeGate(
    private val clock: () -> Long = System::currentTimeMillis
) {
    private data class State(
        var lastStartedAtMs: Long? = null,
        var inFlight: Boolean = false
    )

    private val lock = Any()
    private val states = mutableMapOf<String, State>()

    fun tryStart(
        kind: String,
        plan: RemoteFrameEncodingPlan,
        nowMs: Long = clock()
    ): Boolean {
        if (!RemoteFrameEncodingPolicy.isFrameKind(kind) || !plan.shouldEncode) return false
        val interval = plan.intervalMs ?: return false
        if (interval <= 0L) return false
        synchronized(lock) {
            val state = states.getOrPut(kind) { State() }
            if (state.inFlight) return false
            val last = state.lastStartedAtMs
            if (last != null) {
                val elapsed = nowMs - last
                if (elapsed < 0L || elapsed < interval) return false
            }
            state.inFlight = true
            state.lastStartedAtMs = nowMs
            return true
        }
    }

    fun remainingMs(kind: String, plan: RemoteFrameEncodingPlan): Long = synchronized(lock) {
        val last = states[kind]?.lastStartedAtMs ?: return 0L
        val interval = plan.intervalMs ?: return 0L
        (interval - (clock() - last)).coerceIn(0L, interval)
    }

    fun finish(kind: String) {
        synchronized(lock) {
            states[kind]?.inFlight = false
        }
    }

    fun clear() {
        synchronized(lock) {
            states.clear()
        }
    }
}
