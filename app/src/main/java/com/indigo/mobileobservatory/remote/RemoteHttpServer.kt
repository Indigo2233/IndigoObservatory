package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.media.mediaRevision

import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_ASK_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_CANCEL_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_MAX_BODY_CHARS
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_RESULT_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_VIEWER_COOKIE
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_VIEWER_COOKIE_MAX_AGE_SECONDS
import com.indigo.mobileobservatory.remote.shared.REMOTE_LIVE_IRIS_ASK_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_LIVE_IRIS_CANCEL_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_LIVE_IRIS_RESULT_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_ACTION_CANCEL_PATH
import com.indigo.mobileobservatory.remote.shared.REMOTE_IRIS_ACTION_CONFIRM_PATH
import com.indigo.mobileobservatory.remote.shared.normalizeRemoteIrisQuestion
import com.indigo.mobileobservatory.remote.shared.validRemoteIrisRequestId
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import com.indigo.mobileobservatory.media.MediaUsageRegistry
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

internal class RemoteHttpServer(
    port: Int,
    private val credentials: RemoteCredentials,
    private val host: RemoteHostPort,
    private val pageHtml: String,
    private val sessions: RemoteSessionRegistry = RemoteSessionRegistry(),
    private val controlAuthority: RemoteControlAuthority = RemoteControlAuthority(),
    private val commandLedger: RemoteCommandLedger = RemoteCommandLedger(),
    private val webAssets: RemoteWebAssetStore? = null,
    private val downloadTickets: RemoteDownloadTicketRegistry = RemoteDownloadTicketRegistry(),
    private val bodyDrainTimeoutMs: Long = 500L,
    private val renderPreview: (java.io.File, Int, () -> Boolean) -> RemoteFilePreview? = ::renderRemoteFilePreview,
    private val renderSizedPreview: ((java.io.File, Int, () -> Boolean, Int?) -> RemoteFilePreview?)? = null,
    private val previewFocus: (
        EncodedRemoteFrame,
        com.indigo.mobileobservatory.camera.Roi,
        com.indigo.mobileobservatory.camera.FocusTarget
    ) -> String? = ::focusPreview,
    private val liveBroadcast: RemoteLiveBroadcast = RemoteLiveBroadcast(),
    private val liveStackStats: () -> RemoteLiveStackStats = { RemoteLiveStackStats() },
    private val irisGateway: RemoteIrisGateway? = null,
    private val irisActionPort: RemoteIrisActionPort? = null,
    private val inspect: ((RemoteRequestContext, Map<String, String>) -> RemoteInspectionPayload?)? = null,
    private val review: ((RemoteRequestContext, JSONObject) -> JSONObject?)? = null,
    private val irisViewerSecret: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) },
    private val acceptsControl: () -> Boolean = { true },
) : NanoHTTPD(port) {
    init {
        require(irisViewerSecret.size >= 16) { "Iris viewer secret must be at least 16 bytes." }
    }

    @Volatile
    private var lastClientCount = 0

    fun activeClientCount(): Int = sessions.activeCount()

    override fun serve(session: IHTTPSession): Response {
        return try {
            if (session.method != Method.POST && requestHasUnsupportedBody(session)) {
                return badRequest("request body is not supported")
            }
            when {
                session.method == Method.GET && session.uri == "/healthz" ->
                    secure(newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "ok"))
                session.method == Method.GET && session.uri == "/session" -> openSession(session)
                session.method == Method.GET && session.uri == "/" -> indexResponse()
                session.method == Method.GET && session.uri == "/live" -> liveIndex(session)
                session.method == Method.GET && session.uri == "/api/v1/live/state" -> liveState(session)
                session.method == Method.GET && session.uri == "/api/v1/live/frame.jpg" -> liveFrame(session)
                session.method == Method.GET && session.uri == REMOTE_IRIS_RESULT_PATH ->
                    authenticated(session) { context, _ -> irisWorkspaceResult(session, context) }
                session.method == Method.GET && session.uri == REMOTE_LIVE_IRIS_RESULT_PATH ->
                    irisLiveResult(session)
                session.method == Method.POST -> servePost(session)
                session.method == Method.GET && session.uri == "/api/v1/state" ->
                    authenticated(session) { context, count ->
                        val active = context.control.isController && context.checkControl()
                        val panel = if (active && context.role == RemoteSessionRole.CONTROL) {
                            session.parameters["cameraPanel"]?.singleOrNull()?.takeIf { it == "image" || it == "device" || it == "both" }
                        } else null
                        runBlocking { irisGateway?.enforcePolicy() }
                        val raw = host.statusJson(context.copy(cameraPanel = panel), count)
                        // Gathering telemetry may cross an epoch handoff.
                        val activeNow = active && context.checkControl()
                        val projected = projectRemoteStatus(raw, context, activeNow)
                        val body = appendIrisAvailability(projected, RemoteIrisChannel.WORKSPACE, activeNow)
                        secure(noStore(newFixedLengthResponse(
                            Response.Status.OK,
                            "application/json; charset=utf-8",
                            body
                        )))
                    }
                session.method == Method.GET && session.uri == "/api/v1/horizon" ->
                    authenticated(session) { context, _ -> horizon(context) }
                session.method == Method.GET && session.uri == "/api/v1/inspection" ->
                    authenticated(session) { context, _ -> inspection(session, context) }
                session.method == Method.GET && session.uri == "/api/v1/focus/preview" ->
                    authenticated(session) { context, _ -> measureFocus(session, context) }
                session.method == Method.GET && session.uri.startsWith("/api/v1/frame/") ->
                    authenticated(session) { context, _ -> frame(session, context) }
                session.method == Method.GET && session.uri == "/api/v1/files" ->
                    authenticated(session) { context, _ -> listFiles(session, context) }
                session.method == Method.GET && session.uri.startsWith("/api/v1/files/") &&
                    session.uri.endsWith("/preview") ->
                    authenticated(session) { context, _ -> previewFile(session, context) }
                session.method == Method.GET && session.uri.startsWith("/api/v1/files/") ->
                    authenticated(session) { context, _ -> downloadFile(session, context) }
                session.method == Method.GET && webAssets != null -> staticAsset(session.uri.removePrefix("/"))
                else -> secure(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "not found"))
            }
        } catch (failure: Throwable) {
            secure(newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json; charset=utf-8",
                RemoteCommandCodec.failure("remote request failed")
            )).apply { closeConnection(true) }
        }
    }

    private fun servePost(session: IHTTPSession): Response {
        // NanoHTTPD reuses the same input stream for the next request. Even an
        // unauthorized POST must leave it at a clean boundary or close the socket.
        val length = parseContentLength(header(session, "content-length"))
        if (length == null || header(session, "transfer-encoding") != null) {
            return badRequest("fixed content-length is required")
        }
        val body = PostBody(session.inputStream, length)
        val response = if (session.uri == REMOTE_LIVE_IRIS_ASK_PATH || session.uri == REMOTE_LIVE_IRIS_CANCEL_PATH) {
            when (session.uri) {
                REMOTE_LIVE_IRIS_ASK_PATH -> irisLiveAsk(session, body)
                else -> irisLiveCancel(session, body)
            }
        } else authenticated(session) { context, _ ->
            when {
                session.uri == "/api/v1/files/import" -> importFile(session, context, body)
                session.uri == "/api/v1/control" -> control(session, context, body)
                session.uri == "/api/v1/inspection/review" -> reviewGroup(session, context, body)
                session.uri == "/api/v1/command" -> executeCommand(session, context, body)
                session.uri == REMOTE_IRIS_ASK_PATH -> irisWorkspaceAsk(session, context, body)
                session.uri == REMOTE_IRIS_CANCEL_PATH -> irisWorkspaceCancel(session, context, body)
                session.uri == REMOTE_IRIS_ACTION_CONFIRM_PATH -> irisActionConfirm(session, context, body)
                session.uri == REMOTE_IRIS_ACTION_CANCEL_PATH -> irisActionCancel(session, context, body)
                session.uri == HostStarMapFovEndpoint.PATH ->
                    starMapFov(session, context, body)
                session.uri.startsWith("/api/v1/files/") && session.uri.endsWith("/ticket") ->
                    issueDownloadTicket(session, context)
                else -> notFound()
            }
        }
        if (body.hasRemaining()) {
            val closeImmediately = response.isCloseConnection ||
                response.status == Response.Status.UNAUTHORIZED ||
                response.status == Response.Status.FORBIDDEN ||
                response.status == Response.Status.CONFLICT ||
                response.status == Response.Status.NOT_FOUND ||
                response.status == Response.Status.PAYLOAD_TOO_LARGE
            if (closeImmediately || !body.finish(bodyDrainTimeoutMs * 1_000_000L)) {
                response.closeConnection(true)
            }
        }
        return response
    }

    private data class IrisAskPayload(val requestId: String, val question: String)

    private fun irisJson(status: Response.Status, body: JSONObject): Response =
        secure(noStore(newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString())))

    private fun irisError(
        status: Response.Status,
        code: String,
        retryAfterSeconds: Int? = null,
    ): Response {
        val body = JSONObject().put("ok", false).put("error", code)
        retryAfterSeconds?.let { body.put("retryAfterSeconds", it) }
        val response = irisJson(status, body)
        retryAfterSeconds?.let { response.addHeader("Retry-After", it.toString()) }
        return response
    }

    private fun irisWorkspaceScope(context: RemoteRequestContext, activeController: Boolean): String =
        if (activeController) {
            "controller:${context.sessionId}:${context.control.epoch}"
        } else {
            "workspace:${context.role.name}:${context.sessionId}"
        }

    private fun irisLiveScope(generation: Long, cookie: String): String =
        "live:$generation:" + irisViewerKey(irisViewerSecret, "owner:$cookie")

    private fun validIrisJobId(value: String): Boolean =
        value.length in 8..128 && value.all { it.isLetterOrDigit() || it in "._:-" }

    private fun irisCookie(session: IHTTPSession, name: String): String? =
        header(session, "cookie").orEmpty().split(';')
            .map(String::trim)
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            ?.takeIf(String::isNotEmpty)

    private fun resolveIrisViewer(session: IHTTPSession, anchor: String): Pair<String, Boolean> {
        val existing = irisCookie(session, REMOTE_IRIS_VIEWER_COOKIE)
            ?.takeIf { isValidIrisViewerKey(irisViewerSecret, it) }
        if (existing != null) return existing to false
        // Unsigned or forged cookies are ignored. Requests without a valid
        // Host-issued cookie derive one stable anonymous identity from the
        // authenticated session or Live session, so clearing or changing the
        // cookie cannot reset a cooldown.
        return irisViewerKey(irisViewerSecret, "anchor:$anchor") to true
    }

    private fun withIrisViewerCookie(response: Response, viewerKey: String, created: Boolean): Response {
        if (created) {
            response.addHeader(
                "Set-Cookie",
                "$REMOTE_IRIS_VIEWER_COOKIE=$viewerKey; Path=/; Max-Age=$REMOTE_IRIS_VIEWER_COOKIE_MAX_AGE_SECONDS; HttpOnly; SameSite=Strict"
            )
        }
        return response
    }

    private fun parseIrisAsk(body: PostBody): IrisAskPayload? {
        val raw = body.json(REMOTE_IRIS_MAX_BODY_CHARS) ?: return null
        if (raw.length > REMOTE_IRIS_MAX_BODY_CHARS) return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (json.keys().asSequence().any { it != "requestId" && it != "question" }) return null
        val requestId = (json.opt("requestId") as? String)?.takeIf(::validRemoteIrisRequestId) ?: return null
        val question = (json.opt("question") as? String)?.let(::normalizeRemoteIrisQuestion) ?: return null
        return IrisAskPayload(requestId, question)
    }

    private fun parseIrisJobId(body: PostBody): String? {
        val raw = body.json(1_024) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (json.keys().asSequence().any { it != "jobId" }) return null
        return (json.opt("jobId") as? String)?.takeIf(::validIrisJobId)
    }

    private fun irisAdmissionResponse(outcome: RemoteIrisAdmitOutcome, requestId: String): Response =
        when (outcome) {
            is RemoteIrisAdmitOutcome.Admitted -> {
                val body = JSONObject()
                    .put("ok", true)
                    .put("jobId", outcome.jobId)
                    .put("requestId", requestId)
                    .put("status", outcome.status)
                    .put("duplicate", outcome.duplicate)
                outcome.answer?.let { body.put("answer", it) }
                irisJson(if (outcome.duplicate) Response.Status.OK else Response.Status.ACCEPTED, body)
            }
            is RemoteIrisAdmitOutcome.Throttled ->
                irisError(Response.Status.TOO_MANY_REQUESTS, "IRIS_RATE_LIMITED", outcome.retryAfterSeconds)
            RemoteIrisAdmitOutcome.Conflict -> irisError(Response.Status.CONFLICT, "IRIS_REQUEST_CONFLICT")
            RemoteIrisAdmitOutcome.Disabled -> irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_DISABLED")
            RemoteIrisAdmitOutcome.Busy -> irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_BUSY")
            RemoteIrisAdmitOutcome.Invalid -> irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
            RemoteIrisAdmitOutcome.Unavailable -> irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        }

    private fun irisPollResponse(outcome: RemoteIrisPollOutcome): Response = when (outcome) {
        is RemoteIrisPollOutcome.Job -> {
            val body = JSONObject()
                .put("ok", true)
                .put("jobId", outcome.jobId)
                .put("status", outcome.status)
            outcome.answer?.let { body.put("answer", it) }
            outcome.errorCode?.let { body.put("error", it) }
            outcome.pendingAction?.let { body.put("pendingAction", it.toJson()) }
            irisJson(Response.Status.OK, body)
        }
        RemoteIrisPollOutcome.NotFound -> irisError(Response.Status.NOT_FOUND, "IRIS_JOB_NOT_FOUND")
        RemoteIrisPollOutcome.Unavailable -> irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
    }

    private fun irisCancelResponse(outcome: RemoteIrisCancelOutcome): Response = when (outcome) {
        is RemoteIrisCancelOutcome.Stopped -> irisJson(
            Response.Status.OK,
            JSONObject().put("ok", true).put("jobId", outcome.jobId).put("status", outcome.status)
        )
        RemoteIrisCancelOutcome.NotFound -> irisError(Response.Status.NOT_FOUND, "IRIS_JOB_NOT_FOUND")
        RemoteIrisCancelOutcome.Unavailable -> irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
    }

    private fun irisWorkspaceAsk(
        session: IHTTPSession,
        context: RemoteRequestContext,
        body: PostBody,
    ): Response {
        val gateway = irisGateway ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        if (!requestHasJsonContent(session)) return irisError(Response.Status.BAD_REQUEST, "IRIS_JSON_REQUIRED")
        if (!requestHasSameOrigin(session)) return irisError(Response.Status.FORBIDDEN, "IRIS_ORIGIN_REJECTED")
        val payload = parseIrisAsk(body) ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
        val active = context.role == RemoteSessionRole.CONTROL && context.checkControl()
        val (viewerKey, created) = resolveIrisViewer(session, "ws:${context.sessionId}")
        val outcome = runBlocking {
            gateway.ask(RemoteIrisAdmission(
                channel = RemoteIrisChannel.WORKSPACE,
                ownerScope = irisWorkspaceScope(context, active),
                viewerKey = viewerKey,
                activeController = active,
                requestId = payload.requestId,
                question = payload.question,
                fingerprint = remoteIrisFingerprint(payload.question),
                controlGeneration = if (active) context.control.epoch else null,
            ))
        }
        return withIrisViewerCookie(irisAdmissionResponse(outcome, payload.requestId), viewerKey, created)
    }

    private fun irisWorkspaceResult(session: IHTTPSession, context: RemoteRequestContext): Response {
        val gateway = irisGateway ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        val jobId = session.parameters["jobId"]?.singleOrNull()?.takeIf(::validIrisJobId)
            ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
        val active = context.role == RemoteSessionRole.CONTROL && context.checkControl()
        val outcome = runBlocking {
            gateway.poll(irisWorkspaceScope(context, active), jobId)
        }
        return irisPollResponse(outcome)
    }

    private fun irisWorkspaceCancel(
        session: IHTTPSession,
        context: RemoteRequestContext,
        body: PostBody,
    ): Response {
        val gateway = irisGateway ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        if (!requestHasJsonContent(session)) return irisError(Response.Status.BAD_REQUEST, "IRIS_JSON_REQUIRED")
        if (!requestHasSameOrigin(session)) return irisError(Response.Status.FORBIDDEN, "IRIS_ORIGIN_REJECTED")
        val jobId = parseIrisJobId(body) ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
        val active = context.role == RemoteSessionRole.CONTROL && context.checkControl()
        val outcome = runBlocking {
            gateway.cancel(irisWorkspaceScope(context, active), jobId)
        }
        return irisCancelResponse(outcome)
    }

    private data class IrisActionConfirmPayload(
        val proposalId: String,
        val commandId: String?,
    )

    private fun parseIrisActionPayload(body: PostBody, requireCommandId: Boolean): IrisActionConfirmPayload? {
        val raw = body.json(1_024) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val allowed = if (requireCommandId) setOf("proposalId", "commandId") else setOf("proposalId")
        if (json.keys().asSequence().any { it !in allowed }) return null
        val proposalId = (json.opt("proposalId") as? String)?.takeIf(::validIrisJobId) ?: return null
        val commandId = if (requireCommandId) {
            (json.opt("commandId") as? String)?.takeIf { value ->
                value.length in 8..96 && value.all { it.isLetterOrDigit() || it in "._:-" }
            } ?: return null
        } else null
        return IrisActionConfirmPayload(proposalId, commandId)
    }

    private fun irisActionResponse(result: RemoteIrisActionHttpResult): Response =
        irisJson(Response.Status.lookup(result.statusCode) ?: Response.Status.OK, result.body)

    private fun irisActionConfirm(
        session: IHTTPSession,
        context: RemoteRequestContext,
        body: PostBody,
    ): Response {
        val port = irisActionPort ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        if (!requestHasJsonContent(session)) return irisError(Response.Status.BAD_REQUEST, "IRIS_JSON_REQUIRED")
        if (!requestHasSameOrigin(session)) return irisError(Response.Status.FORBIDDEN, "IRIS_ORIGIN_REJECTED")
        val active = context.role == RemoteSessionRole.CONTROL && context.checkControl()
        if (!active) return irisError(Response.Status.FORBIDDEN, "IRIS_CONTROL_REQUIRED")
        val payload = parseIrisActionPayload(body, requireCommandId = true)
            ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_ACTION_INVALID_REQUEST")
        val result = runBlocking {
            port.confirmIrisAction(
                ownerScope = irisWorkspaceScope(context, activeController = true),
                proposalId = payload.proposalId,
                commandId = payload.commandId!!,
                authorized = { context.checkControl() },
            )
        }
        return irisActionResponse(result)
    }

    private fun irisActionCancel(
        session: IHTTPSession,
        context: RemoteRequestContext,
        body: PostBody,
    ): Response {
        val port = irisActionPort ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        if (!requestHasJsonContent(session)) return irisError(Response.Status.BAD_REQUEST, "IRIS_JSON_REQUIRED")
        if (!requestHasSameOrigin(session)) return irisError(Response.Status.FORBIDDEN, "IRIS_ORIGIN_REJECTED")
        val active = context.role == RemoteSessionRole.CONTROL && context.checkControl()
        if (!active) return irisError(Response.Status.FORBIDDEN, "IRIS_CONTROL_REQUIRED")
        val payload = parseIrisActionPayload(body, requireCommandId = false)
            ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_ACTION_INVALID_REQUEST")
        return irisActionResponse(port.cancelIrisAction(
            ownerScope = irisWorkspaceScope(context, activeController = true),
            proposalId = payload.proposalId,
        ))
    }

    private fun confirmLiveIrisSession(session: IHTTPSession): Pair<String, RemoteLiveSessionSnapshot>? {
        val cookie = liveSessionId(session) ?: return null
        val initial = liveBroadcast.touchLiveSession(cookie) ?: return null
        val snapshot = liveBroadcast.confirmLiveSession(cookie, initial.generation) ?: return null
        return cookie to snapshot
    }

    private fun irisLiveAsk(session: IHTTPSession, body: PostBody): Response {
        val gateway = irisGateway ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        val (liveCookie, live) = confirmLiveIrisSession(session) ?: return liveUnauthorized()
        if (!requestHasJsonContent(session)) return irisError(Response.Status.BAD_REQUEST, "IRIS_JSON_REQUIRED")
        if (!requestHasSameOrigin(session)) return irisError(Response.Status.FORBIDDEN, "IRIS_ORIGIN_REJECTED")
        if (live.status == RemoteLiveBroadcastStatus.PAUSED) {
            return liveError(Response.Status.CONFLICT, REMOTE_LIVE_CODE_PAUSED)
        }
        val payload = parseIrisAsk(body) ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
        val (viewerKey, created) = resolveIrisViewer(session, "live:$liveCookie")
        val outcome = runBlocking {
            gateway.ask(RemoteIrisAdmission(
                channel = RemoteIrisChannel.LIVE,
                ownerScope = irisLiveScope(live.generation, liveCookie),
                viewerKey = viewerKey,
                activeController = false,
                requestId = payload.requestId,
                question = payload.question,
                fingerprint = remoteIrisFingerprint(payload.question),
            ))
        }
        return withIrisViewerCookie(irisAdmissionResponse(outcome, payload.requestId), viewerKey, created)
    }

    private fun irisLiveResult(session: IHTTPSession): Response {
        val gateway = irisGateway ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        val (liveCookie, live) = confirmLiveIrisSession(session) ?: return liveUnauthorized()
        if (live.status == RemoteLiveBroadcastStatus.PAUSED) {
            return liveError(Response.Status.CONFLICT, REMOTE_LIVE_CODE_PAUSED)
        }
        val jobId = session.parameters["jobId"]?.singleOrNull()?.takeIf(::validIrisJobId)
            ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
        val outcome = runBlocking { gateway.poll(irisLiveScope(live.generation, liveCookie), jobId) }
        return irisPollResponse(outcome)
    }

    private fun irisLiveCancel(session: IHTTPSession, body: PostBody): Response {
        val gateway = irisGateway ?: return irisError(Response.Status.SERVICE_UNAVAILABLE, "IRIS_UNAVAILABLE")
        val (liveCookie, live) = confirmLiveIrisSession(session) ?: return liveUnauthorized()
        if (!requestHasJsonContent(session)) return irisError(Response.Status.BAD_REQUEST, "IRIS_JSON_REQUIRED")
        if (!requestHasSameOrigin(session)) return irisError(Response.Status.FORBIDDEN, "IRIS_ORIGIN_REJECTED")
        val jobId = parseIrisJobId(body) ?: return irisError(Response.Status.BAD_REQUEST, "IRIS_INVALID_REQUEST")
        val outcome = runBlocking { gateway.cancel(irisLiveScope(live.generation, liveCookie), jobId) }
        return irisCancelResponse(outcome)
    }

    private fun appendIrisAvailability(
        body: String,
        channel: RemoteIrisChannel,
        activeController: Boolean,
    ): String {
        val availability = irisGateway?.availability(channel, activeController) ?: return body
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return body
        root.put("iris", JSONObject()
            .put("version", availability.version)
            .put("cooldownSeconds", availability.cooldownSeconds)
            .put("cooldownApplies", availability.cooldownApplies))
        return root.toString()
    }

    // The media importer reads in small blocks. Track partial consumption as it
    // can reject a file before reading any bytes, or fail partway through.
    private class PostBody(private val source: InputStream, val length: Long) : InputStream() {
        private var remaining = length

        override fun read(): Int {
            if (remaining == 0L) return -1
            return source.read().also { if (it >= 0) remaining-- }
        }

        override fun read(buffer: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (remaining == 0L) return -1
            return source.read(buffer, off, minOf(remaining, len.toLong()).toInt()).also {
                if (it > 0) remaining -= it
            }
        }

        // UTF-8 needs at most three bytes per UTF-16 code unit.
        fun json(maxChars: Int): String? = jsonBytes(maxChars * 3L)

        fun jsonBytes(maxBytes: Long): String? {
            if (length > maxBytes) return null
            val bytes = readBytes()
            return if (remaining == 0L) bytes.decodeToString() else null
        }

        fun hasRemaining(): Boolean = remaining > 0L

        fun finish(timeoutNs: Long): Boolean {
            if (remaining == 0L) return true
            // Do not wait for an entire rejected SER upload.
            if (remaining > 64 * 1024L) return false
            val deadlineNs = System.nanoTime() + timeoutNs.coerceAtLeast(1L)
            val buffer = ByteArray(minOf(remaining, 4096).toInt())
            return try {
                while (remaining > 0L) {
                    val available = source.available()
                    if (available > 0) {
                        val toRead = minOf(remaining, available.toLong(), buffer.size.toLong()).toInt()
                        if (read(buffer, 0, toRead) <= 0) return false
                        continue
                    }
                    val waitNs = deadlineNs - System.nanoTime()
                    if (waitNs <= 0L) return false
                    val sleepMs = minOf(5L, (waitNs + 999_999L) / 1_000_000L).coerceAtLeast(1L)
                    Thread.sleep(sleepMs)
                }
                true
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun indexResponse(): Response {
        val webIndex = webAssets?.open("index.html")
        if (webIndex != null) {
            return assetResponse(webIndex)
        }
        return secure(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", pageHtml))
    }

    private fun staticAsset(path: String): Response {
        val asset = webAssets?.open(path)
            ?: return secure(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "not found"))
        return assetResponse(asset)
    }

    private fun assetResponse(asset: RemoteWebAsset): Response {
        val input = asset.openStream()
        val response = if (asset.length >= 0L) {
            newFixedLengthResponse(
                Response.Status.OK,
                asset.mimeType,
                input,
                asset.length
            )
        } else {
            newChunkedResponse(Response.Status.OK, asset.mimeType, input)
        }
        response.addHeader("Cache-Control", asset.cacheControl)
        return secure(response)
    }

    private fun liveIndex(session: IHTTPSession): Response {
        if (!session.parameters.containsKey("code")) return indexResponse()
        val result = liveBroadcast.openLiveSession(
            code = session.parameters["code"]?.singleOrNull(),
            existingSessionId = liveSessionId(session)
        )
        return when (result) {
            is RemoteLiveOpenResult.Opened -> secure(noStore(newFixedLengthResponse(
                Response.Status.REDIRECT_SEE_OTHER,
                MIME_PLAINTEXT,
                ""
            ).apply {
                addHeader("Location", "/live")
                addHeader(
                    "Set-Cookie",
                    "$REMOTE_LIVE_COOKIE=${result.sessionId}; Path=/; HttpOnly; SameSite=Strict"
                )
            }))
            RemoteLiveOpenResult.AtCapacity ->
                liveError(Response.Status.SERVICE_UNAVAILABLE, REMOTE_LIVE_CODE_LIMIT_REACHED)
            RemoteLiveOpenResult.InvalidOrRevoked ->
                liveError(Response.Status.UNAUTHORIZED, REMOTE_LIVE_CODE_REVOKED)
        }
    }

    private fun liveState(session: IHTTPSession): Response {
        val cookie = liveSessionId(session)
        val initial = liveBroadcast.touchLiveSession(cookie) ?: return liveUnauthorized()
        val mainFrame = host.frame("main")?.let { RemoteLiveFrameInfo(it.sequence, it.capturedAtMs) }
        val stackFrame = host.frame("stack")?.let { RemoteLiveFrameInfo(it.sequence, it.capturedAtMs) }
        val current = liveBroadcast.confirmLiveSession(cookie, initial.generation)
            ?: return liveUnauthorized()
        val stats = if (current.config.showStackStats) liveStackStats() else RemoteLiveStackStats()
        runBlocking { irisGateway?.enforcePolicy() }
        val body = appendIrisAvailability(
            buildRemoteLiveStateJson(
                snapshot = current,
                nowMs = liveBroadcast.nowMs(),
                mainFrame = mainFrame,
                stackFrame = stackFrame,
                stackStats = stats
            ),
            RemoteIrisChannel.LIVE,
            activeController = false,
        )
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            body
        )))
    }

    private fun liveFrame(session: IHTTPSession): Response {
        val cookie = liveSessionId(session)
        val initial = liveBroadcast.touchLiveSession(cookie) ?: return liveUnauthorized()
        val values = session.parameters["source"]
        // Malformed source queries are 400; a known source excluded by sourceMode is 403.
        if (values == null || values.size != 1) {
            return liveError(Response.Status.BAD_REQUEST, REMOTE_LIVE_CODE_INVALID_SOURCE)
        }
        val source = values[0].trim().lowercase()
        if (source != "main" && source != "stack") {
            return liveError(Response.Status.BAD_REQUEST, REMOTE_LIVE_CODE_INVALID_SOURCE)
        }
        if (source !in initial.config.sourceMode.publicSources) {
            return liveError(Response.Status.FORBIDDEN, REMOTE_LIVE_CODE_FORBIDDEN_SOURCE)
        }
        if (initial.status == RemoteLiveBroadcastStatus.PAUSED) {
            return liveError(Response.Status.CONFLICT, REMOTE_LIVE_CODE_PAUSED)
        }
        // Read the cached frame before the final authority check so a stop,
        // rotate or pause during the read cannot be answered with 204.
        val frame = host.frame(source)
        val current = liveBroadcast.confirmLiveSession(cookie, initial.generation)
            ?: return liveUnauthorized()
        if (current.status == RemoteLiveBroadcastStatus.PAUSED) {
            return liveError(Response.Status.CONFLICT, REMOTE_LIVE_CODE_PAUSED)
        }
        if (source !in current.config.sourceMode.publicSources) {
            return liveError(Response.Status.FORBIDDEN, REMOTE_LIVE_CODE_FORBIDDEN_SOURCE)
        }
        if (frame == null) {
            return secure(noStore(newFixedLengthResponse(
                Response.Status.NO_CONTENT,
                MIME_PLAINTEXT,
                ""
            ).apply {
                addHeader("X-Indigo-Live-Generation", current.generation.toString())
            }))
        }
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "image/jpeg",
            ByteArrayInputStream(frame.jpeg),
            frame.jpeg.size.toLong()
        ).apply {
            addHeader("ETag", "\"${frame.sequence}\"")
            addHeader("X-Indigo-Live-Generation", current.generation.toString())
        }))
    }

    private fun openSession(session: IHTTPSession): Response {
        val token = session.parameters["token"]?.firstOrNull()
        val role = credentials.roleFor(token) ?: return unauthorized()
        val clientKind = parseClientKind(session.parameters["client"]?.firstOrNull())
        val grant = sessions.issue(role, clientKind)
        return secure(newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "").apply {
            addHeader("Location", "/")
            addHeader(
                "Set-Cookie",
                "$COOKIE_NAME=${grant.sessionId}; Path=/; HttpOnly; SameSite=Strict"
            )
            addHeader("Cache-Control", "no-store")
            addHeader("X-Indigo-Role", role.name)
            addHeader("X-Indigo-Protocol", REMOTE_PROTOCOL_VERSION.toString())
        })
    }

    private fun executeCommand(session: IHTTPSession, context: RemoteRequestContext, input: PostBody): Response {
        if (context.role != RemoteSessionRole.CONTROL) {
            return forbidden("control session required")
        }
        if (!context.checkControl()) {
            return conflict(controlRequiredMessage(context))
        }
        if (!requestHasJsonContent(session)) {
            return badRequest("application/json is required")
        }
        if (!requestHasSameOrigin(session)) {
            return forbidden("cross-origin command rejected")
        }
        val body = input.json(512 * 1024) ?: return badRequest("invalid command length")
        val envelope = runCatching { RemoteCommandCodec.parseEnvelope(body) }
            .getOrElse { return badRequest(it.message ?: "invalid command") }
        val scopeKey = "${context.sessionId}:${context.control.epoch}"
        val fingerprint = envelope.command.toString()
        val result = commandLedger.executeOnce(scopeKey, envelope.commandId, fingerprint) {
            if (!context.checkControl()) {
                RemoteCommandCodec.failure("control authority changed")
            } else {
                host.execute(context, envelope)
            }
        }
        if (result.fingerprintMismatch) {
            return conflict("commandId was already used for a different request")
        }
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            result.body
        ).apply {
            addHeader("X-Indigo-Command-Replayed", result.duplicate.toString())
        }))
    }

    private fun starMapFov(
        session: IHTTPSession,
        context: RemoteRequestContext,
        input: PostBody
    ): Response {
        if (context.role != RemoteSessionRole.CONTROL) {
            return forbidden("control session required")
        }
        if (!context.checkControl()) {
            return conflict(controlRequiredMessage(context))
        }
        if (!requestHasJsonContent(session)) {
            return badRequest("application/json is required")
        }
        if (!requestHasSameOrigin(session)) {
            return forbidden("cross-origin star map request rejected")
        }
        val body = input.json(HostStarMapFovEndpoint.MAX_REQUEST_CHARS)
            ?: return badRequest("invalid star map geometry length")
        return when (val result = HostStarMapFovEndpoint.compute(body)) {
            is HostStarMapFovResult.Ok -> secure(noStore(newFixedLengthResponse(
                Response.Status.OK,
                "application/json; charset=utf-8",
                result.body
            )))
            is HostStarMapFovResult.Invalid -> badRequest(result.message)
            is HostStarMapFovResult.Unavailable -> secure(noStore(newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json; charset=utf-8",
                RemoteCommandCodec.failure(result.message)
            )))
        }
    }

    private fun control(session: IHTTPSession, context: RemoteRequestContext, input: PostBody): Response {
        if (context.role != RemoteSessionRole.CONTROL) {
            return forbidden("control session required")
        }
        if (!requestHasJsonContent(session)) {
            return badRequest("application/json is required")
        }
        if (!requestHasSameOrigin(session)) {
            return forbidden("cross-origin control request rejected")
        }
        val body = input.json(4_096) ?: return badRequest("invalid control length")
        if (body.length > 4_096) return badRequest("control request is too large")
        val request = runCatching { JSONObject(body) }.getOrNull()
            ?: return badRequest("invalid control request")
        val action = request.optString("action").trim().lowercase()
        val credential = header(session, CONTROL_HEADER)
        val instanceId = remoteInstanceId(session)
        return when (action) {
            "claim", "takeover" -> {
                val grant = controlAuthority.claim(
                    sessionId = context.sessionId,
                    role = context.role,
                    instanceId = instanceId,
                    takeover = action == "takeover",
                    acceptsControl = acceptsControl
                )
                val status = if (grant.granted) Response.Status.OK else Response.Status.CONFLICT
                secure(noStore(newFixedLengthResponse(
                    status,
                    "application/json; charset=utf-8",
                    controlResultJson(grant.granted, grant.message, grant.state, grant.credential)
                )))
            }
            "heartbeat" -> {
                if (credential.isNullOrBlank()) {
                    return controlConflict(
                        "control credential required",
                        controlAuthority.observe(context.sessionId, context.role)
                    )
                }
                val state = controlAuthority.heartbeat(context.sessionId, credential)
                if (!state.isController) {
                    return controlConflict("control lease is not active", state)
                }
                secure(noStore(newFixedLengthResponse(
                    Response.Status.OK,
                    "application/json; charset=utf-8",
                    controlResultJson(true, "control heartbeat", state, null)
                )))
            }
            "release" -> {
                if (credential.isNullOrBlank()) {
                    return controlConflict(
                        "control credential required",
                        controlAuthority.observe(context.sessionId, context.role)
                    )
                }
                if (!controlAuthority.release(context.sessionId, credential)) {
                    return controlConflict(
                        "control credential is not active",
                        controlAuthority.observe(context.sessionId, context.role)
                    )
                }
                secure(noStore(newFixedLengthResponse(
                    Response.Status.OK,
                    "application/json; charset=utf-8",
                    controlResultJson(
                        true,
                        "control released",
                        controlAuthority.observe(context.sessionId, context.role),
                        null
                    )
                )))
            }
            else -> badRequest("unsupported control action")
        }
    }

    private data class FocusSource(val epoch: Long, val frame: EncodedRemoteFrame)
    @Volatile private var focusSource: FocusSource? = null
    private val focusSlot = java.util.concurrent.Semaphore(1)

    private fun measureFocus(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        fun parameter(key: String) = session.parameters[key]?.singleOrNull()
        val source = focusSource
        if (source == null || source.epoch != context.control.epoch ||
            parameter("sequence")?.toLongOrNull() != source.frame.sequence) return notFound()
        fun sourceActive() = host.frame("main")?.sourceEpoch == source.frame.sourceEpoch
        if (!sourceActive()) return notFound()
        val target = com.indigo.mobileobservatory.camera.FocusTarget.entries.firstOrNull { it.name == parameter("target") }
            ?: return badRequest("invalid focus target")
        val roi = com.indigo.mobileobservatory.camera.Roi(
            parameter("x")?.toIntOrNull() ?: return badRequest("invalid x"),
            parameter("y")?.toIntOrNull() ?: return badRequest("invalid y"),
            parameter("w")?.toIntOrNull() ?: return badRequest("invalid width"),
            parameter("h")?.toIntOrNull() ?: return badRequest("invalid height")
        )
        if (!focusSlot.tryAcquire()) return conflict("focus busy")
        try {
            val result = previewFocus(source.frame, roi, target) ?: return badRequest("invalid focus region")
            if (!context.checkControl()) return conflict(controlRequiredMessage(context))
            if (!sourceActive()) return notFound()
            return secure(noStore(newFixedLengthResponse(Response.Status.OK, "application/json", result)))
        } finally {
            focusSlot.release()
        }
    }

    private fun frame(session: IHTTPSession, context: RemoteRequestContext): Response {
        val kind = session.uri.removePrefix("/api/v1/frame/").removeSuffix(".jpg")
        if (kind !in setOf("main", "stack", "guide")) {
            return secure(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "frame unavailable"))
        }
        val active = context.control.isController && context.checkControl()
        val allowed = when (kind) {
            "main", "stack" -> true
            "guide" -> active
            else -> false
        }
        if (!allowed) {
            return forbidden("guide frame requires active host control")
        }
        host.frameRequested(kind)
        val frame = host.frame(kind)
            ?: return secure(newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, ""))
        if (kind == "main" && active) focusSource = FocusSource(context.control.epoch, frame)
        val etag = "\"${frame.sequence}\""
        if (header(session, "if-none-match") == etag) {
            return secure(newFixedLengthResponse(Response.Status.NOT_MODIFIED, MIME_PLAINTEXT, "").apply {
                addHeader("ETag", etag)
            })
        }
        return secure(newFixedLengthResponse(
            Response.Status.OK,
            "image/jpeg",
            ByteArrayInputStream(frame.jpeg),
            frame.jpeg.size.toLong()
        ).apply {
            addHeader("ETag", etag)
            addHeader("Cache-Control", "private, max-age=0, must-revalidate")
        })
    }

    private fun horizon(context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        val payload = host.horizonJson() ?: return notFound()
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK, "application/json; charset=utf-8", payload
        )))
    }

    private fun listFiles(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return inspectionConflict(context)
        val port = host as? RemoteFilePort ?: return notFound()
        val scope = session.parameters["scope"]?.firstOrNull()
        val offset = session.parameters["offset"]?.firstOrNull()?.toIntOrNull() ?: 0
        val limit = session.parameters["limit"]?.firstOrNull()?.toIntOrNull() ?: 100
        val query = session.parameters["q"]?.firstOrNull()
        val data = try {
            port.listRemoteFiles(context, scope, offset, limit, query)
        } catch (failure: Exception) {
            if (!context.checkControl()) return inspectionConflict(context)
            throw failure
        }
        if (!context.checkControl()) return inspectionConflict(context)
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            data
        )))
    }

    private fun issueDownloadTicket(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        if (!requestHasSameOrigin(session)) return forbidden("cross-origin download ticket rejected")
        if (!requestHasJsonContent(session)) return badRequest("application/json is required")
        val id = session.uri
            .removePrefix("/api/v1/files/")
            .removeSuffix("/ticket")
        if (id.isEmpty() || id.contains('/')) return notFound()
        val port = host as? RemoteFilePort ?: return notFound()
        val download = port.openRemoteFile(context, id) ?: return notFound()
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        if (!download.file.isFile) return notFound()
        val ticket = downloadTickets.issue(context.sessionId, id, context.control.epoch)
        val encodedId = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val encodedTicket = URLEncoder.encode(ticket.ticket, "UTF-8").replace("+", "%20")
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            JSONObject()
                .put("ok", true)
                .put("url", "/api/v1/files/$encodedId?ticket=$encodedTicket")
                .put("expiresAt", Instant.ofEpochMilli(ticket.expiresAtMs).toString())
                .toString()
        )))
    }

    // Bound native decoder memory without serializing state, STOP or lease requests.
    private val previewSlot = java.util.concurrent.Semaphore(1)
    private val inspectionSlot = java.util.concurrent.Semaphore(1)
    private val reviewSlot = java.util.concurrent.Semaphore(1)
    private val reviewOpenSlot = java.util.concurrent.Semaphore(1)
    private val reviewThumbnailSlot = java.util.concurrent.Semaphore(1)

    // Allow a just-cancelled reader a short time to unwind. Cleanup and
    // device commands never queue here. Keep all other reads single-flight.
    private fun java.util.concurrent.Semaphore.takeReadSlot(transition: Boolean): Boolean =
        if (transition) tryAcquire(120, java.util.concurrent.TimeUnit.MILLISECONDS) else tryAcquire()

    private fun inspectionConflict(context: RemoteRequestContext, busy: String? = null): Response {
        val body = JSONObject().put("ok", false).put("code", if (busy == null) "control_lost" else "busy")
            .put("message", busy ?: controlRequiredMessage(context))
        return secure(noStore(newFixedLengthResponse(Response.Status.CONFLICT,
            "application/json; charset=utf-8", body.toString())))
    }

    // observe() already authenticated this exact credential for the request. A new claim,
    // even for the same session, replaces its epoch. Inside per-row decoder cancellation
    // probes check the lease (including expiry) without hashing the credential on every row.
    // The endpoint revalidates the original credential before returning private data.
    private fun inspectionGrant(context: RemoteRequestContext) = context.copy(checkControl = {
        context.role == RemoteSessionRole.CONTROL && context.control.isController &&
            controlAuthority.isEpochActive(context.sessionId, context.control.epoch)
    })

    // A missing group asks the client to discard its keys. Never report a
    // transient read failure as disappearance, or expose host paths in errors.
    private fun inspectionFailure(context: RemoteRequestContext, failure: Exception): Response {
        if (!context.checkControl()) return inspectionConflict(context)
        return when {
            failure.message == "source_changed" -> secure(noStore(newFixedLengthResponse(
                Response.Status.CONFLICT, "application/json",
                JSONObject().put("ok", false).put("code", "source_changed").put("message", "source changed").toString())))
            failure is java.util.concurrent.CancellationException || failure.message == "cancelled" ||
                failure.message == "session_gone" || failure is NoSuchElementException || failure is java.io.FileNotFoundException -> notFound()
            failure.message == "memory_budget" || failure is IOException ->
                secure(noStore(newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE,
                    "application/json", RemoteCommandCodec.failure("inspection unavailable"))))
            failure is IllegalArgumentException || failure is org.json.JSONException -> badRequest("invalid inspection")
            else -> secure(noStore(newFixedLengthResponse(Response.Status.INTERNAL_ERROR,
                "application/json", RemoteCommandCodec.failure("inspection failed"))))
        }
    }

    private fun reviewGroup(session: IHTTPSession, request: RemoteRequestContext, input: PostBody): Response {
        val context = inspectionGrant(request)
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return inspectionConflict(context)
        if (!requestHasJsonContent(session)) return badRequest("application/json is required")
        if (!requestHasSameOrigin(session)) return forbidden("cross-origin request rejected")
        val body = input.jsonBytes(96L * 1024) ?: return badRequest("invalid request length")
        val data = try { JSONObject(body) } catch (_: Exception) { return badRequest("invalid review") }
        if (data.optLong("epoch", -1L) != context.control.epoch) return inspectionConflict(context)
        val handler = review ?: return notFound()
        val action = data.optString("action")
        val cancel = action in setOf("stop", "close", "cancelReplacement")
        val slot = if (action == "open") reviewOpenSlot else reviewSlot
        if (!cancel && !slot.takeReadSlot(action == "page" || action == "open"))
            return inspectionConflict(context, "review busy".takeIf { context.checkControl() })
        try {
            if (!context.checkControl()) return inspectionConflict(context)
            val result = try { handler(context, data) } catch (e: Exception) { return inspectionFailure(context, e) }
            if (!context.checkControl() || !request.checkControl()) return inspectionConflict(context)
            if (result == null) return notFound()
            return secure(noStore(newFixedLengthResponse(Response.Status.OK, "application/json", result.toString())))
        } finally {
            if (!cancel) slot.release()
        }
    }

    private fun inspection(session: IHTTPSession, request: RemoteRequestContext): Response {
        val context = inspectionGrant(request)
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        val query = session.parameters.mapValues { (_, values) ->
            values.singleOrNull()?.takeIf { it.length <= 256 } ?: return badRequest("invalid inspection")
        }
        if (!context.control.isController || !context.checkControl() ||
            query["epoch"]?.toLongOrNull() != context.control.epoch) return inspectionConflict(context)
        val read = inspect ?: return notFound()
        // Waiting for a live source must not occupy the generic preview or control channel.
        val release = query["action"] in setOf("release", "cancelMeasurement", "cancelOpen")
        val slot = if (query["action"] == "reviewThumb") reviewThumbnailSlot else inspectionSlot
        if (!release && !slot.takeReadSlot(query["action"] in setOf("pin", "reviewThumb")))
            return inspectionConflict(context, "inspection busy".takeIf { context.checkControl() })
        try {
            if (!context.checkControl()) return inspectionConflict(context)
            val payload = try { read(context, query) } catch (e: Exception) { return inspectionFailure(context, e) }
            if (!context.checkControl() || !request.checkControl()) return inspectionConflict(context)
            if (payload == null) return notFound()
            return secure(noStore(newFixedLengthResponse(Response.Status.OK, payload.type,
                ByteArrayInputStream(payload.bytes, 0, payload.length), payload.length.toLong())))
        } finally {
            if (!release) slot.release()
        }
    }

    private fun previewFile(session: IHTTPSession, request: RemoteRequestContext): Response {
        val context = inspectionGrant(request)
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return inspectionConflict(context)
        val id = session.uri.removePrefix("/api/v1/files/").removeSuffix("/preview")
        if (id.isEmpty() || '/' in id) return notFound()
        val index = session.parameters["frame"]?.singleOrNull()?.toIntOrNull()?.takeIf { it >= 0 }
            ?: return badRequest("invalid preview frame")
        val rawSize = session.parameters["size"]?.singleOrNull()
        val expected = session.parameters["revision"]?.let { it.singleOrNull() ?: return badRequest("invalid revision") }
        val sizePx = if (rawSize == null) {
            null
        } else {
            rawSize.toIntOrNull()?.takeIf { it in 64..1024 }
                ?: return badRequest("invalid preview size")
        }
        if (!previewSlot.tryAcquire()) return inspectionConflict(context, "preview busy")
        try {
            val source = (host as? RemoteFilePort)?.openRemoteFile(context, id)
            fun current() = context.checkControl() && request.checkControl()
            if (!current()) return inspectionConflict(context)
            if (source == null) return notFound()
            if (expected != null && expected != source.file.mediaRevision())
                return if (current()) notFound() else inspectionConflict(context)
            val frame = try {
                when {
                    renderSizedPreview != null ->
                        renderSizedPreview.invoke(source.file, index, context.checkControl, sizePx)
                    sizePx != null ->
                        renderRemoteFilePreview(source.file, index, context.checkControl, sizePx)
                    else ->
                        renderPreview(source.file, index, context.checkControl)
                }
            } catch (_: Exception) {
                null
            }
            if (!current()) return inspectionConflict(context)
            val changed = expected != null && expected != source.file.mediaRevision()
            if (!current()) return inspectionConflict(context)
            if (changed) return notFound()
            if (frame == null || index >= frame.count) return notFound()
            return secure(noStore(newFixedLengthResponse(
                Response.Status.OK, "image/jpeg", ByteArrayInputStream(frame.jpeg), frame.jpeg.size.toLong()
            ).apply { addHeader("X-Indigo-Frame-Count", frame.count.toString()) }))
        } finally {
            previewSlot.release()
        }
    }

    private fun downloadFile(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        val port = host as? RemoteFilePort ?: return notFound()
        val id = session.uri.removePrefix("/api/v1/files/")
        if (id.isEmpty() || id.contains('/')) return notFound()
        val ticket = session.parameters["ticket"]?.firstOrNull()
        val effective = if (ticket != null) {
            // A client sending both headers and a ticket must still spend the ticket.
            if (!downloadTickets.consume(ticket, context.sessionId, id, context.control.epoch)) {
                return conflict("download ticket is invalid or expired")
            }
            context.copy(
                control = context.control.copy(isController = true),
                checkControl = { controlAuthority.isEpochActive(context.sessionId, context.control.epoch) }
            )
        } else {
            if (!context.checkControl()) return conflict(controlRequiredMessage(context))
            context
        }
        if (!effective.checkControl()) return conflict(controlRequiredMessage(context))
        val download = port.openRemoteFile(effective, id) ?: return notFound()
        if (!effective.checkControl()) return conflict(controlRequiredMessage(context))
        val file = download.file
        if (!file.isFile) return notFound()
        val encodedName = URLEncoder.encode(download.downloadName, "UTF-8").replace("+", "%20")
        val lease = try {
            MediaUsageRegistry.acquire(file, waitForExclusive = false)
        } catch (_: IllegalStateException) {
            return conflict("source busy")
        } catch (_: IllegalArgumentException) {
            return notFound()
        }
        var handedOff = false
        var opened: FileInputStream? = null
        try {
            if (!effective.checkControl()) return conflict(controlRequiredMessage(context))
            val input = FileInputStream(file).also { opened = it }
            val stream = object : java.io.FilterInputStream(input) {
                override fun close() {
                    try { super.close() } finally { lease.close() }
                }
            }
            return secure(noStore(newFixedLengthResponse(
                Response.Status.OK, download.mimeType, stream, input.channel.size()
            ).apply {
                addHeader("Content-Disposition", "attachment; filename*=UTF-8''$encodedName")
                addHeader("Accept-Ranges", "none")
            })).also { handedOff = true }
        } catch (_: java.io.FileNotFoundException) {
            return notFound()
        } finally {
            if (!handedOff) try { opened?.close() } finally { lease.close() }
        }
    }

    private fun importFile(session: IHTTPSession, context: RemoteRequestContext, input: PostBody): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        if (!requestHasSameOrigin(session)) return forbidden("cross-origin upload rejected")
        if (!requestHasBinaryContent(session)) return badRequest("application/octet-stream is required")
        val port = host as? RemoteMediaImportPort ?: return notFound()
        val name = session.parameters["name"]?.firstOrNull()?.trim().orEmpty()
        if (name.isEmpty() || name.length > 255 || name.any { it.isISOControl() || it in "/\\:*?\"<>|" }) {
            return badRequest("file name is invalid")
        }
        val mime = session.parameters["mime"]?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
        val length = input.length
        if (length <= 0L) return badRequest("file is empty")
        if (length > MAX_UPLOAD_BYTES) return badRequest("file exceeds upload limit")
        val result = port.importRemoteMedia(context, name, mime, length, input)
        val status = when (result.status) {
            200 -> Response.Status.OK
            401 -> Response.Status.UNAUTHORIZED
            403 -> Response.Status.FORBIDDEN
            404 -> Response.Status.NOT_FOUND
            409 -> Response.Status.CONFLICT
            413 -> Response.Status.PAYLOAD_TOO_LARGE
            415 -> Response.Status.UNSUPPORTED_MEDIA_TYPE
            in 400..499 -> Response.Status.BAD_REQUEST
            else -> Response.Status.INTERNAL_ERROR
        }
        return secure(noStore(newFixedLengthResponse(
            status,
            "application/json; charset=utf-8",
            result.json
        )))
    }

    private inline fun authenticated(
        session: IHTTPSession,
        block: (RemoteRequestContext, Int) -> Response
    ): Response {
        val grant = sessions.touch(sessionId(session)) ?: return unauthorized()
        val credential = header(session, CONTROL_HEADER)
        val control = controlAuthority.observe(grant.sessionId, grant.role, credential)
        val context = RemoteRequestContext(
            sessionId = grant.sessionId,
            role = grant.role,
            clientKind = grant.clientKind,
            control = control,
            checkControl = { controlAuthority.isActive(grant.sessionId, credential) }
        )
        val count = sessions.activeCount()
        if (count != lastClientCount) {
            lastClientCount = count
            host.clientsChanged(count)
        }
        return block(context, count)
    }

    private fun parseContentLength(raw: String?): Long? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty() || !text.all { it in '0'..'9' }) return null
        return text.toLongOrNull()
    }

    private fun requestHasUnsupportedBody(session: IHTTPSession): Boolean {
        if (header(session, "transfer-encoding") != null) return true
        val rawLength = header(session, "content-length") ?: return false
        val length = parseContentLength(rawLength) ?: return true
        return length > 0L
    }

    private fun requestHasJsonContent(session: IHTTPSession): Boolean =
        header(session, "content-type")
            ?.substringBefore(';')
            ?.trim()
            ?.equals("application/json", ignoreCase = true) == true

    private fun requestHasBinaryContent(session: IHTTPSession): Boolean =
        header(session, "content-type")
            ?.substringBefore(';')
            ?.trim()
            ?.equals("application/octet-stream", ignoreCase = true) == true

    private fun requestHasSameOrigin(session: IHTTPSession): Boolean {
        val origin = header(session, "origin") ?: return true
        val requestHost = header(session, "host") ?: return false
        return origin.equals("http://$requestHost", ignoreCase = true)
    }

    private fun sessionId(session: IHTTPSession): String? {
        val cookie = header(session, "cookie").orEmpty()
        return cookie.split(';')
            .map(String::trim)
            .firstOrNull { it.startsWith("$COOKIE_NAME=") }
            ?.substringAfter('=')
            ?.takeIf(String::isNotEmpty)
    }

    private fun liveSessionId(session: IHTTPSession): String? =
        header(session, "cookie").orEmpty()
            .split(';')
            .map(String::trim)
            .firstOrNull { it.startsWith("$REMOTE_LIVE_COOKIE=") }
            ?.substringAfter('=')
            ?.takeIf(String::isNotEmpty)

    private fun header(session: IHTTPSession, name: String): String? =
        session.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun parseClientKind(value: String?): RemoteClientKind {
        val normalized = value?.trim().orEmpty()
        return if (normalized.isEmpty()) RemoteClientKind.WEB
        else RemoteClientKind.entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
            ?: RemoteClientKind.UNKNOWN
    }

    private fun remoteInstanceId(session: IHTTPSession): String {
        val raw = header(session, INSTANCE_HEADER)?.trim().orEmpty()
        return if (raw.length in 1..128 && raw.all { it.isLetterOrDigit() || it in "._:-" }) {
            raw
        } else {
            // Keep a first claim possible for legacy clients. Without a stable
            // instance, claiming an existing lease must be an explicit takeover.
            java.util.UUID.randomUUID().toString()
        }
    }

    private fun controlRequiredMessage(context: RemoteRequestContext): String =
        if (context.control.held) {
            "another control client currently owns the host"
        } else {
            "claim control after opening a control link"
        }

    private fun controlJson(state: RemoteControlState): JSONObject =
        JSONObject()
            .put("held", state.held)
            .put("isController", state.isController)
            .put("expiresAt", state.expiresAtMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
            .put("epoch", state.epoch)

    private fun controlResultJson(
        ok: Boolean,
        message: String,
        state: RemoteControlState,
        credential: String?
    ): String = JSONObject()
        .put("ok", ok)
        .put("message", message)
        .put("control", controlJson(state))
        .apply {
            if (credential != null) put("credential", credential)
        }
        .toString()

    private fun controlConflict(message: String, state: RemoteControlState): Response =
        secure(noStore(newFixedLengthResponse(
            Response.Status.CONFLICT,
            "application/json; charset=utf-8",
            controlResultJson(false, message, state, null)
        )))

    private fun unauthorized(): Response =
        secure(noStore(newFixedLengthResponse(Response.Status.UNAUTHORIZED, "application/json; charset=utf-8",
            RemoteCommandCodec.failure("open the control or viewer link from the host QR code"))))

    private fun forbidden(message: String): Response =
        secure(noStore(newFixedLengthResponse(Response.Status.FORBIDDEN, "application/json; charset=utf-8",
            RemoteCommandCodec.failure(message))))

    private fun conflict(message: String): Response =
        secure(noStore(newFixedLengthResponse(Response.Status.CONFLICT, "application/json; charset=utf-8",
            RemoteCommandCodec.failure(message))))

    private fun badRequest(message: String): Response =
        secure(noStore(newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8",
            RemoteCommandCodec.failure(message))).apply {
            addHeader("Connection", "close")
        })

    private fun notFound(): Response =
        secure(noStore(newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json; charset=utf-8",
            RemoteCommandCodec.failure("file not found"))))

    private fun liveUnauthorized(): Response =
        liveError(Response.Status.UNAUTHORIZED, REMOTE_LIVE_CODE_REVOKED)

    private fun liveError(status: Response.Status, code: String): Response =
        secure(noStore(newFixedLengthResponse(
            status,
            "application/json; charset=utf-8",
            JSONObject().put("ok", false).put("code", code).toString()
        )))

    private fun noStore(response: Response): Response = response.apply {
        addHeader("Cache-Control", "no-store")
    }

    private fun secure(response: Response): Response = response.apply {
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("X-Frame-Options", "SAMEORIGIN")
        addHeader("Referrer-Policy", "no-referrer")
        addHeader(
            "Content-Security-Policy",
            "default-src 'self'; img-src 'self' data: blob:; " +
                "style-src 'self' 'unsafe-inline'; " +
                "script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; " +
                "connect-src 'self'; worker-src 'self' blob:; font-src 'self' data:; " +
                "frame-ancestors 'self'; base-uri 'self'; form-action 'self'"
        )
    }

    private companion object {
        const val COOKIE_NAME = "indigo_remote"
        const val CONTROL_HEADER = "x-indigo-control"
        const val INSTANCE_HEADER = "x-indigo-instance"
        const val MAX_UPLOAD_BYTES = 8L * 1024L * 1024L * 1024L
    }
}

internal fun irisViewerKey(secret: ByteArray, subject: String): String {
    require(secret.size >= 16) { "Iris viewer secret must be at least 16 bytes." }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("indigo-iris-viewer\n$subject".toByteArray(Charsets.UTF_8))
        .copyOf(16)
    val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    return "iv1.$encoded.${irisViewerSignature(secret, encoded)}"
}

internal fun isValidIrisViewerKey(secret: ByteArray, value: String): Boolean {
    if (secret.size < 16) return false
    val parts = value.split('.')
    if (parts.size != 3 || parts[0] != "iv1" || parts[1].length != 22 || parts[2].length != 22) {
        return false
    }
    val expected = irisViewerSignature(secret, parts[1])
    return MessageDigest.isEqual(
        expected.toByteArray(Charsets.US_ASCII),
        parts[2].toByteArray(Charsets.US_ASCII),
    )
}

private fun irisViewerSignature(secret: ByteArray, encodedSubject: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret, "HmacSHA256"))
    val signature = mac.doFinal(encodedSubject.toByteArray(Charsets.US_ASCII)).copyOf(16)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(signature)
}
