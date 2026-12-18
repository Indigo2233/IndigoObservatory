package com.indigo.mobileobservatory.remote

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.net.URLEncoder

internal class RemoteHttpServer(
    port: Int,
    private val credentials: RemoteCredentials,
    private val host: RemoteHostPort,
    private val pageHtml: String,
    private val sessions: RemoteSessionRegistry = RemoteSessionRegistry(),
    private val controlAuthority: RemoteControlAuthority = RemoteControlAuthority(),
    private val commandLedger: RemoteCommandLedger = RemoteCommandLedger()
) : NanoHTTPD(port) {
    @Volatile
    private var lastClientCount = 0

    fun activeClientCount(): Int = sessions.activeCount()

    override fun serve(session: IHTTPSession): Response {
        return try {
            when {
                session.method == Method.GET && session.uri == "/healthz" ->
                    secure(newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "ok"))
                session.method == Method.GET && session.uri == "/session" -> openSession(session)
                session.method == Method.GET && session.uri == "/" ->
                    secure(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", pageHtml))
                session.method == Method.GET && session.uri == "/api/v1/state" ->
                    authenticated(session) { context, count ->
                        secure(noStore(newFixedLengthResponse(
                            Response.Status.OK,
                            "application/json; charset=utf-8",
                            host.statusJson(context, count)
                        )))
                    }
                session.method == Method.GET && session.uri.startsWith("/api/v1/frame/") ->
                    authenticated(session) { _, _ -> frame(session) }
                session.method == Method.GET && session.uri == "/api/v1/files" ->
                    authenticated(session) { context, _ -> listFiles(session, context) }
                session.method == Method.POST && session.uri == "/api/v1/files/import" ->
                    authenticated(session) { context, _ -> importFile(session, context) }
                session.method == Method.GET && session.uri.startsWith("/api/v1/files/") ->
                    authenticated(session) { context, _ -> downloadFile(session, context) }
                session.method == Method.POST && session.uri == "/api/v1/command" ->
                    authenticated(session) { context, _ -> executeCommand(session, context) }
                else -> secure(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "not found"))
            }
        } catch (failure: Throwable) {
            secure(newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "application/json; charset=utf-8",
                RemoteCommandCodec.failure(failure.message ?: "remote request failed")
            ))
        }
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

    private fun executeCommand(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) {
            return forbidden("control session required")
        }
        if (!context.control.isController) {
            return conflict("another control client currently owns the host")
        }
        if (!requestHasJsonContent(session)) {
            return badRequest("application/json is required")
        }
        if (!requestHasSameOrigin(session)) {
            return forbidden("cross-origin command rejected")
        }
        val body = requestBody(session)
        val envelope = runCatching { RemoteCommandCodec.parseEnvelope(body) }
            .getOrElse { return badRequest(it.message ?: "invalid command") }
        val result = commandLedger.executeOnce(context.sessionId, envelope.commandId) {
            host.execute(context, envelope)
        }
        return secure(noStore(newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            result.body
        ).apply {
            addHeader("X-Indigo-Command-Replayed", result.duplicate.toString())
        }))
    }

    private fun frame(session: IHTTPSession): Response {
        val kind = session.uri.removePrefix("/api/v1/frame/").removeSuffix(".jpg")
        if (kind !in setOf("main", "stack", "guide")) {
            return secure(newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "frame unavailable"))
        }
        val frame = host.frame(kind)
            ?: return secure(newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, ""))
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

    private fun listFiles(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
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

    private fun downloadFile(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        val port = host as? RemoteFilePort ?: return notFound()
        val id = session.uri.removePrefix("/api/v1/files/")
        if (id.isEmpty() || id.contains('/')) return notFound()
        val download = port.openRemoteFile(context, id) ?: return notFound()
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

    private fun importFile(session: IHTTPSession, context: RemoteRequestContext): Response {
        if (context.role != RemoteSessionRole.CONTROL) return forbidden("control session required")
        if (!context.control.isController) {
            return conflict("another control client currently owns the host")
        }
        if (!requestHasSameOrigin(session)) return forbidden("cross-origin upload rejected")
        if (!requestHasBinaryContent(session)) return badRequest("application/octet-stream is required")
        val port = host as? RemoteMediaImportPort ?: return notFound()
        val name = session.parameters["name"]?.firstOrNull()?.trim().orEmpty()
        if (name.isEmpty() || name.length > 255 || name.any { it.isISOControl() || it in "/\\:*?\"<>|" }) {
            return badRequest("file name is invalid")
        }
        val mime = session.parameters["mime"]?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
        val length = header(session, "content-length")?.toLongOrNull()
            ?: return badRequest("content-length is required")
        if (length <= 0L) return badRequest("file is empty")
        if (length > MAX_UPLOAD_BYTES) return badRequest("file exceeds upload limit")
        val result = port.importRemoteMedia(context, name, mime, length, session.inputStream)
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
        val control = controlAuthority.observe(grant.sessionId, grant.role)
        val context = RemoteRequestContext(
            sessionId = grant.sessionId,
            role = grant.role,
            clientKind = grant.clientKind,
            control = control
        )
        val count = sessions.activeCount()
        if (count != lastClientCount) {
            lastClientCount = count
            host.clientsChanged(count)
        }
        return block(context, count)
    }

    private fun requestBody(session: IHTTPSession): String {
        val files = HashMap<String, String>()
        session.parseBody(files)
        return files["postData"].orEmpty()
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

    private fun header(session: IHTTPSession, name: String): String? =
        session.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun parseClientKind(value: String?): RemoteClientKind {
        val normalized = value?.trim().orEmpty()
        return if (normalized.isEmpty()) RemoteClientKind.WEB
        else RemoteClientKind.entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
            ?: RemoteClientKind.UNKNOWN
    }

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
            RemoteCommandCodec.failure(message))))

    private fun notFound(): Response =
        secure(noStore(newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json; charset=utf-8",
            RemoteCommandCodec.failure("file not found"))))

    private fun noStore(response: Response): Response = response.apply {
        addHeader("Cache-Control", "no-store")
    }

    private fun secure(response: Response): Response = response.apply {
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("X-Frame-Options", "DENY")
        addHeader("Referrer-Policy", "no-referrer")
        addHeader("Content-Security-Policy",
            "default-src 'self'; img-src 'self' data:; style-src 'unsafe-inline'; " +
                "script-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'")
    }

    private companion object {
        const val COOKIE_NAME = "indigo_remote"
        const val MAX_UPLOAD_BYTES = 8L * 1024L * 1024L * 1024L
    }
}
