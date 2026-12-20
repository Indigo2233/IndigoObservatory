package com.indigo.mobileobservatory.remote.shared

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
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
    val instanceId: String = generateRemoteInstanceId(clientKind)
) {
    private val rootUrl: String = baseUrl.trimEnd('/')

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

    suspend fun fetchFrame(kind: String, controlCredential: String? = null): ByteArray? {
        val response = get("/api/v1/frame/${kind.encodeURLParameter()}.jpg", controlCredential)
        return when (response.status.value) {
            200 -> response.readRawBytes()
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
        controlCredential: String? = null
    ): RemoteCommandResult {
        val envelope = JsonObject(
            command.toMutableMap().apply {
                put("commandId", JsonPrimitive(commandIdFactory()))
            }
        )
        val response = httpClient.post("$rootUrl/api/v1/command") {
            applySessionHeaders(controlCredential)
            contentType(ContentType.Application.Json)
            setBody(envelope.toString())
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            checkResponse(response, body)
        }
        val replayed = response.headers["X-Indigo-Command-Replayed"]?.equals("true", ignoreCase = true) ?: false
        return parseCommandResponse(body, replayed)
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

    private fun HttpRequestBuilder.applySessionHeaders(controlCredential: String?) {
        cookieHeader?.let { header(HttpHeaders.Cookie, it) }
        header(REMOTE_INSTANCE_HEADER, instanceId)
        controlCredential?.takeIf(String::isNotBlank)?.let {
            header(REMOTE_CONTROL_HEADER, it)
        }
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
        val message = parseErrorMessage(body) ?: when (code) {
            401 -> "连接已失效，请重新扫码"
            403 -> "当前没有此操作权限"
            404 -> "主机未提供此资源"
            409 -> "另一个控制端正在操作"
            else -> "主机请求失败（HTTP $code）"
        }
        throw RemoteApiException(code, message, requiresNewSession = code == 401)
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
