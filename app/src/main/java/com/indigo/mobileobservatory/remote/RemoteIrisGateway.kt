package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_COOLDOWN_SECONDS
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_MAX_ANSWER_CHARS
import com.indigo.mobileobservatory.remote.shared.RemoteIrisAvailability
import com.indigo.mobileobservatory.remote.shared.RemoteIrisRateLimiter
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class RemoteIrisChannel {
    WORKSPACE,
    LIVE,
}

data class RemoteIrisHostAnswer(
    val text: String?,
    val pendingAction: RemoteIrisActionCard? = null,
)

/** Host-provided policy and model answerer for remote Iris questions. */
interface RemoteIrisHostPort {
    fun isEnabled(channel: RemoteIrisChannel, activeController: Boolean): Boolean
    suspend fun answer(channel: RemoteIrisChannel, activeController: Boolean, question: String): String?
    suspend fun answerWithAction(
        channel: RemoteIrisChannel,
        activeController: Boolean,
        ownerScope: String,
        question: String,
        controlGeneration: Long?,
        requestId: String,
    ): RemoteIrisHostAnswer = RemoteIrisHostAnswer(answer(channel, activeController, question))
}

internal data class RemoteIrisAdmission(
    val channel: RemoteIrisChannel,
    val ownerScope: String,
    val viewerKey: String,
    val activeController: Boolean,
    val requestId: String,
    val question: String,
    val fingerprint: String,
    val controlGeneration: Long? = null,
) {
    val bypassCooldown: Boolean get() = channel == RemoteIrisChannel.WORKSPACE && activeController
}

internal sealed interface RemoteIrisAdmitOutcome {
    data class Admitted(
        val jobId: String,
        val status: String,
        val answer: String? = null,
        val duplicate: Boolean = false,
    ) : RemoteIrisAdmitOutcome

    data class Throttled(val retryAfterSeconds: Int) : RemoteIrisAdmitOutcome
    data object Conflict : RemoteIrisAdmitOutcome
    data object Disabled : RemoteIrisAdmitOutcome
    data object Busy : RemoteIrisAdmitOutcome
    data object Invalid : RemoteIrisAdmitOutcome
    data object Unavailable : RemoteIrisAdmitOutcome
}

internal sealed interface RemoteIrisPollOutcome {
    data class Job(
        val jobId: String,
        val status: String,
        val answer: String? = null,
        val errorCode: String? = null,
        val pendingAction: RemoteIrisActionCard? = null,
    ) : RemoteIrisPollOutcome

    data object NotFound : RemoteIrisPollOutcome
    data object Unavailable : RemoteIrisPollOutcome
}

internal sealed interface RemoteIrisCancelOutcome {
    data class Stopped(val jobId: String, val status: String) : RemoteIrisCancelOutcome
    data object NotFound : RemoteIrisCancelOutcome
    data object Unavailable : RemoteIrisCancelOutcome
}

