package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.mount.MountMotionStopped

import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SequencePhase {
    Idle,
    Running,
    Paused,
    Completed,
    Stopped,
    Interrupted,
    Failed
}

data class SequenceRunState(
    val phase: SequencePhase,
    val currentClassName: String? = null,
    val message: String? = null,
    val framesDone: Int = 0,
    val currentNodeId: String? = null,
    val nodeStatus: Map<String, String> = emptyMap()
)

/** Inherited target for this invocation of a trigger, including parallel or nested runners. */
internal class SequenceTriggerTarget(
    val dso: NinaNode?,
    val hfrDecision: SequenceHfrDecision? = null
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SequenceTriggerTarget>
}

interface SequenceDevicePort {
    suspend fun execute(instruction: NinaNode, className: String)
    suspend fun measurePointing(trigger: NinaNode): Pair<Double, Double>? = null

    /** Latest committed exposure matching this run and optical path. Never search backwards for a valid value. */
    suspend fun hfrFrameBeforeLight(next: NinaNode, target: NinaNode?): SessionFrame? = null

    /** Runtime-owned count. A successful sweep can be committed before its checkpoint
     * returns to the monitor. Ports without a persistent ledger count normal returns. */
    fun committedFocusSegment(): Int? = null
}

// A user-supplied trigger runner may contain another exposure. Its enclosing
// decision already holds the dispatch lock.
private object HfrDispatch : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<HfrDispatch>
}

private class SequenceConditionExpired : CancellationException("sequence condition expired")

class SequenceStopped : CancellationException("sequence stopped")

class SequenceSkipToEnd : CancellationException("skip to sequence end")

internal class SequenceInstructionSkipped : CancellationException("instruction skipped")

class SequenceControl {
    private val paused = AtomicBoolean(false)
    private val mountStops = AtomicLong()
    private val skip = AtomicBoolean(false)
    private var skipOwner: NinaNode? = null
    private var promptOwner: NinaNode? = null
    private var opticalInstruction: NinaNode? = null
    private val activeInstructions = linkedSetOf<NinaNode>()
    private val holdForSkip = AtomicBoolean(false)
    private val skipToEnd = AtomicBoolean(false)
    @Volatile private var stopped = false
    @Volatile private var gate: CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { it.complete(Unit) }

    val isPaused: Boolean get() = paused.get()
    val isStopped: Boolean get() = stopped
    val requiresSkip: Boolean get() = holdForSkip.get()
    internal val mountStopRevision: Long get() = mountStops.get()

    internal fun pauseForMountStop() {
        synchronized(this) {
            pause()
            mountStops.incrementAndGet()
        }
    }

    fun pause() {
        synchronized(this) {
            if (stopped || skipToEnd.get() || paused.get()) return
            gate = CompletableDeferred()
            paused.set(true)
        }
    }

    fun resume() {
        synchronized(this) {
            if (holdForSkip.get()) return
            if (!paused.compareAndSet(true, false)) return
            gate.complete(Unit)
        }
    }

    fun requestSkip() {
        synchronized(this) {
            skipOwner = promptOwner ?: opticalInstruction ?: activeInstructions.lastOrNull()
            skip.set(true)
            holdForSkip.set(false)
            if (paused.compareAndSet(true, false)) gate.complete(Unit)
        }
    }

    internal fun instructionStarted(node: NinaNode) = synchronized(this) {
        activeInstructions.add(node)
    }

    internal fun instructionFinished(node: NinaNode) = synchronized(this) {
        activeInstructions.remove(node)
        if (skipOwner === node) {
            skipOwner = null
            skip.set(false)
        }
    }

    fun requestSkipToEnd() {
        synchronized(this) {
            skipToEnd.set(true)
            holdForSkip.set(false)
            if (paused.compareAndSet(true, false)) gate.complete(Unit)
        }
    }

    fun stop() {
        synchronized(this) {
            stopped = true
            holdForSkip.set(false)
            if (paused.compareAndSet(true, false)) gate.complete(Unit)
        }
    }

    suspend fun checkpoint() {
        while (true) {
            val waiting = synchronized(this) {
                if (stopped) throw SequenceStopped()
                if (skipToEnd.get()) throw SequenceSkipToEnd()
                if (paused.get()) gate else return
            }
            waiting.await()
        }
    }

    internal fun canDispatch(node: NinaNode): Boolean = synchronized(this) {
        if (stopped) throw SequenceStopped()
        if (skipToEnd.get()) throw SequenceSkipToEnd()
        if (consumeSkip(node)) throw SequenceInstructionSkipped()
        !paused.get()
    }

    internal fun beginOpticalInstruction(node: NinaNode): Boolean = synchronized(this) {
        if (!canDispatch(node)) return false
        opticalInstruction = node
        true
    }

    internal fun endOpticalInstruction() {
        synchronized(this) { opticalInstruction = null }
    }

    internal fun skipPending(node: NinaNode): Boolean = synchronized(this) {
        skip.get() && (skipOwner == null || skipOwner === node)
    }

    fun consumeSkip(node: NinaNode): Boolean = consumeSkip(node) { }

    internal fun consumeSkip(node: NinaNode, onSkip: () -> Unit): Boolean = synchronized(this) {
        val skipped = (skipOwner == null || skipOwner === node) && skip.compareAndSet(true, false)
        if (skipped) onSkip()
        skipped
    }

