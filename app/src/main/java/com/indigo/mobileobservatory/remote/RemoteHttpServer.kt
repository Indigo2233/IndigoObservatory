package com.indigo.mobileobservatory.remote

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.time.Instant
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
    private val previewFocus: (
        EncodedRemoteFrame,
        com.indigo.mobileobservatory.camera.Roi,
        com.indigo.mobileobservatory.camera.FocusTarget
    ) -> String? = ::focusPreview,
    private val liveBroadcast: RemoteLiveBroadcast = RemoteLiveBroadcast(),
    private val liveStackStats: () -> RemoteLiveStackStats = { RemoteLiveStackStats() }
) : NanoHTTPD(port) {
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
                session.method == Method.POST -> servePost(session)
                session.method == Method.GET && session.uri == "/api/v1/state" ->
                    authenticated(session) { context, count ->
                        val active = context.control.isController && context.checkControl()
                        val panel = if (active && context.role == RemoteSessionRole.CONTROL) {
                            session.parameters["cameraPanel"]?.singleOrNull()?.takeIf { it == "image" || it == "device" || it == "both" }
                        } else null
                        val raw = host.statusJson(context.copy(cameraPanel = panel), count)
                        secure(noStore(newFixedLengthResponse(
                            Response.Status.OK,
                            "application/json; charset=utf-8",
                            // Gathering telemetry may cross an epoch handoff.
                            projectRemoteStatus(raw, context, active && context.checkControl())
                        )))
                    }
                session.method == Method.GET && session.uri == "/api/v1/horizon" ->
                    authenticated(session) { context, _ -> horizon(context) }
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
                RemoteCommandCodec.failure(failure.message ?: "remote request failed")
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
        val response = authenticated(session) { context, _ ->
            when {
                session.uri == "/api/v1/files/import" -> importFile(session, context, body)
                session.uri == "/api/v1/control" -> control(session, context, body)
                session.uri == "/api/v1/command" -> executeCommand(session, context, body)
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

        fun json(maxChars: Int): String? {
            // UTF-8 needs at most three bytes per UTF-16 code unit.
            if (length > maxChars * 3L) return null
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
        val body = buildRemoteLiveStateJson(
            snapshot = current,
            nowMs = liveBroadcast.nowMs(),
            mainFrame = mainFrame,
            stackFrame = stackFrame,
            stackStats = stats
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
                    takeover = action == "takeover"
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
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        val port = host as? RemoteFilePort ?: return notFound()
        val scope = session.parameters["scope"]?.firstOrNull()
        val offset = session.parameters["offset"]?.firstOrNull()?.toIntOrNull() ?: 0
        val limit = session.parameters["limit"]?.firstOrNull()?.toIntOrNull() ?: 100
        val query = session.parameters["q"]?.firstOrNull()
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            port.listRemoteFiles(context, scope, offset, limit, query)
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

    private fun previewFile(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.checkControl()) return conflict(controlRequiredMessage(context))
        val id = session.uri.removePrefix("/api/v1/files/").removeSuffix("/preview")
        if (id.isEmpty() || '/' in id) return notFound()
        val index = session.parameters["frame"]?.singleOrNull()?.toIntOrNull()?.takeIf { it >= 0 }
            ?: return badRequest("invalid preview frame")
        if (!previewSlot.tryAcquire()) return conflict("preview busy")
        try {
            val source = (host as? RemoteFilePort)?.openRemoteFile(context, id) ?: return notFound()
            val frame = try {
                renderPreview(source.file, index, context.checkControl)
            } catch (_: Exception) {
                null
            }
            if (!context.checkControl()) return conflict(controlRequiredMessage(context))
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
            context.copy(control = context.control.copy(isController = true))
        } else {
            if (!context.checkControl()) return conflict(controlRequiredMessage(context))
            context
        }
        val download = port.openRemoteFile(effective, id) ?: return notFound()
        val file = download.file
        if (!file.isFile) return notFound()
        val encodedName = URLEncoder.encode(download.downloadName, "UTF-8").replace("+", "%20")
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            download.mimeType,
            FileInputStream(file),
            file.length()
        ).apply {
            addHeader("Content-Disposition", "attachment; filename*=UTF-8''$encodedName")
            addHeader("Accept-Ranges", "none")
        }))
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
            "default"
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
