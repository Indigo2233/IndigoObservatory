package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.SensorAngleComputation
import com.indigo.mobileobservatory.astro.StarMapHostFovRpc
import com.indigo.mobileobservatory.astro.parseStarMapFovResponse
import com.indigo.mobileobservatory.astro.parseStarMapSensorAngleResponse
import com.indigo.mobileobservatory.ui.components.PreviewFocusSelection
import com.indigo.mobileobservatory.ui.components.PreviewFocusReading
import com.indigo.mobileobservatory.ui.components.PreviewFocusIssue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.utils.io.cancel
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.random.Random

internal fun io.ktor.client.HttpClientConfig<*>.configureRemoteClientBase() {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 5_000
        socketTimeoutMillis = 30_000
    }
}

// Both browser downloads and preview requests must stay on the paired host and file.
internal fun validateDownloadTicketUrl(rootUrl: String, fileId: String, url: String): String {
    fun isToken(value: String) = value.isNotEmpty() && value.all {
        it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_'
    }
    val path = url.removePrefix(rootUrl)
    val prefix = "/api/v1/files/$fileId?ticket="
    if (!isToken(fileId) || !path.startsWith(prefix) || !isToken(path.removePrefix(prefix))) {
        throw RemoteProtocolException("主机返回了无效的下载地址")
    }
    return "$rootUrl$path"
}

