package com.indigo.mobileobservatory.remote.shared

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

const val REMOTE_IRIS_ASK_PATH = "/api/v1/iris/ask"
const val REMOTE_IRIS_RESULT_PATH = "/api/v1/iris/result"
const val REMOTE_IRIS_CANCEL_PATH = "/api/v1/iris/cancel"
const val REMOTE_IRIS_ACTION_CONFIRM_PATH = "/api/v1/iris/action/confirm"
const val REMOTE_IRIS_ACTION_CANCEL_PATH = "/api/v1/iris/action/cancel"
const val REMOTE_LIVE_IRIS_ASK_PATH = "/api/v1/live/iris/ask"
const val REMOTE_LIVE_IRIS_RESULT_PATH = "/api/v1/live/iris/result"
const val REMOTE_LIVE_IRIS_CANCEL_PATH = "/api/v1/live/iris/cancel"
const val REMOTE_IRIS_VIEWER_COOKIE = "indigo_iris_viewer"
const val REMOTE_IRIS_COOLDOWN_SECONDS = 60
const val REMOTE_IRIS_MAX_QUESTION_CHARS = 2_000
const val REMOTE_IRIS_MIN_REQUEST_ID_CHARS = 8
const val REMOTE_IRIS_MAX_REQUEST_ID_CHARS = 96
const val REMOTE_IRIS_MAX_BODY_CHARS = 16 * 1024
const val REMOTE_IRIS_VIEWER_COOKIE_MAX_AGE_SECONDS = 30 * 24 * 60 * 60
const val REMOTE_IRIS_MAX_ANSWER_CHARS = 16_000
const val REMOTE_IRIS_ACTION_CONFIRM_TIMEOUT_MS = 6L * 60L * 60_000L + 120_000L

data class RemoteIrisAvailability(
    val version: Int,
    val cooldownSeconds: Int,
    val cooldownApplies: Boolean,
)

fun parseRemoteIrisAvailability(root: JsonObject?): RemoteIrisAvailability? {
    root ?: return null
    val version = root.integer("version") ?: return null
    val cooldownSeconds = root.integer("cooldownSeconds") ?: return null
    if (version !in 1..100 || cooldownSeconds !in 1..3_600) return null
    return RemoteIrisAvailability(
        version = version,
        cooldownSeconds = cooldownSeconds,
        cooldownApplies = root.bool("cooldownApplies") ?: true,
    )
}

data class RemoteIrisPendingAction(
    val proposalId: String,
    val actionId: String,
    val title: String,
    val current: String,
    val requested: String,
    val detail: String,
    val confirmLabel: String,
    val expiresAtEpochMs: Long? = null,
)

data class RemoteIrisUiState(
    val available: Boolean = false,
    val cooldownApplies: Boolean = true,
    val cooldownSeconds: Int = 0,
    val cooldownRemainingSeconds: Int = 0,
    val busy: Boolean = false,
    val pendingQuestion: String? = null,
    val answer: String? = null,
    val answerQuestion: String? = null,
    val pendingAction: RemoteIrisPendingAction? = null,
    val actionMessageCode: String? = null,
    val errorCode: String? = null,
)

fun validRemoteIrisRequestId(value: String): Boolean =
    value.length in REMOTE_IRIS_MIN_REQUEST_ID_CHARS..REMOTE_IRIS_MAX_REQUEST_ID_CHARS &&
        value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._:-" }

fun normalizeRemoteIrisQuestion(value: String): String? {
    val question = value.trim()
    if (question.isEmpty() || question.length > REMOTE_IRIS_MAX_QUESTION_CHARS) return null
    if (question.any { it.code < 0x20 && it != '\t' && it != '\n' && it != '\r' || it.code == 0x7f || it.code == 0xfeff }) {
        return null
    }
    return question
}

fun encodeRemoteIrisAskRequest(requestId: String, question: String): String = buildJsonObject {
    put("requestId", requestId)
    put("question", question)
}.toString()

fun encodeRemoteIrisJobRequest(jobId: String): String = buildJsonObject {
    put("jobId", jobId)
}.toString()

fun encodeRemoteIrisActionRequest(proposalId: String, commandId: String? = null): String = buildJsonObject {
    put("proposalId", proposalId)
    commandId?.let { put("commandId", it) }
}.toString()

