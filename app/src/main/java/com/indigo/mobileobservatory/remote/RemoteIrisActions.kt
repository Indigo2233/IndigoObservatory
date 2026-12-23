package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.domain.IrisComputeValueJson
import com.indigo.mobileobservatory.assistant.IrisDeferredAction
import com.indigo.mobileobservatory.iris.capability.IrisCommitResult
import com.indigo.mobileobservatory.iris.capability.IrisOutcome
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

data class RemoteIrisActionCard(
    val proposalId: String,
    val actionId: String,
    val title: String,
    val current: String,
    val requested: String,
    val detail: String,
    val confirmLabel: String,
    val expiresAtEpochMs: Long?,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("proposalId", proposalId)
        .put("actionId", actionId)
        .put("title", title)
        .put("current", current)
        .put("requested", requested)
        .put("detail", detail)
        .put("confirmLabel", confirmLabel)
        .apply { expiresAtEpochMs?.let { put("expiresAtEpochMs", it) } }
}

data class RemoteIrisActionHttpResult(
    val statusCode: Int,
    val body: JSONObject,
)

/** Host-side entry point for the second, explicitly confirmed step of a remote action. */
interface RemoteIrisActionPort {
    suspend fun confirmIrisAction(
        ownerScope: String,
        proposalId: String,
        commandId: String,
        authorized: () -> Boolean,
    ): RemoteIrisActionHttpResult

    fun cancelIrisAction(ownerScope: String, proposalId: String): RemoteIrisActionHttpResult
}

/**
 * Keeps prepared remote proposals and their confirmation proofs inside the Host.
 * Scope binding uses the controller session and control epoch, so takeover or
 * release makes an old card unusable before any device command can run.
 */