    internal fun setPromptOwner(node: NinaNode?) = synchronized(this) { promptOwner = node }

    fun peekSkipToEnd(): Boolean = skipToEnd.get()

    fun clearSkipToEnd() {
        skipToEnd.set(false)
    }

    fun reset() {
        synchronized(this) {
            paused.set(false)
            skip.set(false)
            skipOwner = null
            promptOwner = null
            opticalInstruction = null
            activeInstructions.clear()
            holdForSkip.set(false)
            skipToEnd.set(false)
            stopped = false
            gate = CompletableDeferred<Unit>().also { it.complete(Unit) }
        }
    }

    fun holdUntilSkipped() {
        synchronized(this) {
            if (stopped || skipToEnd.get() || skip.get()) return
            holdForSkip.set(true)
            if (!paused.get()) {
                gate = CompletableDeferred()
                paused.set(true)
            }
        }
    }
}

class GuideLost : Exception("guide lost")

class DeviceUnavailable(message: String) : Exception(message)

private class AltitudeUnavailable(message: String) : Exception(message)

class SequenceStorageFailure(cause: Exception) : Exception(cause.message, cause)

class SequenceEngine(
    private val port: SequenceDevicePort,
    val control: SequenceControl = SequenceControl(),
    private val world: SequenceWorld = SequenceWorld.System,
    private val onState: (SequenceRunState) -> Unit = {}
) {
    private var settings = SequenceSettings()
    var state: SequenceRunState = SequenceRunState(SequencePhase.Idle)
        private set

    private val status = HashMap<NinaNode, EntityStatus>()
    private val iterations = HashMap<NinaNode, Int>()
    private val completedIterations = HashMap<NinaNode, Int>()
    private val parents = HashMap<NinaNode, NinaNode>()
    private val triggerMemory = TriggerMemory()
    private val clockDeadlines = HashMap<NinaNode, Long>()
    private val containerStartedAt = HashMap<NinaNode, Long>()
    private var lastLightTarget: NinaNode? = null
    private var framesDone = 0
    private var lastAutofocusAt = 0L
    private var temperatureAtAutofocus: Double? = null
    private var filterAtAutofocus: String? = null
    private val hfrHistory = SequenceHfrHistory()
    private val hfrDispatch = Mutex()
    private val runnerOptics = Mutex()
    private var hfrConfigured = false
    private var runStartedAt = 0L
    private var currentNodeId: String? = null
    private var lastError: String? = null
    private val promptMutex = Mutex()

    private fun snapshotStatus(): Map<String, String> =
        status.mapNotNull { (node, value) -> node.id?.let { it to value.name } }.toMap()

    private fun snapshot(
        phase: SequencePhase,
        className: String? = null,
        message: String? = null
    ) = SequenceRunState(phase, className, message, framesDone, currentNodeId, snapshotStatus())

    private fun publish(phase: SequencePhase, className: String? = null, message: String? = null) {
        commit(snapshot(phase, className, message))
    }

    private fun commit(next: SequenceRunState) {
        state = next
        onState(next)
    }

    suspend fun run(root: NinaNode, settings: SequenceSettings = SequenceSettings()): SequenceRunState {
        control.reset()
        return runPrepared(root, settings)
    }

    internal suspend fun runPrepared(root: NinaNode, settings: SequenceSettings): SequenceRunState {
        this.settings = settings
        lastError = null
        currentNodeId = null
        framesDone = 0
        lastLightTarget = null
        lastAutofocusAt = 0L
        temperatureAtAutofocus = null
        filterAtAutofocus = null
        hfrHistory.clear()
        status.clear()
        iterations.clear()
        completedIterations.clear()
        parents.clear()
        triggerMemory.clear()
        containerStartedAt.clear()
        clockDeadlines.clear()
        indexParents(root)
        seedDisabled(root)
        hfrConfigured = parents.keys.any { node ->
            node.className == HFR_TRIGGER && !node.triggerRunnerDisabled() &&
                generateSequence(node) { parents[it] }.none(::sequenceNodeDisabled)
        }
        root.invalidCenterPolicyNode()?.let { invalid ->
            status[invalid] = EntityStatus.FAILED
            currentNodeId = invalid.id
            publish(SequencePhase.Failed, invalid.className, "sequence_center_invalid")
            return state
        }
        runStartedAt = world.nowMillis()
        publish(SequencePhase.Running)
        val areas = root.childItems()
        val end = areas.firstOrNull { it.className == "EndAreaContainer" }
        val beforeEnd = areas.filter { it !== end }
        try {
            try {
                prepareContainer(root)
                for (area in beforeEnd) {
                    when (runNode(area)) {
                        Outcome.Continue, Outcome.SkipRest -> Unit
                        Outcome.JumpToEnd -> break
                        Outcome.Abort -> {
                            commit(snapshot(SequencePhase.Failed, area.className, lastError))
                            return state
                        }
                    }
                }
            } catch (_: SequenceSkipToEnd) {
                control.clearSkipToEnd()
            }
            if (end != null && runNode(end) == Outcome.Abort) {
                commit(snapshot(SequencePhase.Failed, end.className, lastError))
                return state
            }
            control.checkpoint()
            currentNodeId = null
            commit(snapshot(SequencePhase.Completed, message = lastError))
        } catch (_: SequenceSkipToEnd) {
            currentNodeId = null
            commit(snapshot(SequencePhase.Completed, message = lastError))
        } catch (_: SequenceStopped) {
            currentNodeId = null
            commit(snapshot(SequencePhase.Stopped))
        } catch (missing: AltitudeUnavailable) {
            currentNodeId = null
            commit(snapshot(SequencePhase.Failed, message = missing.message))
        }
        return state
    }

    private suspend fun runNode(node: NinaNode): Outcome {
        if (entityStatus(node) == EntityStatus.DISABLED) return Outcome.Continue
        // Even a skipped exposure must be ordered against an in-flight HFR decision.
        // Serialize changes to the optical path with the HFR decision and its runner.
        // A custom runner can contain parallel children. They share the outer lock,
        // but still need to order their own filter changes, verification shots and AF.
        if (hfrConfigured) {
            when (node.className) {
                "TakeExposure", "RunAutofocus", "SwitchFilter", "MoveFocuserAbsolute", "MoveFocuserRelative",
                "SlewScopeToRaDec", "SlewScopeToAltAz" ->
                    return if (currentCoroutineContext()[HfrDispatch.Key] != null) {
                        runnerOptics.withLock { dispatchNode(node, planHfr = false) }
                    } else {
                        hfrDispatch.withLock { dispatchNode(node, planHfr = node.className == "TakeExposure") }
                    }
            }
        }
        return dispatchNode(node, planHfr = false)
    }

    private suspend fun dispatchNode(node: NinaNode, planHfr: Boolean): Outcome {
        control.checkpoint()
        if (control.consumeSkip(node)) {
            // A skipped parallel sibling did not take ownership of the optical path.
            if (hfrConfigured && node.className == "TakeExposure" &&
                generateSequence(parents[node]) { parents[it] }.none { it.className == "ParallelContainer" }
            ) {
                hfrHistory.beforeExposure(node)
            }
            status[node] = EntityStatus.SKIPPED
            return Outcome.Continue
        }
        val decision = SequenceRustPolicy.classifyNode(node)
        if (decision.kind == "mountUnsupported") {
            return pauseOnUnknown(node, "mount cannot park")
        }
        if (decision.kind == "message") return pauseForMessage(node)
        if (decision.unsupportedExpression) return pauseOnUnknown(node, "expression not supported")
        if (decision.isContainer) {
            status[node] = EntityStatus.RUNNING
            val outcome = if (decision.kind == "parallel") runParallel(node) else runContainer(node)
            if (status[node] == EntityStatus.RUNNING) status[node] = EntityStatus.FINISHED
            return outcome
        }
        if (decision.kind != "instruction") return pauseOnUnknown(node)
        // A direct child of a parallel container bypasses runContainer's
        // before/after hooks. Decide on the actual LIGHT dispatch path, after
        // other triggers (including a possible successful AF) have run.
        if (planHfr && !control.skipPending(node) && nextIsLight(node)) {
            val outcome = withContext(HfrDispatch) {
                fireTriggers(null, node, TriggerMoment.Before, hfrOnly = true)
            }
            if (outcome != Outcome.Continue) return outcome
        }
        return executeInstruction(node, decision)
    }

    private suspend fun prepareContainer(container: NinaNode) {
        val startedAt = world.nowMillis()
        try {
            for (condition in container.collectionNodes("Conditions")) {
                if (entityStatus(condition) == EntityStatus.DISABLED) continue
                val decision = SequenceRustPolicy.classifyNode(condition)
                when {
                    !decision.knownCondition -> pauseOnUnknown(condition)
                    decision.unsupportedExpression -> pauseOnUnknown(condition, "expression not supported")
                    condition.className == "TimeCondition" -> {
                        val deadline = nextClockTimeMillis(condition, startedAt, world.observerLatitudeDeg(),
                            world.observerLongitudeDeg(), inheritedTarget(condition)?.first)
                        if (deadline == null) pauseOnUnknown(condition, "Time provider unavailable")
                        else clockDeadlines[condition] = deadline
                    }
                }
            }
        } catch (skip: SequenceSkipToEnd) {
            container.collectionNodes("Conditions").forEach { condition ->
                if (entityStatus(condition) != EntityStatus.DISABLED) {
                    status[condition] = EntityStatus.SKIPPED
                }
            }
            throw skip
        } finally {
            iterations[container] = 0
            containerStartedAt[container] = startedAt
        }
    }

    private suspend fun runContainer(container: NinaNode): Outcome {
        prepareContainer(container)
        var previous: NinaNode? = null
        while (true) {
            var ran = false
            while (true) {
                val next = nextChild(container) ?: break
                if (!canContinue(container, activeChild = next)) break
                ran = true
                var outcome = fireTriggers(previous, next, TriggerMoment.Before)
                if (outcome == Outcome.Continue) outcome = runNode(next)
                if (outcome == Outcome.Continue) outcome = fireTriggers(next, nextChild(container), TriggerMoment.After)
                when (outcome) {
                    Outcome.Continue -> Unit
                    Outcome.SkipRest -> {
                        skipCreated(container)
                        // A nested runner must stop the enclosing exposure block too.
                        return if (currentCoroutineContext()[SequenceTriggerTarget] != null) outcome else Outcome.Continue
                    }
                    Outcome.JumpToEnd, Outcome.Abort -> return outcome
                }
                previous = next
            }
            if (!ran) break
            iterations[container] = (iterations[container] ?: 0) + 1
            container.collectionNodes("Conditions").forEach { condition ->
                if (condition.className == "LoopCondition") {
                    val done = completedIterations.getOrPut(condition) {
                        condition.intField("CompletedIterations") ?: 0
                    }
                    completedIterations[condition] = done + 1
                }
            }
            if (!canContinue(container)) break
            container.childItems().forEach { child -> resetTree(child) }
            kotlinx.coroutines.yield()
        }
        skipCreated(container)
        return Outcome.Continue
    }

    private suspend fun runParallel(container: NinaNode): Outcome {
        prepareContainer(container)
        while (true) {
            val items = container.childItems().filter { entityStatus(it) != EntityStatus.DISABLED }
            if (items.isEmpty()) break
            val (waiters, siblings) = items.partition(::startsWithHorizonWait)
            if (!canContinue(container, activeChild = waiters.firstOrNull())) break
            try {
                if (waiters.isNotEmpty() && siblings.isNotEmpty() && !canContinue(container)) {
                    // Dispatching a blocked sibling would cancel the wait via ParallelExit.
                    // A skipped wait or a different wait offset need not clear the parent gate.
                    runParallelItems(waiters)
                    if (!canContinue(container)) break
                    runParallelItems(siblings)
                } else {
                    runParallelItems(items)
                }
            } catch (exit: ParallelExit) {
                if (exit.outcome != Outcome.SkipRest || currentCoroutineContext()[SequenceTriggerTarget] != null) {
                    return exit.outcome
                }
                skipCreated(container)
                return Outcome.Continue
            }
            iterations[container] = (iterations[container] ?: 0) + 1
            container.collectionNodes("Conditions").forEach { condition ->
                if (condition.className == "LoopCondition") {
                    val done = completedIterations.getOrPut(condition) {
                        condition.intField("CompletedIterations") ?: 0
                    }
                    completedIterations[condition] = done + 1
                }
            }
            if (!canContinue(container)) break
            container.childItems().forEach { child -> resetTree(child) }
        }
        skipCreated(container)
        return Outcome.Continue
    }

    private suspend fun runParallelItems(items: List<NinaNode>) = coroutineScope {
        // A mutex alone allows a queued exposure to win the race before a nested
        // auxiliary center, or in the gap between an error and a retry prompt.
        fun containsCenter(node: NinaNode): Boolean {
            if (sequenceNodeDisabled(node) || node.triggerRunnerDisabled()) return false
            return when (node.className) {
                "Center", "CenterAndRotate", "CenterAfterDriftTrigger", "MeridianFlipTrigger" -> true
                else -> node.childItems().any(::containsCenter) ||
                    node.collectionNodes("Triggers").any(::containsCenter) || node.triggerRunnerNodes().any(::containsCenter)
            }
        }
        val (centers, others) = items.partition(::containsCenter)
        for (branch in centers) {
            val outcome = runNode(branch)
            if (outcome != Outcome.Continue) throw ParallelExit(outcome)
        }
        others.map { item -> async {
            val outcome = runNode(item)
            if (outcome != Outcome.Continue) throw ParallelExit(outcome)
        } }.awaitAll()
    }

    // Only look through containers on the current dispatch path. A disabled or later
    // wait must never exempt an earlier exposure, slew or trigger from the horizon.
    private fun startsWithHorizonWait(node: NinaNode): Boolean {
        if (node.className == "WaitUntilAboveHorizon") return true
        if ("Items" !in node.fields || !isContainer(node)) return false
        if (node.className == "ParallelContainer") {
            return node.childItems().any { entityStatus(it) == EntityStatus.CREATED && startsWithHorizonWait(it) }
        }
        return nextChild(node)?.let(::startsWithHorizonWait) == true
    }

    private fun canContinue(container: NinaNode, activeChild: NinaNode? = null): Boolean {
        val enteringWait by lazy(LazyThreadSafetyMode.NONE) {
            activeChild != null && startsWithHorizonWait(activeChild)
        }
        val chain = generateSequence(container) { parents[it] }.toList()
        val snapshots = chain.map { current ->
            ContainerSnapshot(
                iterations = iterations[current] ?: 0,
                startedAtMillis = containerStartedAt[current] ?: world.nowMillis(),
                conditions = current.collectionNodes("Conditions").map { condition ->
                    val conditionStatus = if (condition.className == "AboveHorizonCondition" && enteringWait) {
                        EntityStatus.SKIPPED
                    } else {
                        entityStatus(condition)
                    }
                    val completed = if (condition.className == "LoopCondition") {
                        completedIterations.getOrPut(condition) {
                            condition.intField("CompletedIterations") ?: 0
                        }
                    } else {
                        0
                    }
                    ConditionSnapshot(
                        node = condition,
                        status = conditionStatus.name,
                        completedIterations = completed,
                        signals = signalsForCondition(condition, conditionStatus),
                        deadlineMillis = clockDeadlines[condition]
                    )
                }
            )
        }
        val decision = SequenceRustPolicy.canContinue(snapshots)
        decision.unknownCondition?.let {
            throw IllegalStateException("Unhandled sequence condition: $it")
        }
        decision.unavailable?.let { throw AltitudeUnavailable(it) }
        return decision.allows
    }

    private fun signalsForCondition(
        condition: NinaNode,
        conditionStatus: EntityStatus
    ): SequenceSignals = when {
        conditionStatus == EntityStatus.SKIPPED ||
            conditionStatus == EntityStatus.DISABLED ||
            condition.className == "LoopCondition" -> SequenceSignals()
        condition.className == "TimeCondition" -> SequenceSignals(nowMillis = world.nowMillis())
        else -> liveSignals(condition)
    }

    private fun nextChild(container: NinaNode): NinaNode? {
        val children = container.childItems()
        val index = SequenceRustPolicy.nextChild(children.map { entityStatus(it).name }) ?: return null
        return children[index]
    }

    private suspend fun executeInstruction(node: NinaNode, decision: SequenceNodeDecision): Outcome {
        control.instructionStarted(node)
        try {
            return runInstructionAttempts(node, decision)
        } finally {
            control.instructionFinished(node)
        }
    }

    private suspend fun runInstructionAttempts(
        node: NinaNode,
        decision: SequenceNodeDecision
    ): Outcome {
        currentNodeId = node.id
        status[node] = EntityStatus.RUNNING
        val attempts = decision.attempts.coerceAtLeast(1)
        var attempt = 0
        while (attempt < attempts) {
            val mountStopRevision = control.mountStopRevision
            control.checkpoint()
            if (control.consumeSkip(node)) {
                status[node] = EntityStatus.SKIPPED
                return Outcome.Continue
            }
            if (attempt == 0 && hfrConfigured && node.className == "TakeExposure") hfrHistory.beforeExposure(node)
            currentNodeId = node.id
            publish(SequencePhase.Running, node.className)
            try {
                if (hfrConfigured && (node.className == "MoveFocuserAbsolute" || node.className == "MoveFocuserRelative" ||
                        node.className == "SlewScopeToRaDec" || node.className == "SlewScopeToAltAz")) {
                    hfrHistory.resetWindow()
                }
                if (node.className == "RunAutofocus") {
                    var completed = false
                    try {
                        monitored(node) { port.execute(node, node.className) }
                        completed = true
                    } finally {
                        // A skip/deadline while saving an already successful AF must not split
                        // the engine and the archive into permanently different focus epochs.
                        val committed = port.committedFocusSegment()
                            ?: if (completed) hfrHistory.focusSegment + 1 else null
                        if (committed != null && committed > hfrHistory.focusSegment) {
                            hfrHistory.focused(committed)
                            triggerMemory.resetInterval("AutofocusAfterExposures")
                            lastAutofocusAt = world.nowMillis()
                            temperatureAtAutofocus = world.temperatureC()
                            filterAtAutofocus = world.filterName()
                        }
                    }
                } else {
                    monitored(node) { port.execute(node, node.className) }
                }
                status[node] = EntityStatus.FINISHED
                if (node.className == "TakeExposure") {
                    framesDone += 1
                    if (nextIsLight(node)) {
                        val target = targetContainer(node)
                        if (lastLightTarget !== target) triggerMemory.resetInterval("CenterAfterDriftTrigger")
                        lastLightTarget = target
                        val triggers = enclosingTriggers(node)
                        triggerMemory.noteLight(triggers)
                        if (hfrConfigured) {
                            val inherited = currentCoroutineContext()[SequenceTriggerTarget]
                            hfrHistory.noteLight(if (inherited != null) inherited.dso else target, triggers)
                        }
                    }
                }
                if (node.className == "Center" || node.className == "CenterAndRotate") {
                    triggerMemory.resetInterval("CenterAfterDriftTrigger")
                }
                publish(SequencePhase.Running, node.className)
                return Outcome.Continue
            } catch (stopped: SequenceStopped) {
                throw stopped
            } catch (skipEnd: SequenceSkipToEnd) {
                throw skipEnd
            } catch (unavailable: DeviceUnavailable) {
                if (awaitUser(node, unavailable.message)) {
                    status[node] = EntityStatus.SKIPPED
                    return Outcome.Continue
                }
            } catch (_: GuideLost) {
                if (awaitUser(node, "guide lost")) {
                    status[node] = EntityStatus.SKIPPED
                    return Outcome.Continue
                }
            } catch (cancelled: CancellationException) {
                if (control.isStopped) throw SequenceStopped()
                if (control.peekSkipToEnd()) throw SequenceSkipToEnd()
                if (cancelled is SequenceInstructionSkipped) {
                    status[node] = EntityStatus.SKIPPED
                    return Outcome.Continue
                }
                if (cancelled is SequenceConditionExpired) {
                    status[node] = EntityStatus.SKIPPED
                    return Outcome.SkipRest
                }
                currentCoroutineContext().ensureActive()
                if (cancelled is MountMotionStopped && control.mountStopRevision != mountStopRevision) continue
                throw SequenceStopped()
            } catch (missing: AltitudeUnavailable) {
                throw missing
            } catch (storage: SequenceStorageFailure) {
                throw storage
            } catch (failure: Exception) {
                attempt += 1
                if (attempt == attempts) lastError = "${node.className}: ${failure.message ?: failure.javaClass.simpleName}"
            }
        }
        status[node] = EntityStatus.FAILED
        return when (SequenceRustPolicy.errorOutcome(node)) {
            "continue" -> Outcome.Continue
            "skipRest" -> Outcome.SkipRest
            "abort" -> Outcome.Abort
            "jumpToEnd" -> Outcome.JumpToEnd
            else -> error("Unknown Rust sequence error outcome")
        }
    }

    /** Applies the same stop, skip and deadline checks to captures and trigger plate solves. */
    private suspend fun <T> monitored(node: NinaNode, operation: suspend () -> T): T = coroutineScope {
        val parent = parents[node]
        if (parent != null && !canContinue(parent, activeChild = node)) throw SequenceConditionExpired()
        val job = async { operation() }
        val watch = launch {
            while (job.isActive) {
                if (control.isStopped) {
                    job.cancel(SequenceStopped())
                    break
                }
                if (control.peekSkipToEnd()) {
                    job.cancel(SequenceSkipToEnd())
                    break
                }
                if (control.consumeSkip(node) { job.cancel(SequenceInstructionSkipped()) }) break
                if (parent != null && !canContinue(parent, activeChild = node)) {
                    job.cancel(SequenceConditionExpired())
                    break
                }
                delay(500)
            }
        }
        try {
            job.await()
        } finally {
            watch.cancel()
        }
    }

    private suspend fun awaitUser(node: NinaNode, message: String?, skipRequired: Boolean = false): Boolean =
        promptMutex.withLock {
            control.checkpoint()
            currentNodeId = node.id
            control.setPromptOwner(node)
            try {
                if (skipRequired) control.holdUntilSkipped() else control.pause()
                publish(SequencePhase.Paused, node.className, message)
                control.checkpoint()
                control.consumeSkip(node)
            } finally {
                control.setPromptOwner(null)
            }
        }

    private suspend fun pauseOnUnknown(node: NinaNode, message: String = "unsupported"): Outcome {
        try {
            awaitUser(node, message, skipRequired = true)
        } catch (skip: SequenceSkipToEnd) {
            status[node] = EntityStatus.SKIPPED
            throw skip
        }
        status[node] = EntityStatus.SKIPPED
        publish(SequencePhase.Running)
        return Outcome.Continue
    }

    private suspend fun pauseForMessage(node: NinaNode): Outcome {
        status[node] = EntityStatus.RUNNING
        val skipped = awaitUser(node, node.textField("Text") ?: "message")
        status[node] = if (skipped) EntityStatus.SKIPPED else EntityStatus.FINISHED
        publish(SequencePhase.Running)
        return Outcome.Continue
    }

    private fun liveSignals(node: NinaNode): SequenceSignals {
        val now = world.nowMillis()
        val target = when (node.className) {
            "AltitudeCondition", "AboveHorizonCondition" -> altitudeConditionTarget(node)
            else -> inheritedTarget(node)
        }
        val azimuth = world.resolveAzimuthDeg(target)
        val horizonAltitude = azimuth?.let { world.horizonAltitudeDeg(it) }
        return SequenceSignals(
            nowMillis = now,
            altitudeDeg = world.altitudeDeg(target),
            altitudeRising = world.altitudeRising(target),
            minutesToMeridian = world.minutesToMeridian(target),
            temperatureC = world.temperatureC(),
            filterName = world.filterName(),
            sunAltitudeDeg = world.sunAltitudeDeg(),
            moonAltitudeDeg = world.moonAltitudeDeg(),
            moonIlluminationPct = world.moonIlluminationPct(),
            minutesSinceAutofocus = (now - (if (lastAutofocusAt == 0L) runStartedAt else lastAutofocusAt)) / 60_000.0,
            temperatureAtAutofocus = temperatureAtAutofocus,
            filterAtAutofocus = filterAtAutofocus,
            azimuthDeg = azimuth,
            horizonAltitudeDeg = horizonAltitude
        )
    }

    private fun enclosingTriggers(anchor: NinaNode): List<NinaNode> {
        val triggers = mutableListOf<NinaNode>()
        var current: NinaNode? = parents[anchor] ?: if (isContainer(anchor)) anchor else null
        var branch = anchor
        while (current != null) {
            triggers += current.collectionNodes("Triggers").filter {
                // Running a container inside a trigger must not re-enter that trigger.
                it !== branch && entityStatus(it) != EntityStatus.DISABLED && entityStatus(it) != EntityStatus.SKIPPED &&
                    !it.triggerRunnerDisabled()
            }
            branch = current
            current = parents[current]
        }
        return triggers
    }

    private suspend fun fireTriggers(
        previous: NinaNode?,
        next: NinaNode?,
        moment: TriggerMoment,
        hfrOnly: Boolean = false
    ): Outcome {
        val anchor = if (moment == TriggerMoment.After) previous else next
        if (anchor == null) return Outcome.Continue
        val triggers = enclosingTriggers(anchor).let { all ->
            if (hfrOnly) all.filter { it.className == HFR_TRIGGER } else all
        }
        if (triggers.isEmpty()) return Outcome.Continue

        fun entries(): List<SequenceTriggerEntry> = triggers.map { trigger ->
            SequenceTriggerEntry(
                node = trigger,
                status = entityStatus(trigger).name,
                lightCount = triggerMemory.lightCount(trigger),
                meridianFired = trigger in triggerMemory.meridianFired
            )
        }

        val validation = SequenceRustPolicy.triggerPlan(
            moment,
            next,
            SequenceSignals(),
            settings,
            entries()
        )
        val unsupported = validation.unknown.map { it to "unsupported" } +
            validation.unsupportedExpression.map { it to "expression not supported" }
        unsupported.sortedBy { it.first }.forEach { (index, message) ->
            pauseOnUnknown(triggers[index], message)
        }
        if (moment == TriggerMoment.After || (!hfrOnly && triggers.all { it.className == HFR_TRIGGER })) {
            return Outcome.Continue
        }

        val activeDso = targetContainer(anchor) ?: currentCoroutineContext()[SequenceTriggerTarget]?.dso
        val hfrDecisions = if (hfrOnly) {
            hfrHistory.plan(port, world, anchor, activeDso, settings, entries())
        } else null
        val due = hfrDecisions?.keys?.toList()
            ?: SequenceRustPolicy.triggerPlan(moment, next, liveSignals(anchor), settings, entries()).due
        if (due.isEmpty()) return Outcome.Continue
        if (hfrOnly) {
            control.checkpoint()
            if (control.skipPending(anchor)) return Outcome.Continue
            val parent = parents[anchor]
            if (parent != null && !canContinue(parent, activeChild = anchor)) return Outcome.SkipRest
        }
        val activeCoordinates by lazy(LazyThreadSafetyMode.NONE) { validatedDsoCoordinates(activeDso) }
        for (index in due) {
            val hfrDecision = hfrDecisions?.get(index)
            if (hfrDecision != null && hfrDecision.frame.focusSegment != hfrHistory.focusSegment) break
            val trigger = triggers[index]
            if (entityStatus(trigger) == EntityStatus.SKIPPED) continue
            if (trigger.className == "MeridianFlipTrigger" || trigger.className == "CenterAfterDriftTrigger") {
                // At a root/area boundary there may be several planned targets, but none in use yet.
                if (activeCoordinates == null) continue
                if (trigger.className == "CenterAfterDriftTrigger" && activeDso !== lastLightTarget) continue
            }
            triggerMemory.fired(trigger)
            try {
                if (trigger.className == "CenterAfterDriftTrigger" &&
                    !driftExceeded(trigger, checkNotNull(activeCoordinates))) continue
                val runnerItems = triggerRunnerItems(trigger)
                val items = if (runnerItems.isNotEmpty()) {
                    runnerItems
                } else {
                    insertedInstructions(trigger, settings).map { NinaNode(type = it, id = null) }
                }
                for (item in items) {
                    val outcome = withContext(SequenceTriggerTarget(activeDso, hfrDecision)) {
                        if (runnerItems.isNotEmpty()) {
                            resetTree(item)
                            runNode(item)
                        } else {
                            parents[anchor]?.let { parents[item] = it }
                            try {
                                runNode(item)
                            } finally {
                                parents.remove(item)
                                status.remove(item)
                            }
                        }
                    }
                    if (outcome != Outcome.Continue) return outcome
                    if (trigger.className == "MeridianFlipTrigger" && item.className == "StopGuiding") {
                        waitMeridianWindow(anchor)
                    }
                }
                if (trigger.className == "MeridianFlipTrigger" && settings.settleTimeSeconds > 0) {
                    repeat(settings.settleTimeSeconds) {
                        control.checkpoint()
                        delay(1_000)
                    }
                }
            } catch (_: SequenceConditionExpired) {
                return Outcome.SkipRest
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (missing: AltitudeUnavailable) {
                throw missing
            } catch (storage: SequenceStorageFailure) {
                throw storage
            } catch (failure: Exception) {
                lastError = "${trigger.className}: ${failure.message ?: failure.javaClass.simpleName}"
                status[trigger] = EntityStatus.FAILED
                return Outcome.Abort
            }
        }
        return Outcome.Continue
    }

    private suspend fun waitMeridianWindow(anchor: NinaNode) {
        while (true) {
            control.checkpoint()
            val minutes = world.minutesToMeridian(inheritedTarget(anchor)) ?: throw DeviceUnavailable("site")
            if (SequenceRustPolicy.meridianWindowOpen(minutes, settings)) return
            delay(1_000)
        }
    }

    private suspend fun driftExceeded(trigger: NinaNode, target: Pair<Double, Double>): Boolean {
        val limit = expressionNumber(trigger, "DistanceArcMinutes") ?: 10.0
        control.instructionStarted(trigger)
        try {
            while (true) {
                control.checkpoint()
                if (control.consumeSkip(trigger)) return false
                try {
                    val solved = monitored(trigger) { port.measurePointing(trigger) }
                        ?: throw DeviceUnavailable("Plate solve unavailable")
                    if (solved.first !in 0.0..24.0 || solved.second !in -90.0..90.0) {
                        throw DeviceUnavailable("Plate solve returned invalid coordinates")
                    }
                    return SequenceRustPolicy.compareOrdered(
                        equatorialSeparationArcmin(solved.first, solved.second, target.first, target.second),
                        limit,
                        4
                    )
                } catch (_: SequenceInstructionSkipped) {
                    return false
                } catch (unavailable: DeviceUnavailable) {
                    // Resume remeasures this interval. Only explicit skip waives this check.
                    val skipped = awaitUser(trigger, unavailable.message)
                    publish(SequencePhase.Running, trigger.className)
                    if (skipped) return false
                }
            }
        } finally {
            control.instructionFinished(trigger)
        }
    }

    private fun inheritedTarget(node: NinaNode): Pair<Double, Double>? = validatedDsoCoordinates(targetContainer(node))

    private fun altitudeConditionTarget(node: NinaNode): Pair<Double, Double>? {
        val hasDsoParent = (node.fields["HasDsoParent"] as? NinaValue.Bool)?.value
        if (hasDsoParent == true) return inheritedTarget(node)
        val data = (node.fields["Data"] as? NinaValue.Obj)?.node
        val coordinates = (data?.fields?.get("Coordinates") as? NinaValue.Obj)?.node
            ?: (node.fields["Coordinates"] as? NinaValue.Obj)?.node
        if (coordinates == null) return if (hasDsoParent == false) null else inheritedTarget(node)
        val ra = coordinateRaHours(coordinates) ?: return null
        val dec = coordinateDecDegrees(coordinates) ?: return null
        return (ra to dec).takeIf { ra in 0.0..24.0 && dec in -90.0..90.0 }
    }

    internal fun targetContainer(node: NinaNode): NinaNode? {
        var current: NinaNode? = node
        while (current != null) {
            if (current.className == "DeepSkyObjectContainer") return current
            current = parents[current]
        }
        return null
    }

    private fun skipCreated(container: NinaNode) {
        container.childItems().forEach { child ->
            if (entityStatus(child) == EntityStatus.CREATED) status[child] = EntityStatus.SKIPPED
        }
    }

    private fun resetTree(node: NinaNode) {
        if (entityStatus(node) != EntityStatus.DISABLED) status[node] = EntityStatus.CREATED
        iterations.remove(node)
        if (isContainer(node)) {
            node.collectionNodes("Conditions").forEach { completedIterations.remove(it) }
            node.childItems().forEach { resetTree(it) }
        }
    }

    private fun entityStatus(node: NinaNode): EntityStatus = status.getOrPut(node) { EntityStatus.CREATED }

    private fun seedDisabled(root: NinaNode) {
        fun walk(node: NinaNode) {
            if (node.intField("Status") == SEQUENCE_STATUS_DISABLED) {
                status[node] = EntityStatus.DISABLED
            }
            node.fields.values.forEach { value -> walkValue(value, ::walk) }
        }
        walk(root)
    }

    private fun indexParents(root: NinaNode) {
        // Execution follows containment. Imported Parent references can be missing or stale.
        fun link(node: NinaNode) {
            val children = node.childItems() + node.collectionNodes("Conditions") + node.collectionNodes("Triggers")
            for (child in children) {
                parents[child] = node
                link(child)
            }
            node.triggerRunnerNodes().forEach { runner ->
                parents[runner] = node
                link(runner)
            }
        }
        link(root)
    }

    private enum class EntityStatus { CREATED, RUNNING, FINISHED, SKIPPED, FAILED, DISABLED }

    private class ParallelExit(val outcome: Outcome) : Exception()

    private enum class Outcome { Continue, SkipRest, Abort, JumpToEnd }
}

internal fun validatedDsoCoordinates(target: NinaNode?): Pair<Double, Double>? {
    target ?: return null
    val ra = dsoRaHours(target) ?: return null
    val dec = dsoDecDegrees(target) ?: return null
    return (ra to dec).takeIf { ra in 0.0..24.0 && dec in -90.0..90.0 }
}

private fun walkValue(value: NinaValue, visit: (NinaNode) -> Unit) {
    when (value) {
        is NinaValue.Obj -> visit(value.node)
        is NinaValue.Collection -> value.values.forEach { walkValue(it, visit) }
        is NinaValue.Array -> value.values.forEach { walkValue(it, visit) }
        else -> Unit
    }
}

interface SequenceWorld {
    fun nowMillis(): Long = java.lang.System.currentTimeMillis()
    fun altitudeDeg(): Double? = null
    fun altitudeDeg(target: Pair<Double, Double>?): Double? = altitudeDeg()
    fun azimuthDeg(): Double? = null
    fun azimuthDeg(target: Pair<Double, Double>?): Double? = azimuthDeg()
    fun horizonAltitudeDeg(azimuthDeg: Double): Double? = null
    fun altitudeRising(): Boolean? = null
    fun altitudeRising(target: Pair<Double, Double>?): Boolean? = altitudeRising()
    fun minutesToMeridian(): Double? = null
    fun minutesToMeridian(target: Pair<Double, Double>?): Double? = minutesToMeridian()
    fun temperatureC(): Double? = null
    fun filterName(): String? = null
    fun hfrFilterKey(): String? = filterName()
    fun sunAltitudeDeg(): Double? = null
    fun moonAltitudeDeg(): Double? = null
    fun moonIlluminationPct(): Double? = null
    fun observerLatitudeDeg(): Double? = null
    fun observerLongitudeDeg(): Double? = null

    companion object {
        val System = object : SequenceWorld {}
    }
}

internal fun SequenceWorld.resolveAzimuthDeg(target: Pair<Double, Double>?): Double? {
    azimuthDeg(target)?.let { return it }
    val (raHours, decDeg) = target ?: return null
    val lat = observerLatitudeDeg() ?: return null
    val lon = observerLongitudeDeg() ?: return null
    return CoordinateTransform.j2000ToTopocentric(
        coordinates = EquatorialCoordinates(raHours * 15.0, decDeg),
        instant = Instant.ofEpochMilli(nowMillis()),
        site = ObserverSite(lat, lon),
        refraction = null
    ).azimuthDeg
}

private fun isContainer(node: NinaNode): Boolean = SequenceRustPolicy.isContainer(node.className)