private fun JsonObject.pendingAction(): RemoteIrisPendingAction? {
    val proposalId = nonEmptyString("proposalId") ?: return null
    val actionId = nonEmptyString("actionId") ?: return null
    val title = nonEmptyString("title") ?: return null
    val current = str("current") ?: return null
    val requested = nonEmptyString("requested") ?: return null
    val detail = nonEmptyString("detail") ?: return null
    val confirmLabel = nonEmptyString("confirmLabel") ?: return null
    return RemoteIrisPendingAction(
        proposalId = proposalId,
        actionId = actionId,
        title = title,
        current = current,
        requested = requested,
        detail = detail,
        confirmLabel = confirmLabel,
        expiresAtEpochMs = long("expiresAtEpochMs"),
    )
}

enum class RemoteIrisAskKind {
    ACCEPTED,
    RATE_LIMITED,
    PAUSED,
    CONFLICT,
    UNAVAILABLE,
    INVALID,
    UNAUTHORIZED,
}

data class RemoteIrisAskOutcome(
    val kind: RemoteIrisAskKind,
    val jobId: String? = null,
    val status: String? = null,
    val answer: String? = null,
    val duplicate: Boolean = false,
    val retryAfterSeconds: Int? = null,
    val errorCode: String? = null,
)

enum class RemoteIrisPollKind {
    JOB,
    PAUSED,
    NOT_FOUND,
    UNAUTHORIZED,
    UNAVAILABLE,
}

data class RemoteIrisPollOutcome(
    val kind: RemoteIrisPollKind,
    val jobId: String? = null,
    val status: String? = null,
    val answer: String? = null,
    val errorCode: String? = null,
    val pendingAction: RemoteIrisPendingAction? = null,
)

enum class RemoteIrisCancelKind {
    CANCELLED,
    PAUSED,
    NOT_FOUND,
    UNAUTHORIZED,
    UNAVAILABLE,
}

data class RemoteIrisCancelOutcome(
    val kind: RemoteIrisCancelKind,
    val jobId: String? = null,
    val status: String? = null,
)

fun parseRemoteIrisAskOutcome(
    statusCode: Int,
    body: String,
    retryAfterHeader: String? = null,
): RemoteIrisAskOutcome {
    val root = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull()
    val errorCode = root?.nonEmptyString("error") ?: root?.nonEmptyString("code")
    return when (statusCode) {
        in 200..299 -> {
            val jobId = root?.nonEmptyString("jobId")
            if (jobId == null || root.str("ok") == "false") {
                RemoteIrisAskOutcome(RemoteIrisAskKind.UNAVAILABLE, errorCode = "IRIS_INVALID_RESPONSE")
            } else {
                RemoteIrisAskOutcome(
                    kind = RemoteIrisAskKind.ACCEPTED,
                    jobId = jobId,
                    status = root.nonEmptyString("status") ?: "accepted",
                    answer = root.nonEmptyString("answer"),
                    duplicate = root.bool("duplicate") ?: false,
                )
            }
        }
        400 -> RemoteIrisAskOutcome(RemoteIrisAskKind.INVALID, errorCode = "IRIS_INVALID_REQUEST")
        401 -> RemoteIrisAskOutcome(RemoteIrisAskKind.UNAUTHORIZED, errorCode = "IRIS_UNAUTHORIZED")
        409 -> if (errorCode == "LIVE_PAUSED") {
            RemoteIrisAskOutcome(RemoteIrisAskKind.PAUSED, errorCode = errorCode)
        } else {
            RemoteIrisAskOutcome(RemoteIrisAskKind.CONFLICT, errorCode = errorCode ?: "IRIS_REQUEST_CONFLICT")
        }
        429 -> RemoteIrisAskOutcome(
            kind = RemoteIrisAskKind.RATE_LIMITED,
            retryAfterSeconds = (root?.integer("retryAfterSeconds")
                ?: retryAfterHeader?.trim()?.toIntOrNull()
                ?: REMOTE_IRIS_COOLDOWN_SECONDS).coerceIn(1, REMOTE_IRIS_COOLDOWN_SECONDS),
        )
        else -> RemoteIrisAskOutcome(
            kind = RemoteIrisAskKind.UNAVAILABLE,
            errorCode = errorCode ?: "IRIS_UNAVAILABLE",
        )
    }
}