internal class RemoteIrisActionBroker(
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val retentionMillis: Long = 10 * 60_000L,
) {
    private enum class State {
        READY,
        RUNNING,
        COMPLETED,
        CANCELLED,
    }

    private class Entry(
        val ownerScope: String,
        val deferred: IrisDeferredAction,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        var outcome: RemoteIrisActionHttpResult? = null,
        var commandId: String? = null,
        var terminalAtMs: Long? = null,
        var state: State = State.READY,
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    fun store(
        ownerScope: String,
        deferred: IrisDeferredAction,
        now: Long = nowMillis(),
    ): Boolean {
        if (ownerScope.isBlank() || deferred.proposalId.isBlank()) return false
        prune(now)
        val expiresAt = deferred.expiresAtEpochMs ?: (now + 60_000L)
        if (expiresAt <= now || entries.containsKey(deferred.proposalId)) return false
        val entry = Entry(
            ownerScope = ownerScope,
            deferred = deferred,
            createdAtMs = now,
            expiresAtMs = expiresAt,
        )
        return entries.putIfAbsent(deferred.proposalId, entry) == null
    }

    fun clear() {
        entries.values.toList().forEach { entry ->
            synchronized(entry) {
                if (entry.state == State.READY) entry.state = State.CANCELLED
            }
        }
        entries.clear()
    }

    fun cancel(ownerScope: String, proposalId: String): RemoteIrisActionHttpResult {
        val now = nowMillis()
        prune(now)
        val entry = entries[proposalId]
            ?: return error(404, "IRIS_ACTION_NOT_FOUND")
        if (entry.ownerScope != ownerScope) return error(404, "IRIS_ACTION_NOT_FOUND")
        val result = synchronized(entry) {
            when (entry.state) {
                State.CANCELLED -> error(404, "IRIS_ACTION_NOT_FOUND")
                State.COMPLETED -> error(409, "IRIS_ACTION_NOT_AVAILABLE")
                State.RUNNING -> error(409, "IRIS_ACTION_IN_PROGRESS")
                State.READY -> when {
                    now >= entry.expiresAtMs -> error(409, "IRIS_ACTION_NOT_AVAILABLE")
                    else -> {
                        entry.state = State.CANCELLED
                        RemoteIrisActionHttpResult(
                            200,
                            JSONObject().put("ok", true).put("status", "cancelled").put("proposalId", proposalId),
                        )
                    }
                }
            }
        }
        if (result.statusCode == 200) entries.remove(proposalId, entry)
        return result
    }

    suspend fun confirm(
        ownerScope: String,
        proposalId: String,
        commandId: String,
        authorized: () -> Boolean = { true },
    ): RemoteIrisActionHttpResult {
        if (proposalId.isBlank() || !validCommandId(commandId)) {
            return error(400, "IRIS_ACTION_INVALID_REQUEST")
        }
        if (!authorized()) return error(403, "IRIS_CONTROL_REQUIRED")
        val now = nowMillis()
        prune(now)
        val entry = entries[proposalId]
            ?: return error(404, "IRIS_ACTION_NOT_FOUND")
        if (entry.ownerScope != ownerScope) return error(404, "IRIS_ACTION_NOT_FOUND")
        var immediate: RemoteIrisActionHttpResult? = null
        var removeEntry = false
        synchronized(entry) {
            when (entry.state) {
                State.CANCELLED -> immediate = error(404, "IRIS_ACTION_NOT_FOUND")
                State.COMPLETED -> immediate = entry.outcome?.let { previous ->
                    if (entry.commandId == commandId) previous
                    else error(409, "IRIS_ACTION_COMMAND_CONFLICT")
                } ?: error(409, "IRIS_ACTION_IN_PROGRESS")
                State.RUNNING -> immediate = error(409, "IRIS_ACTION_IN_PROGRESS")
                State.READY -> when {
                    entries[proposalId] !== entry -> immediate = error(404, "IRIS_ACTION_NOT_FOUND")
                    now >= entry.expiresAtMs -> {
                        entry.state = State.CANCELLED
                        removeEntry = true
                        immediate = error(410, "IRIS_ACTION_EXPIRED")
                    }
                    !authorized() -> immediate = error(403, "IRIS_CONTROL_REQUIRED")
                    else -> entry.state = State.RUNNING
                }
            }
        }
        if (removeEntry) entries.remove(proposalId, entry)
        immediate?.let { return it }
        val outcome = try {
            entry.deferred.commit(commandId)
        } catch (failure: Throwable) {
            synchronized(entry) {
                if (entry.state == State.RUNNING) entry.state = State.READY
            }
            throw failure
        }
        val result = when (outcome) {
            is IrisOutcome.Failure -> RemoteIrisActionHttpResult(
                statusCode = 409,
                body = JSONObject()
                    .put("ok", false)
                    .put("error", outcome.error.messageKey)
                    .put("error_code", outcome.error.code.name)
                    .apply { outcome.error.field?.let { put("field", it) } },
            )
            is IrisOutcome.Success -> when (val committed = outcome.value) {
                is IrisCommitResult.Completed -> RemoteIrisActionHttpResult(
                    statusCode = 200,
                    body = encodeCompleted(entry.deferred.actionId.value, committed),
                )
                is IrisCommitResult.Accepted -> RemoteIrisActionHttpResult(
                    statusCode = 202,
                    body = JSONObject()
                        .put("ok", true)
                        .put("status", "accepted")
                        .put("job_id", committed.operationId),
                )
            }
        }
        synchronized(entry) {
            entry.commandId = commandId
            entry.outcome = result
            entry.terminalAtMs = nowMillis()
            entry.state = State.COMPLETED
        }
        return result
    }

    private fun encodeCompleted(
        actionId: String,
        committed: IrisCommitResult.Completed,
    ): JSONObject {
        val result = committed.result
        val output = JSONObject()
            .put("ok", true)
            .put("status", "completed")
            .put("action", actionId)
            .put("value", IrisComputeValueJson.encode(result.value))
            .put("basis", result.evidence.basis.name.lowercase())
            .put("source", result.evidence.source)
            .put("sampled_at_epoch_ms", result.evidence.sampledAtEpochMs)
        result.evidence.sourceVersion?.let { output.put("source_version", it.toString()) }
        if (result.evidence.inputRevisions.isNotEmpty()) {
            output.put("input_revisions", JSONObject().apply {
                result.evidence.inputRevisions.forEach { (id, revision) -> put(id.value, revision) }
            })
        }
        if (result.evidence.limitations.isNotEmpty()) {
            output.put("limitations", org.json.JSONArray(result.evidence.limitations))
        }
        return output
    }

    private fun prune(now: Long) {
        entries.entries.removeAll { (_, entry) ->
            synchronized(entry) {
                when (entry.state) {
                    State.RUNNING -> false
                    State.CANCELLED -> true
                    State.COMPLETED -> {
                        val terminalAt = entry.terminalAtMs ?: entry.createdAtMs
                        now < terminalAt || now - terminalAt >= retentionMillis
                    }
                    State.READY -> now < entry.createdAtMs || now - entry.createdAtMs >= retentionMillis
                }
            }
        }
    }

    private fun validCommandId(value: String): Boolean =
        value.length in 8..96 && value.all { it.isLetterOrDigit() || it in "._:-" }

    private fun error(statusCode: Int, code: String): RemoteIrisActionHttpResult =
        RemoteIrisActionHttpResult(statusCode, JSONObject().put("ok", false).put("error", code))
}