class RemoteApi(
    private val httpClient: HttpClient,
    val baseUrl: String,
    internal val cookieHeader: String?,
    private val clientKind: String,
    private val commandIdFactory: () -> String = { generateRemoteCommandId(clientKind) },
    val instanceId: String = generateRemoteInstanceId(clientKind),
    private val commandRetryDelaysMs: List<Long> = DEFAULT_COMMAND_RETRY_DELAYS_MS,
    initialIrisViewerCookie: String? = null,
) {
    private val rootUrl: String = baseUrl.trimEnd('/')

    private var irisViewerCookieHeader: String? = initialIrisViewerCookie
    internal val irisViewerCookie: String? get() = irisViewerCookieHeader

    suspend fun fetchState(
        controlCredential: String? = null,
        panel: RemoteCameraPanel? = null
    ): RemoteSnapshot {
        val query = if (panel != null && controlCredential != null) "?cameraPanel=${panel.name.lowercase()}" else ""
        val response = get("/api/v1/state$query", controlCredential)
        val body = response.bodyAsText()
        checkResponse(response, body)
        return parseStateResponse(body)
    }

    internal suspend fun measureFocus(
        sequence: Long, selection: PreviewFocusSelection, credential: String
    ): PreviewFocusReading? {
        val roi = selection.region
        val response = get("/api/v1/focus/preview?sequence=$sequence&target=${selection.target.name}" +
            "&x=${roi.x}&y=${roi.y}&w=${roi.width}&h=${roi.height}", credential)
        if (response.status.value != 200) return null
        val json = remoteJson.parseToJsonElement(response.bodyAsText()).jsonObject
        return PreviewFocusReading(json.str("detail")?.toFloatOrNull(), json.str("brightness")?.toFloatOrNull(),
            PreviewFocusIssue.entries.firstOrNull { it.name == json.str("issue") })
    }

    suspend fun fetchFrame(
        kind: String,
        controlCredential: String? = null,
        onSequence: (Long) -> Unit = {},
        ifNoneMatch: String? = null
    ): ByteArray? {
        val response = httpClient.get("$rootUrl/api/v1/frame/${kind.encodeURLParameter()}.jpg") {
            applySessionHeaders(controlCredential)
            ifNoneMatch?.takeIf(String::isNotEmpty)?.let {
                header(HttpHeaders.IfNoneMatch, it)
            }
        }
        return when (response.status.value) {
            200 -> {
                response.headers[HttpHeaders.ETag]?.trim('"')?.toLongOrNull()?.let(onSequence)
                response.readRawBytes()
            }
            204, 304 -> null
            else -> {
                val body = response.bodyAsText()
                checkResponse(response, body)
                null
            }
        }
    }

    suspend fun submitCommand(
        command: JsonObject,
        controlCredential: String? = null,
        isCurrent: () -> Boolean = { true }
    ): RemoteCommandResult {
        if (!isCurrent()) {
            return RemoteCommandResult(false, "会话已变更", null)
        }
        // Build the envelope once. Every transport retry sends these exact bytes
        // and this exact commandId so the Host idempotency ledger can replay or
        // complete the original request without executing it twice.
        val commandId = commandIdFactory()
        val envelope = JsonObject(
            command.toMutableMap().apply {
                put("commandId", JsonPrimitive(commandId))
            }
        )
        val payload = envelope.toString()
        var retryIndex = 0
        while (true) {
            if (!isCurrent()) {
                return RemoteCommandResult(false, "会话已变更", commandId)
            }
            try {
                val response = httpClient.post("$rootUrl/api/v1/command") {
                    applySessionHeaders(controlCredential)
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                }
                val body = response.bodyAsText()
                if (response.status.value !in 200..299) {
                    checkResponse(response, body)
                }
                val replayed = response.headers["X-Indigo-Command-Replayed"]
                    ?.equals("true", ignoreCase = true) ?: false
                // Parsed business rejections return a failed result. They are
                // deterministic responses and must not enter the retry loop.
                return parseCommandResponse(body, replayed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RemoteApiException) {
                if (!failure.isRetryableCommandFailure() ||
                    retryIndex >= commandRetryDelaysMs.size ||
                    !isCurrent()
                ) {
                    throw failure
                }
            } catch (failure: Throwable) {
                if (!failure.isRetryableTransportFailure() ||
                    retryIndex >= commandRetryDelaysMs.size ||
                    !isCurrent()
                ) {
                    throw failure
                }
            }
            delay(commandRetryDelaysMs[retryIndex])
            retryIndex += 1
        }
    }

    internal suspend fun readHorizon(credential: String): String {
        val response = httpClient.get("$rootUrl/api/v1/horizon") {
            applySessionHeaders(credential)
        }
        val body = response.bodyAsText()
        checkResponse(response, body)
        return body
    }

    suspend fun computeStarMapFov(
        requestJson: String,
        controlCredential: String?
    ): FovComputation? {
        val response = httpClient.post("$rootUrl${StarMapHostFovRpc.PATH}") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody(requestJson)
        }
        val body = response.bodyAsText()
        checkResponse(response, body)
        return parseStarMapFovResponse(body)
    }

    suspend fun computeSensorAngle(
        requestJson: String,
        controlCredential: String?
    ): SensorAngleComputation? {
        val response = httpClient.post("$rootUrl${StarMapHostFovRpc.PATH}") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody(requestJson)
        }
        val body = response.bodyAsText()
        checkResponse(response, body)
        return parseStarMapSensorAngleResponse(body)
    }

    suspend fun listFiles(
        scope: String = "all",
        offset: Int = 0,
        limit: Int = 100,
        query: String = "",
        controlCredential: String? = null
    ): RemoteFilePage {
        val params = buildString {
            append("/api/v1/files?scope=").append(scope.encodeURLParameter())
            append("&offset=").append(offset.coerceAtLeast(0))
            append("&limit=").append(limit.coerceIn(1, 200))
            if (query.isNotBlank()) append("&q=").append(query.encodeURLParameter())
        }
        val response = get(params, controlCredential)
        val body = response.bodyAsText()
        checkResponse(response, body)
        return parseFilePage(body)
    }

    suspend fun requestDownloadTicket(
        fileId: String,
        controlCredential: String? = null
    ): String {
        val response = httpClient.post("$rootUrl/api/v1/files/${fileId.encodeURLParameter()}/ticket") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        val body = response.bodyAsText()
        checkResponse(response, body)
        val root = runCatching {
            remoteJson.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: throw RemoteProtocolException("主机返回了无效的下载授权")
        val url = root.str("url")?.takeIf(String::isNotBlank)
            ?: throw RemoteProtocolException("主机未返回下载地址")
        return validateDownloadTicketUrl(rootUrl, fileId, url)
    }

    internal suspend fun inspectGroup(body: String, epoch: Long, credential: String): String {
        val payload = JsonObject(remoteJson.parseToJsonElement(body).jsonObject + ("epoch" to JsonPrimitive(epoch)))
        payload.arr("items").objects().forEach { requireRemoteInspectionId(requireNotNull(it.str("id"))) }
        val response = httpClient.post("$rootUrl/api/v1/inspection/review") {
            applySessionHeaders(credential)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }
        if ((response.headers["Content-Length"]?.toLongOrNull() ?: 0L) > 2L * 1024 * 1024) {
            response.releaseBody()
            throw RemoteProtocolException("Review response too large")
        }
        return response.bodyAsText().also { checkResponse(response, it) }
    }

    internal suspend fun inspection(
        query: Map<String, String>, credential: String, canRetry: () -> Boolean = { true }
    ): ByteArray {
        val path = query.entries.joinToString("&", "/api/v1/inspection?") {
            it.key.encodeURLParameter() + "=" + it.value.encodeURLParameter()
        }
        var response = get(path, credential)
        var retries = 0
        while (response.status.value == 409) {
            val failure = apiFailure(409, response.bodyAsText())
            if (!failure.inspectionBusy || retries++ >= 2) throw failure
            delay(180L)
            check(canRetry())
            response = get(path, credential)
        }
        if (response.status.value != 200) checkResponse(response, response.bodyAsText())
        if ((response.headers["Content-Length"]?.toLongOrNull() ?: 0L) > 12L * 1024 * 1024) {
            response.releaseBody()
            throw RemoteProtocolException("Inspection response too large")
        }
        return response.readRawBytes()
    }

    internal suspend fun fetchFileFrame(fileId: String, index: Int, credential: String, revision: String? = null): Pair<ByteArray, Int> {
        require(index >= 0)
        val path = "/api/v1/files/${fileId.encodeURLParameter()}/preview?frame=$index" +
            revision?.let { "&revision=${it.encodeURLParameter()}" }.orEmpty()
        var response = get(path, credential)
        var retries = 0
        while (response.status.value == 409) {
            val failure = apiFailure(409, response.bodyAsText())
            if (!failure.inspectionBusy || retries++ >= 2) throw failure
            delay(180L)
            response = get(path, credential)
        }
        if (response.status.value != 200) checkResponse(response, response.bodyAsText())
        val count = response.headers["X-Indigo-Frame-Count"]?.toIntOrNull()?.takeIf { it > index }
            ?: throw RemoteProtocolException("无效的预览帧")
        return response.readRawBytes() to count
    }

    internal suspend fun fetchFileThumbnail(fileId: String, sizePx: Int, credential: String, revision: String? = null): ByteArray? {
        require(sizePx in 64..1024)
        val path = "/api/v1/files/${fileId.encodeURLParameter()}/preview?frame=0&size=$sizePx" +
            revision?.let { "&revision=${it.encodeURLParameter()}" }.orEmpty()
        var response = get(path, credential)
        var retries = 0
        while (response.status.value == 409) {
            val failure = apiFailure(409, response.bodyAsText())
            if (!failure.inspectionBusy || retries++ >= 2) return null
            delay(180L)
            response = get(path, credential)
        }
        if (response.status.value != 200) {
            response.releaseBody()
            return null
        }
        val contentLength = response.headers["Content-Length"]?.toLongOrNull()
        if (contentLength != null && contentLength > MAX_REMOTE_THUMBNAIL_BYTES) {
            response.releaseBody()
            return null
        }
        val bytes = response.readRawBytes()
        return bytes.takeIf { it.size <= MAX_REMOTE_THUMBNAIL_BYTES }
    }

    private suspend fun HttpResponse.releaseBody() {
        runCatching { bodyAsChannel().cancel() }
    }

    suspend fun fetchFileBytes(
        fileId: String,
        controlCredential: String? = null
    ): ByteArray {
        val ticketUrl = requestDownloadTicket(fileId, controlCredential)
        val response = get(ticketUrl.removePrefix(rootUrl))
        if (response.status.value == 200) return response.readRawBytes()
        val body = response.bodyAsText()
        checkResponse(response, body)
        throw RemoteApiException(response.status.value, "主机返回了空文件")
    }

    suspend fun requestControl(
        action: String,
        credential: String? = null
    ): RemoteControlResponse {
        val payload = JsonObject(mapOf("action" to JsonPrimitive(action))).toString()
        val response = httpClient.post("$rootUrl/api/v1/control") {
            applySessionHeaders(credential)
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        val code = response.status.value
        val body = response.bodyAsText()
        if (code == 401) {
            throw RemoteApiException(
                code,
                parseErrorMessage(body) ?: "连接已失效，请重新扫码",
                requiresNewSession = true
            )
        }
        val root = runCatching {
            remoteJson.parseToJsonElement(body).jsonObject
        }.getOrNull()
        if (code in 200..299 && root?.bool("ok") == true) {
            return RemoteControlResponse(
                ok = true,
                message = root.nonEmptyString("message") ?: "已取得控制权",
                control = parseControlObject(root.obj("control")),
                credential = root.nonEmptyString("credential")
            )
        }
        if (code in 400..499) {
            return RemoteControlResponse(
                ok = false,
                message = parseErrorMessage(body)
                    ?: root?.nonEmptyString("message")
                    ?: "当前无法取得控制权",
                control = parseControlObject(root?.obj("control")),
                credential = null
            )
        }
        checkResponse(response, body)
        throw RemoteApiException(code, "主机返回了无效的控制响应")
    }

    private suspend fun get(path: String, controlCredential: String? = null): HttpResponse =
        httpClient.get("$rootUrl$path") {
            applySessionHeaders(controlCredential)
        }

    private fun sessionCookieHeader(): String? =
        listOfNotNull(cookieHeader, irisViewerCookieHeader)
            .filter(String::isNotBlank)
            .joinToString("; ")
            .takeIf(String::isNotBlank)

    private fun rememberIrisViewer(response: HttpResponse) {
        if (cookieHeader == null) return
        val header = response.headers.getAll(HttpHeaders.SetCookie).orEmpty().firstNotNullOfOrNull { value ->
            val pair = value.substringBefore(';').trim()
            if (!pair.startsWith("$REMOTE_IRIS_VIEWER_COOKIE=")) return@firstNotNullOfOrNull null
            pair.substringAfter('=').takeIf { token ->
                token.length in 8..128 && token.all { it.isLetterOrDigit() || it in "_-." }
            }
        } ?: return
        irisViewerCookieHeader = "$REMOTE_IRIS_VIEWER_COOKIE=$header"
    }

    private fun HttpRequestBuilder.applySessionHeaders(controlCredential: String?) {
        sessionCookieHeader()?.let { header(HttpHeaders.Cookie, it) }
        header(REMOTE_INSTANCE_HEADER, instanceId)
        controlCredential?.takeIf(String::isNotBlank)?.let {
            header(REMOTE_CONTROL_HEADER, it)
        }
    }

    suspend fun askRemoteIris(
        requestId: String,
        question: String,
        controlCredential: String? = null,
    ): RemoteIrisAskOutcome {
        val response = httpClient.post("$rootUrl$REMOTE_IRIS_ASK_PATH") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody(encodeRemoteIrisAskRequest(requestId, question))
        }
        rememberIrisViewer(response)
        val body = response.bodyAsText()
        return parseRemoteIrisAskOutcome(response.status.value, body, response.headers["Retry-After"])
    }

    suspend fun pollRemoteIris(
        jobId: String,
        controlCredential: String? = null,
    ): RemoteIrisPollOutcome {
        val response = httpClient.get("$rootUrl$REMOTE_IRIS_RESULT_PATH?jobId=$jobId") {
            applySessionHeaders(controlCredential)
        }
        return parseRemoteIrisPollOutcome(response.status.value, response.bodyAsText())
    }

    suspend fun cancelRemoteIris(
        jobId: String,
        controlCredential: String? = null,
    ): RemoteIrisCancelOutcome {
        val response = httpClient.post("$rootUrl$REMOTE_IRIS_CANCEL_PATH") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody(encodeRemoteIrisJobRequest(jobId))
        }
        return parseRemoteIrisCancelOutcome(response.status.value, response.bodyAsText())
    }

    suspend fun confirmRemoteIrisAction(
        proposalId: String,
        commandId: String,
        controlCredential: String?,
    ): RemoteIrisActionOutcome {
        val response = httpClient.post("$rootUrl$REMOTE_IRIS_ACTION_CONFIRM_PATH") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            timeout {
                requestTimeoutMillis = REMOTE_IRIS_ACTION_CONFIRM_TIMEOUT_MS
                socketTimeoutMillis = REMOTE_IRIS_ACTION_CONFIRM_TIMEOUT_MS
            }
            setBody(encodeRemoteIrisActionRequest(proposalId, commandId))
        }
        return parseRemoteIrisActionOutcome(response.status.value, response.bodyAsText())
    }

    suspend fun cancelRemoteIrisAction(
        proposalId: String,
        controlCredential: String?,
    ): RemoteIrisActionOutcome {
        val response = httpClient.post("$rootUrl$REMOTE_IRIS_ACTION_CANCEL_PATH") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody(encodeRemoteIrisActionRequest(proposalId))
        }
        return parseRemoteIrisActionOutcome(response.status.value, response.bodyAsText())
    }

    private fun checkResponse(response: HttpResponse, body: String) {
        val code = response.status.value
        if (code in 200..299) {
            if (body.trimStart().startsWith("{")) {
                val ok = runCatching { remoteJson.parseToJsonElement(body).let { (it as? JsonObject)?.get("ok") } }
                    .getOrNull()
                    ?.let { (it as? JsonPrimitive)?.content }
                if (ok == "false") {
                    throw RemoteProtocolException(parseErrorMessage(body) ?: "主机返回错误")
                }
            }
            return
        }
        throw apiFailure(code, body)
    }

    private fun apiFailure(code: Int, body: String): RemoteApiException {
        val data = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull()
        val message = data?.nonEmptyString("message") ?: when (code) {
            401 -> "连接已失效，请重新扫码"
            403 -> "当前没有此操作权限"
            404 -> "主机未提供此资源"
            409 -> "另一个控制端正在操作"
            else -> "主机请求失败（HTTP $code）"
        }
        return RemoteApiException(code, message, requiresNewSession = code == 401, errorCode = data?.nonEmptyString("code"))
    }

    private fun RemoteApiException.isRetryableCommandFailure(): Boolean =
        !requiresNewSession && statusCode in RETRYABLE_COMMAND_STATUS_CODES

    private fun Throwable.isRetryableTransportFailure(depth: Int = 0): Boolean {
        if (depth > 3) return false
        if (this is HttpRequestTimeoutException ||
            this is ConnectTimeoutException ||
            this is IOException
        ) {
            return true
        }
        val next = cause
        return next != null && next !== this && next.isRetryableTransportFailure(depth + 1)
    }

    private companion object {
        val DEFAULT_COMMAND_RETRY_DELAYS_MS = listOf(150L, 350L)
        val RETRYABLE_COMMAND_STATUS_CODES = setOf(408, 425, 429, 500, 502, 503, 504)
    }
}

data class RemoteControlResponse(
    val ok: Boolean,
    val message: String,
    val control: RemoteControlInfo,
    val credential: String?
)

internal const val REMOTE_CONTROL_HEADER = "X-Indigo-Control"
internal const val REMOTE_INSTANCE_HEADER = "X-Indigo-Instance"
private const val MAX_REMOTE_THUMBNAIL_BYTES = 4 * 1024 * 1024

internal fun generateRemoteInstanceId(clientKind: String): String {
    val prefix = if (clientKind.equals("android", ignoreCase = true)) "android" else "web"
    return "$prefix-${remoteEpochMillis()}-${Random.nextInt(0, Int.MAX_VALUE).toString(16)}"
}

internal fun generateRemoteCommandId(clientKind: String): String {
    val prefix = if (clientKind.equals("android", ignoreCase = true)) "android" else "web"
    return "$prefix-${remoteEpochMillis()}-${Random.nextInt(0, Int.MAX_VALUE).toString(16)}"
}

internal fun buildRemoteEnvelope(command: JsonObject, commandId: String): JsonObject =
    JsonObject(command.toMutableMap().apply { put("commandId", JsonPrimitive(commandId)) })