internal fun remoteIrisFingerprint(question: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(question.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/**
 * Host-side admission, queue and result registry for remote Iris questions.
 * Rate limiting is charged only after validation, host availability and
 * capacity checks; rejected and throttled requests never start a model call.
 */
internal class RemoteIrisGateway(
    private val host: RemoteIrisHostPort?,
    private val scope: CoroutineScope,
    private val monotonicMillis: () -> Long,
    private val wallClockMillis: () -> Long = System::currentTimeMillis,
    private val maxConcurrentJobs: Int = 4,
    private val reservedControllerJobs: Int = 1,
    private val maxRetainedJobs: Int = 512,
    private val retentionMillis: Long = 10 * 60_000L,
    private val answerTimeoutMillis: Long = 90_000L,
    private val jobIdFactory: () -> String = { "iris-job-" + secureRemoteToken(12) },
) {
    init {
        require(maxConcurrentJobs > 0) { "maxConcurrentJobs must be positive" }
        require(reservedControllerJobs in 0 until maxConcurrentJobs) { "controller reserve must leave capacity for viewers" }
        require(maxRetainedJobs > maxConcurrentJobs) { "retained job capacity must exceed concurrency" }
        require(retentionMillis >= REMOTE_IRIS_COOLDOWN_SECONDS * 1_000L) { "job retention must cover the viewer cooldown" }
    }

    private data class RequestKey(val ownerScope: String, val requestId: String)

    private class JobRecord(
        val jobId: String,
        val channel: RemoteIrisChannel,
        val ownerScope: String,
        val requestId: String,
        val fingerprint: String,
        val activeController: Boolean,
        val controlGeneration: Long?,
        val question: String,
        val createdAtWallMs: Long,
        var status: String = "accepted",
        var answer: String? = null,
        var pendingAction: RemoteIrisActionCard? = null,
        var errorCode: String? = null,
        var terminalAtWallMs: Long? = null,
        var job: Job? = null,
    ) {
        val terminal: Boolean get() = status == "completed" || status == "failed" || status == "cancelled"
    }

    private val limiter = RemoteIrisRateLimiter(
        minimumIntervalMillis = REMOTE_IRIS_COOLDOWN_SECONDS * 1_000L,
        retentionMillis = 5 * 60_000L,
        monotonicMillis = monotonicMillis,
    )
    private val mutex = Mutex()
    private val jobs = LinkedHashMap<String, JobRecord>()
    private val requests = HashMap<RequestKey, JobRecord>()

    fun availability(channel: RemoteIrisChannel, activeController: Boolean): RemoteIrisAvailability? {
        val answerer = host ?: return null
        if (!answerer.isEnabled(channel, activeController)) return null
        return RemoteIrisAvailability(
            version = 1,
            cooldownSeconds = REMOTE_IRIS_COOLDOWN_SECONDS,
            cooldownApplies = !(channel == RemoteIrisChannel.WORKSPACE && activeController),
        )
    }

    suspend fun ask(admission: RemoteIrisAdmission): RemoteIrisAdmitOutcome {
        val answerer = host ?: return RemoteIrisAdmitOutcome.Disabled
        if (!answerer.isEnabled(admission.channel, admission.activeController)) {
            return RemoteIrisAdmitOutcome.Disabled
        }
        var created: JobRecord? = null
        val outcome = mutex.withLock {
            pruneLocked()
            // Policy can change between the fast check above and admission.
            if (!answerer.isEnabled(admission.channel, admission.activeController)) {
                return@withLock RemoteIrisAdmitOutcome.Disabled
            }
            val key = RequestKey(admission.ownerScope, admission.requestId)
            requests[key]?.let { existing ->
                return@withLock if (existing.fingerprint == admission.fingerprint) {
                    RemoteIrisAdmitOutcome.Admitted(
                        jobId = existing.jobId,
                        status = existing.status,
                        answer = existing.answer,
                        duplicate = true,
                    )
                } else {
                    RemoteIrisAdmitOutcome.Conflict
                }
            }
            if (!hasCapacityLocked(admission.activeController) || jobs.size >= maxRetainedJobs) {
                return@withLock RemoteIrisAdmitOutcome.Busy
            }
            if (!admission.bypassCooldown) {
                when (val decision = limiter.admit(
                    viewerKey = admission.viewerKey,
                    requestScope = admission.ownerScope,
                    requestId = admission.requestId,
                    requestFingerprint = admission.fingerprint,
                )) {
                    is RemoteIrisRateLimiter.Decision.Admitted ->
                        if (decision.duplicate) return@withLock RemoteIrisAdmitOutcome.Unavailable
                    is RemoteIrisRateLimiter.Decision.Throttled ->
                        return@withLock RemoteIrisAdmitOutcome.Throttled(decision.retryAfterSeconds)
                    RemoteIrisRateLimiter.Decision.RequestIdConflict ->
                        return@withLock RemoteIrisAdmitOutcome.Conflict
                    RemoteIrisRateLimiter.Decision.CapacityExceeded ->
                        return@withLock RemoteIrisAdmitOutcome.Busy
                    RemoteIrisRateLimiter.Decision.InvalidRequest ->
                        return@withLock RemoteIrisAdmitOutcome.Invalid
                    RemoteIrisRateLimiter.Decision.ClockUnavailable ->
                        return@withLock RemoteIrisAdmitOutcome.Unavailable
                }
            }
            val jobId = nextJobIdLocked() ?: return@withLock RemoteIrisAdmitOutcome.Busy
            val record = JobRecord(
                jobId = jobId,
                channel = admission.channel,
                ownerScope = admission.ownerScope,
                requestId = admission.requestId,
                fingerprint = admission.fingerprint,
                activeController = admission.activeController,
                controlGeneration = admission.controlGeneration,
                question = admission.question,
                createdAtWallMs = wallClockMillis(),
            )
            jobs[jobId] = record
            requests[key] = record
            created = record
            RemoteIrisAdmitOutcome.Admitted(jobId = jobId, status = record.status)
        }
        created?.let { record ->
            record.job = scope.launch { runJob(record, answerer) }
        }
        return outcome
    }

    suspend fun poll(ownerScope: String, jobId: String): RemoteIrisPollOutcome = mutex.withLock {
        pruneLocked()
        val record = jobs[jobId]?.takeIf { it.ownerScope == ownerScope }
            ?: return@withLock RemoteIrisPollOutcome.NotFound
        RemoteIrisPollOutcome.Job(
            jobId = record.jobId,
            status = record.status,
            answer = record.answer,
            errorCode = record.errorCode,
            pendingAction = record.pendingAction,
        )
    }

    suspend fun enforcePolicy() = mutex.withLock {
        val answerer = host ?: return@withLock
        jobs.values.filter { !it.terminal }.forEach { record ->
            if (!answerer.isEnabled(record.channel, record.activeController)) {
                record.status = "cancelled"
                record.terminalAtWallMs = wallClockMillis()
                record.job?.cancel()
            }
        }
        pruneLocked()
    }

    suspend fun cancel(ownerScope: String, jobId: String): RemoteIrisCancelOutcome = mutex.withLock {
        pruneLocked()
        val record = jobs[jobId]?.takeIf { it.ownerScope == ownerScope }
            ?: return@withLock RemoteIrisCancelOutcome.NotFound
        if (!record.terminal) {
            record.status = "cancelled"
            record.terminalAtWallMs = wallClockMillis()
            record.job?.cancel()
        }
        RemoteIrisCancelOutcome.Stopped(record.jobId, record.status)
    }

    fun close() {
        runBlocking {
            mutex.withLock {
                jobs.values.forEach { record ->
                    if (!record.terminal) {
                        record.status = "cancelled"
                        record.terminalAtWallMs = wallClockMillis()
                        record.job?.cancel()
                    }
                }
            }
        }
    }

    private suspend fun runJob(record: JobRecord, answerer: RemoteIrisHostPort) {
        mutex.withLock {
            if (record.status != "accepted") return
            record.status = "running"
        }
        var timedOut = false
        var failed = false
        var returned = false
        val raw = try {
            withTimeoutOrNull(answerTimeoutMillis) {
                answerer.answerWithAction(
                    channel = record.channel,
                    activeController = record.activeController,
                    ownerScope = record.ownerScope,
                    question = record.question,
                    controlGeneration = record.controlGeneration,
                    requestId = record.requestId,
                ).also { returned = true }
            }
        } catch (cancelled: CancellationException) {
            if (!currentCoroutineContext().isActive) throw cancelled
            failed = true
            null
        } catch (_: Throwable) {
            failed = true
            null
        }
        if (!returned && !failed) timedOut = true
        mutex.withLock {
            if (record.status == "cancelled") return
            val answer = raw?.text?.trim()?.takeIf(String::isNotEmpty)?.take(REMOTE_IRIS_MAX_ANSWER_CHARS)
            if (!failed && !timedOut && answer != null) {
                record.answer = answer
                record.pendingAction = raw.pendingAction?.takeIf { record.activeController && record.channel == RemoteIrisChannel.WORKSPACE }
                record.status = "completed"
            } else {
                record.status = "failed"
                record.errorCode = if (timedOut) "IRIS_TIMEOUT" else "IRIS_UNAVAILABLE"
            }
            record.terminalAtWallMs = wallClockMillis()
        }
    }

    private fun hasCapacityLocked(activeController: Boolean): Boolean {
        val active = jobs.values.count { !it.terminal }
        if (active >= maxConcurrentJobs) return false
        if (activeController) return true
        val nonController = jobs.values.count { !it.terminal && !it.activeController }
        return nonController < maxConcurrentJobs - reservedControllerJobs
    }

    private fun nextJobIdLocked(): String? {
        repeat(8) {
            val id = jobIdFactory()
            if (id.length in 8..128 && id.all { it.isLetterOrDigit() || it in "._:-" } && id !in jobs) return id
        }
        return null
    }

    private fun pruneLocked() {
        val now = wallClockMillis()
        val iterator = jobs.values.iterator()
        while (iterator.hasNext()) {
            val record = iterator.next()
            val terminalAt = record.terminalAtWallMs
            val expired = terminalAt != null && now >= terminalAt && now - terminalAt >= retentionMillis
            val staleRunning = !record.terminal && now >= record.createdAtWallMs &&
                now - record.createdAtWallMs >= answerTimeoutMillis + retentionMillis
            if (expired || staleRunning) {
                record.job?.cancel()
                iterator.remove()
                removeRequestLocked(record)
            }
        }
    }

    private fun removeRequestLocked(record: JobRecord) {
        val key = RequestKey(record.ownerScope, record.requestId)
        if (requests[key] === record) requests.remove(key)
    }
}
