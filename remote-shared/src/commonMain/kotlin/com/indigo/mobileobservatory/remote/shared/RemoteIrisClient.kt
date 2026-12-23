package com.indigo.mobileobservatory.remote.shared

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

internal fun generateRemoteIrisRequestId(): String {
    val suffix = Random.nextLong(0L, Long.MAX_VALUE).toString(16)
    return "iris-${remoteEpochMillis()}-$suffix"
}

/**
 * Client-side question lifecycle shared by the workspace and public Live pages.
 * Rate limiting and admission stay authoritative on the Host; this class only
 * keeps local cooldown feedback, polling and cancellation state.
 */
internal class RemoteIrisClient(
    private val scope: CoroutineScope,
    private val canAsk: () -> Boolean,
    private val askCall: suspend (String, String) -> RemoteIrisAskOutcome,
    private val pollCall: suspend (String) -> RemoteIrisPollOutcome,
    private val cancelCall: suspend (String) -> RemoteIrisCancelOutcome,
    private val onSessionInvalid: () -> Unit,
    private val current: () -> RemoteIrisUiState,
    private val update: ((RemoteIrisUiState) -> RemoteIrisUiState) -> Unit,
) {
    private var generation = 0L
    private var activeJobId: String? = null
    private var activeQuestion: String? = null
    private var pollJob: Job? = null
    private var cooldownJob: Job? = null
    private var cooldownUntilMs = 0L

    fun reset() {
        val jobId = activeJobId
        generation += 1L
        if (jobId != null) {
            pollJob?.cancel()
            pollJob = null
        }
        cooldownJob?.cancel()
        cooldownJob = null
        cooldownUntilMs = 0L
        activeJobId = null
        activeQuestion = null
        update { RemoteIrisUiState() }
    }

    fun applyAvailability(availability: RemoteIrisAvailability?) {
        if (availability == null) {
            val state = current()
            if (state.available || state.busy || state.answer != null || state.errorCode != null ||
                state.cooldownRemainingSeconds > 0 || state.pendingQuestion != null
            ) {
                val cancelHostJob = state.busy
                stopActive(cancelHostJob)
                cooldownJob?.cancel()
                cooldownJob = null
                cooldownUntilMs = 0L
                activeQuestion = null
                update { RemoteIrisUiState() }
            }
            return
        }
        if (!availability.cooldownApplies) {
            cooldownJob?.cancel()
            cooldownJob = null
            cooldownUntilMs = 0L
        }
        val now = remoteEpochMillis()
        val remaining = if (availability.cooldownApplies && cooldownUntilMs > now) {
            ((cooldownUntilMs - now + 999L) / 1_000L).toInt().coerceIn(0, availability.cooldownSeconds)
        } else if (!availability.cooldownApplies) 0 else current().cooldownRemainingSeconds
        update { state ->
            state.copy(
                available = true,
                cooldownApplies = availability.cooldownApplies,
                cooldownSeconds = availability.cooldownSeconds,
                cooldownRemainingSeconds = remaining,
            )
        }
    }

    fun send(rawQuestion: String) {
        val question = normalizeRemoteIrisQuestion(rawQuestion) ?: return
        val state = current()
        if (!canAsk() || !state.available || state.busy) return
        if (state.cooldownApplies && cooldownUntilMs > remoteEpochMillis()) return
        val token = ++generation
        if (activeJobId != null) {
            pollJob?.cancel()
        }
        pollJob = null
        activeJobId = null
        activeQuestion = question
        update { currentState ->
            currentState.copy(
                busy = true,
                pendingQuestion = question,
                answer = null,
                answerQuestion = null,
                errorCode = null,
            )
        }
        pollJob = scope.launch {
            val requestId = generateRemoteIrisRequestId()
            val outcome = try {
                askCall(requestId, question)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (generation != token) {
                if (outcome?.kind == RemoteIrisAskKind.ACCEPTED) {
                    outcome.jobId?.let { jobId ->
                        scope.launch { runCatching { cancelCall(jobId) } }
                    }
                }
                return@launch
            }
            if (outcome == null) {
                fail("IRIS_NETWORK_ERROR")
                return@launch
            }
            when (outcome.kind) {
                RemoteIrisAskKind.ACCEPTED -> {
                    val jobId = outcome.jobId
                    if (jobId == null) {
                        fail("IRIS_INVALID_RESPONSE")
                        return@launch
                    }
                    activeJobId = jobId
                    if (state.cooldownApplies && state.cooldownSeconds > 0) {
                        startCooldown(state.cooldownSeconds)
                    }
                    when (outcome.status) {
                        "completed" -> complete(question, outcome.answer.orEmpty())
                        "failed" -> fail(outcome.errorCode ?: "IRIS_UNAVAILABLE")
                        "cancelled" -> finishCancelled()
                        else -> pollJob(question, jobId, token)
                    }
                }
                RemoteIrisAskKind.RATE_LIMITED -> {
                    val seconds = outcome.retryAfterSeconds ?: state.cooldownSeconds.coerceAtLeast(1)
                    startCooldown(seconds)
                    update { it.copy(busy = false, pendingQuestion = null, errorCode = "IRIS_RATE_LIMITED") }
                }
                RemoteIrisAskKind.PAUSED -> fail(outcome.errorCode ?: "LIVE_PAUSED")
                RemoteIrisAskKind.CONFLICT -> fail("IRIS_REQUEST_CONFLICT")
                RemoteIrisAskKind.INVALID -> fail("IRIS_INVALID_REQUEST")
                RemoteIrisAskKind.UNAUTHORIZED -> {
                    update { it.copy(busy = false, pendingQuestion = null) }
                    onSessionInvalid()
                }
                RemoteIrisAskKind.UNAVAILABLE -> fail(outcome.errorCode ?: "IRIS_UNAVAILABLE")
            }
        }
    }

    fun cancel() {
        if (!current().busy) return
        stopActive(cancelHostJob = true)
        update { it.copy(busy = false, pendingQuestion = null, errorCode = null) }
    }

    private suspend fun pollJob(question: String, jobId: String, token: Long) {
        var waitMs = 150L
        while (generation == token) {
            val outcome = try {
                pollCall(jobId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (generation != token) return
            if (outcome == null) {
                fail("IRIS_NETWORK_ERROR")
                return
            }
            when (outcome.kind) {
                RemoteIrisPollKind.JOB -> when (outcome.status) {
                    "completed" -> {
                        complete(question, outcome.answer.orEmpty())
                        return
                    }
                    "failed" -> {
                        fail(outcome.errorCode ?: "IRIS_UNAVAILABLE")
                        return
                    }
                    "cancelled" -> {
                        finishCancelled()
                        return
                    }
                    else -> Unit
                }
                RemoteIrisPollKind.PAUSED -> Unit
                RemoteIrisPollKind.NOT_FOUND -> {
                    fail(outcome.errorCode ?: "IRIS_JOB_NOT_FOUND")
                    return
                }
                RemoteIrisPollKind.UNAUTHORIZED -> {
                    update { it.copy(busy = false, pendingQuestion = null) }
                    onSessionInvalid()
                    return
                }
                RemoteIrisPollKind.UNAVAILABLE -> {
                    fail(outcome.errorCode ?: "IRIS_UNAVAILABLE")
                    return
                }
            }
            delay(waitMs)
            if (waitMs < 1_000L) waitMs += 100L
        }
    }

    private fun complete(question: String, answer: String) {
        activeJobId = null
        activeQuestion = null
        pollJob = null
        update {
            it.copy(
                busy = false,
                pendingQuestion = null,
                answer = answer.trim().takeIf(String::isNotEmpty),
                answerQuestion = question,
                errorCode = null,
            )
        }
    }

    private fun fail(code: String) {
        activeJobId = null
        activeQuestion = null
        pollJob = null
        update { it.copy(busy = false, pendingQuestion = null, errorCode = code) }
    }

    private fun finishCancelled() {
        activeJobId = null
        activeQuestion = null
        pollJob = null
        update { it.copy(busy = false, pendingQuestion = null) }
    }

    private fun stopActive(cancelHostJob: Boolean) {
        generation += 1L
        val jobId = activeJobId
        activeJobId = null
        activeQuestion = null
        // If the ask request is still waiting for its Host jobId, leave that
        // coroutine running so it can cancel the accepted job on arrival.
        if (jobId == null) return
        pollJob?.cancel()
        pollJob = null
        if (cancelHostJob) {
            scope.launch { runCatching { cancelCall(jobId) } }
        }
    }

    private fun startCooldown(seconds: Int) {
        cooldownJob?.cancel()
        cooldownJob = null
        if (seconds <= 0 || !current().cooldownApplies) {
            cooldownUntilMs = 0L
            update { it.copy(cooldownRemainingSeconds = 0) }
            return
        }
        cooldownUntilMs = remoteEpochMillis() + seconds * 1_000L
        val token = generation
        update { it.copy(cooldownRemainingSeconds = seconds) }
        cooldownJob = scope.launch {
            while (true) {
                val remainingMs = cooldownUntilMs - remoteEpochMillis()
                val remaining = if (remainingMs <= 0L) 0 else ((remainingMs + 999L) / 1_000L).toInt()
                if (generation != token) return@launch
                update { it.copy(cooldownRemainingSeconds = remaining) }
                if (remaining <= 0) return@launch
                delay(250L)
            }
        }
    }
}