fun parseRemoteIrisPollOutcome(statusCode: Int, body: String): RemoteIrisPollOutcome {
    val root = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull()
    val errorCode = root?.nonEmptyString("error") ?: root?.nonEmptyString("code")
    return when (statusCode) {
        200 -> {
            val jobId = root?.nonEmptyString("jobId")
            val status = root?.nonEmptyString("status")
            if (root == null || root.str("ok") == "false" || jobId == null || status == null) {
                RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE, errorCode = "IRIS_INVALID_RESPONSE")
            } else {
                RemoteIrisPollOutcome(
                    kind = RemoteIrisPollKind.JOB,
                    jobId = jobId,
                    status = status,
                    answer = root.nonEmptyString("answer"),
                    errorCode = root.nonEmptyString("error"),
                    pendingAction = root.obj("pendingAction")?.pendingAction(),
                )
            }
        }
        401 -> RemoteIrisPollOutcome(RemoteIrisPollKind.UNAUTHORIZED, errorCode = "IRIS_UNAUTHORIZED")
        404 -> RemoteIrisPollOutcome(RemoteIrisPollKind.NOT_FOUND, errorCode = "IRIS_JOB_NOT_FOUND")
        409 -> if (errorCode == "LIVE_PAUSED") {
            RemoteIrisPollOutcome(RemoteIrisPollKind.PAUSED, errorCode = errorCode)
        } else {
            RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE, errorCode = errorCode ?: "IRIS_JOB_UNAVAILABLE")
        }
        else -> RemoteIrisPollOutcome(
            kind = RemoteIrisPollKind.UNAVAILABLE,
            errorCode = errorCode ?: "IRIS_UNAVAILABLE",
        )
    }
}

fun parseRemoteIrisCancelOutcome(statusCode: Int, body: String): RemoteIrisCancelOutcome {
    val root = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull()
    val errorCode = root?.nonEmptyString("error") ?: root?.nonEmptyString("code")
    return when (statusCode) {
        200 -> {
            val jobId = root?.nonEmptyString("jobId")
            if (root == null || root.str("ok") == "false" || jobId == null) {
                RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAVAILABLE)
            } else {
                RemoteIrisCancelOutcome(
                    kind = RemoteIrisCancelKind.CANCELLED,
                    jobId = jobId,
                    status = root.nonEmptyString("status") ?: "cancelled",
                )
            }
        }
        401 -> RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAUTHORIZED)
        404 -> RemoteIrisCancelOutcome(RemoteIrisCancelKind.NOT_FOUND)
        409 -> if (errorCode == "LIVE_PAUSED") {
            RemoteIrisCancelOutcome(RemoteIrisCancelKind.PAUSED)
        } else {
            RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAVAILABLE)
        }
        else -> RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAVAILABLE)
    }
}

enum class RemoteIrisActionKind {
    COMPLETED,
    ACCEPTED,
    NOT_FOUND,
    CONFLICT,
    EXPIRED,
    UNAUTHORIZED,
    INVALID,
    UNAVAILABLE,
}

data class RemoteIrisActionOutcome(
    val kind: RemoteIrisActionKind,
    val status: String? = null,
    val jobId: String? = null,
    val errorCode: String? = null,
)

fun parseRemoteIrisActionOutcome(statusCode: Int, body: String): RemoteIrisActionOutcome {
    val root = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull()
    val errorCode = root?.nonEmptyString("error") ?: root?.nonEmptyString("error_code")
    if (statusCode in 200..299 && root?.str("ok") != "false") {
        val status = root?.nonEmptyString("status") ?: "completed"
        return RemoteIrisActionOutcome(
            kind = if (status == "accepted") RemoteIrisActionKind.ACCEPTED else RemoteIrisActionKind.COMPLETED,
            status = status,
            jobId = root?.nonEmptyString("job_id"),
        )
    }
    val kind = when (statusCode) {
        400 -> RemoteIrisActionKind.INVALID
        401 -> RemoteIrisActionKind.UNAUTHORIZED
        404 -> RemoteIrisActionKind.NOT_FOUND
        409 -> RemoteIrisActionKind.CONFLICT
        410 -> RemoteIrisActionKind.EXPIRED
        else -> RemoteIrisActionKind.UNAVAILABLE
    }
    return RemoteIrisActionOutcome(kind, errorCode = errorCode)
}

internal fun RemoteIrisAskOutcome.toJson(): JsonObject = buildJsonObject {
    put("ok", kind == RemoteIrisAskKind.ACCEPTED)
    put("kind", JsonPrimitive(kind.name))
    jobId?.let { put("jobId", it) }
    status?.let { put("status", it) }
    answer?.let { put("answer", it) }
    duplicate.takeIf { it }?.let { put("duplicate", it) }
    retryAfterSeconds?.let { put("retryAfterSeconds", it) }
    errorCode?.let { put("error", it) }
}
