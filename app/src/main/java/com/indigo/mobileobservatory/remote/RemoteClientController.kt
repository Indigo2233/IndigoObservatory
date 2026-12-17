package com.indigo.mobileobservatory.remote

import java.io.Closeable
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class RemoteClientPhase {
    STOPPED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class RemoteClientState(
    val phase: RemoteClientPhase = RemoteClientPhase.STOPPED,
    val hostAddress: String? = null,
    val protocolVersion: Int? = null,
    val role: RemoteSessionRole? = null,
    val isController: Boolean = false,
    val capabilities: Set<String> = emptySet(),
    val hostPhase: String? = null,
    val cameraName: String? = null,
    val cameraState: String? = null,
    val sequenceTitle: String? = null,
    val sequencePhase: String? = null,
    val sequenceDone: Int = 0,
    val sequencePlanned: Int = 0,
    val clients: Int = 0,
    val message: String? = null,
    val lastUpdatedAtMs: Long? = null
)

/** Native Android client session used by the Indigo Observatory application. */
class RemoteClientController : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(RemoteClientState())
    val state: StateFlow<RemoteClientState> = _state.asStateFlow()

    private var connectionJob: Job? = null
    @Volatile
    private var session: RemoteClientHttpSession? = null
    @Volatile
    private var closed = false

    fun connect(controlLink: String) {
        if (closed) return
        connectionJob?.cancel()
        session?.close()
        session = null
        _state.value = RemoteClientState(
            phase = RemoteClientPhase.CONNECTING,
            message = "Connecting to remote host"
        )
        connectionJob = scope.launch {
            var retryDelayMs = 500L
            try {
                val connected = RemoteClientHttpSession.open(controlLink)
                session = connected
                while (isActive) {
                    try {
                        val snapshot = connected.poll()
                        _state.value = snapshot.toClientState(connected.hostAddress)
                        retryDelayMs = 500L
                        delay(1_000L)
                    } catch (failure: RemoteClientHttpException) {
                        if (failure.requiresNewSession) throw failure
                        _state.value = _state.value.copy(
                            phase = RemoteClientPhase.RECONNECTING,
                            message = failure.message ?: "Remote host is unreachable"
                        )
                        delay(retryDelayMs)
                        retryDelayMs = min(retryDelayMs * 2L, 8_000L)
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        _state.value = _state.value.copy(
                            phase = RemoteClientPhase.RECONNECTING,
                            message = failure.message ?: "Remote host is unreachable"
                        )
                        delay(retryDelayMs)
                        retryDelayMs = min(retryDelayMs * 2L, 8_000L)
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                _state.value = _state.value.copy(
                    phase = RemoteClientPhase.ERROR,
                    message = failure.message ?: "Remote connection failed"
                )
                connectedSessionClose()
            }
        }
    }

    fun disconnect() {
        connectionJob?.cancel()
        connectionJob = null
        _state.value = RemoteClientState()
        connectedSessionClose()
    }

    override fun close() {
        if (closed) return
        closed = true
        disconnect()
        scope.cancel()
    }

    private fun connectedSessionClose() {
        session?.close()
        session = null
    }
}

internal data class RemoteClientSnapshot(
    val protocolVersion: Int,
    val role: RemoteSessionRole,
    val isController: Boolean,
    val capabilities: Set<String>,
    val hostPhase: String?,
    val cameraName: String?,
    val cameraState: String?,
    val sequenceTitle: String?,
    val sequencePhase: String?,
    val sequenceDone: Int,
    val sequencePlanned: Int,
    val clients: Int,
    val statusMessage: String?
) {
    fun toClientState(hostAddress: String): RemoteClientState = RemoteClientState(
        phase = RemoteClientPhase.CONNECTED,
        hostAddress = hostAddress,
        protocolVersion = protocolVersion,
        role = role,
        isController = isController,
        capabilities = capabilities,
        hostPhase = hostPhase,
        cameraName = cameraName,
        cameraState = cameraState,
        sequenceTitle = sequenceTitle,
        sequencePhase = sequencePhase,
        sequenceDone = sequenceDone,
        sequencePlanned = sequencePlanned,
        clients = clients,
        message = statusMessage,
        lastUpdatedAtMs = System.currentTimeMillis()
    )
}

internal class RemoteClientHttpSession private constructor(
    private val baseUrl: URL,
    private val cookie: String
) : Closeable {
    val hostAddress: String = baseUrl.authority

    fun poll(): RemoteClientSnapshot {
        val response = request(URL(baseUrl, "api/v1/state"), cookie)
        if (response.code !in 200..299) {
            throw RemoteClientHttpException(
                response.code,
                response.body.takeIf(String::isNotBlank) ?: "Host returned HTTP ${response.code}",
                requiresNewSession = response.code == HttpURLConnection.HTTP_UNAUTHORIZED
            )
        }
        return parseState(response.body)
    }

    override fun close() = Unit

    companion object {
        fun open(controlLink: String): RemoteClientHttpSession {
            val sessionUrl = parseControlLink(controlLink)
            val response = request(sessionUrl, cookie = null)
            if (response.code !in 300..399) {
                throw RemoteClientHttpException(
                    response.code,
                    if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                        "The Host control link is invalid or expired"
                    } else {
                        response.body.takeIf(String::isNotBlank) ?: "Host returned HTTP ${response.code}"
                    },
                    requiresNewSession = response.code == HttpURLConnection.HTTP_UNAUTHORIZED
                )
            }
            val cookie = response.headers["set-cookie"]
                ?.substringBefore(';')
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: throw RemoteClientHttpException(
                    response.code,
                    "Host did not issue a session cookie",
                    requiresNewSession = true
                )
            val base = URL(
                sessionUrl.protocol,
                sessionUrl.host,
                sessionUrl.port,
                "/"
            )
            return RemoteClientHttpSession(base, cookie)
        }

        internal fun parseControlLink(raw: String): URL {
            val value = raw.trim()
            require(value.isNotEmpty()) { "Enter the Host control link" }
            val uri = runCatching { URI(value) }
                .getOrElse { throw IllegalArgumentException("The Host control link is invalid", it) }
            require(uri.scheme == "http" || uri.scheme == "https") {
                "The Host control link must use HTTP or HTTPS"
            }
            require(uri.host?.isNotBlank() == true) { "The Host control link has no host" }
            if (uri.scheme == "http") {
                require(isPrivateNetworkHost(uri.host)) {
                    "Cleartext HTTP is allowed only for a private local-network host"
                }
            }
            require(uri.rawPath?.trimEnd('/')?.endsWith("/session") == true) {
                "Open the Host control or viewing link, not the page root"
            }
            val query = uri.rawQuery.orEmpty()
                .split('&')
                .filter(String::isNotBlank)
                .filterNot { it.substringBefore('=').equals("client", ignoreCase = true) }
                .plus("client=android")
                .joinToString("&")
            return URL("${uri.scheme}://${uri.rawAuthority}${uri.rawPath}?$query")
        }

        private fun isPrivateNetworkHost(host: String): Boolean {
            val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
            return addresses.isNotEmpty() && addresses.all { address ->
                address.isAnyLocalAddress ||
                    address.isLoopbackAddress ||
                    address.isLinkLocalAddress ||
                    address.isSiteLocalAddress ||
                    address is Inet6Address && (address.address.first().toInt() and 0xfe) == 0xfc
            }
        }

        private fun parseState(body: String): RemoteClientSnapshot {
            val root = runCatching { JSONObject(body) }
                .getOrElse { throw RemoteClientHttpException(200, "Host returned invalid JSON", false) }
            val role = RemoteSessionRole.fromWire(root.optString("role"))
                ?: throw RemoteClientHttpException(200, "Host returned an invalid session role", false)
            val protocol = root.optJSONObject("protocol")
            val control = root.optJSONObject("control")
            val capabilities = mutableSetOf<String>()
            protocol?.optJSONArray("capabilities")?.let { values ->
                for (index in 0 until values.length()) {
                    values.optString(index).takeIf(String::isNotBlank)?.let(capabilities::add)
                }
            }
            val host = root.optJSONObject("host")
            val camera = root.optJSONObject("camera")
            val sequence = root.optJSONObject("sequence")
            return RemoteClientSnapshot(
                protocolVersion = protocol?.optInt("version", 1) ?: 1,
                role = role,
                isController = control?.optBoolean("isController")
                    ?: (role == RemoteSessionRole.CONTROL),
                capabilities = capabilities,
                hostPhase = host?.optString("phase")?.takeIf(String::isNotBlank),
                cameraName = camera?.optString("name")?.takeIf(String::isNotBlank),
                cameraState = camera?.optString("state")?.takeIf(String::isNotBlank),
                sequenceTitle = sequence?.optString("title")?.takeIf(String::isNotBlank),
                sequencePhase = sequence?.optString("phase")?.takeIf(String::isNotBlank),
                sequenceDone = sequence?.optInt("framesDone", 0) ?: 0,
                sequencePlanned = sequence?.optInt("plannedFrames", 0) ?: 0,
                clients = host?.optInt("clients", 0) ?: 0,
                statusMessage = root.optString("statusMessage").takeIf(String::isNotBlank)
            )
        }

        private fun request(url: URL, cookie: String?): ClientHttpResponse {
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4_000
            connection.readTimeout = 6_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Connection", "close")
            cookie?.let { connection.setRequestProperty("Cookie", it) }
            return try {
                val code = connection.responseCode
                val headers = connection.headerFields.entries
                    .mapNotNull { (name, values) -> name?.lowercase()?.let { it to values.firstOrNull() } }
                    .toMap()
                val stream = if (code in 200..399) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                ClientHttpResponse(code, headers, body)
            } finally {
                connection.disconnect()
            }
        }
    }
}

internal data class ClientHttpResponse(
    val code: Int,
    val headers: Map<String, String?>,
    val body: String
)

internal class RemoteClientHttpException(
    val statusCode: Int,
    message: String,
    val requiresNewSession: Boolean
) : IllegalStateException(message)
