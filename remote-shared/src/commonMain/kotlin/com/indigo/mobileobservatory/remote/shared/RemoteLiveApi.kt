package com.indigo.mobileobservatory.remote.shared

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType

internal sealed interface RemoteLiveStateResult {
    data class Success(val snapshot: RemoteLiveSnapshot) : RemoteLiveStateResult
    data object Revoked : RemoteLiveStateResult
    data object Unavailable : RemoteLiveStateResult
}

internal sealed interface RemoteLiveFrameResult {
    data class Ready(
        val bytes: ByteArray,
        val generation: Long,
        val etag: String?,
    ) : RemoteLiveFrameResult

    data object NotReady : RemoteLiveFrameResult
    data object Paused : RemoteLiveFrameResult
    data object Forbidden : RemoteLiveFrameResult
    data object Revoked : RemoteLiveFrameResult
    data object InvalidFrame : RemoteLiveFrameResult
    data object Unavailable : RemoteLiveFrameResult
}

internal interface RemoteLiveTransport {
    suspend fun fetchState(): RemoteLiveStateResult
    suspend fun fetchFrame(
        source: RemoteLiveSource,
        expectedGeneration: Long,
    ): RemoteLiveFrameResult

    suspend fun askRemoteIris(requestId: String, question: String): RemoteIrisAskOutcome =
        RemoteIrisAskOutcome(RemoteIrisAskKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")

    suspend fun pollRemoteIris(jobId: String): RemoteIrisPollOutcome =
        RemoteIrisPollOutcome(RemoteIrisPollKind.UNAVAILABLE, errorCode = "IRIS_UNAVAILABLE")

    suspend fun cancelRemoteIris(jobId: String): RemoteIrisCancelOutcome =
        RemoteIrisCancelOutcome(RemoteIrisCancelKind.UNAVAILABLE)
}

/**
 * Consumes only the public Live state and image endpoints. No session token,
 * control credential, file identifier or Host workspace payload is handled here.
 */
internal class RemoteLiveApi(
    private val httpClient: HttpClient,
    baseUrl: String,
) : RemoteLiveTransport {
    private val rootUrl: String = baseUrl.trimEnd('/')

    override suspend fun fetchState(): RemoteLiveStateResult {
        val response = httpClient.get("$rootUrl$REMOTE_LIVE_STATE_PATH") {
            header(HttpHeaders.Accept, "application/json")
            header(HttpHeaders.CacheControl, "no-cache")
        }
        return interpretRemoteLiveStateResponse(
            statusCode = response.status.value,
            body = response.bodyAsText(),
        )
    }

    override suspend fun askRemoteIris(requestId: String, question: String): RemoteIrisAskOutcome {
        val response = httpClient.post("$rootUrl$REMOTE_LIVE_IRIS_ASK_PATH") {
            header(HttpHeaders.Accept, "application/json")
            contentType(ContentType.Application.Json)
            setBody(encodeRemoteIrisAskRequest(requestId, question))
        }
        return parseRemoteIrisAskOutcome(response.status.value, response.bodyAsText(), response.headers["Retry-After"])
    }

    override suspend fun pollRemoteIris(jobId: String): RemoteIrisPollOutcome {
        val response = httpClient.get("$rootUrl$REMOTE_LIVE_IRIS_RESULT_PATH?jobId=$jobId") {
            header(HttpHeaders.Accept, "application/json")
        }
        return parseRemoteIrisPollOutcome(response.status.value, response.bodyAsText())
    }

    override suspend fun cancelRemoteIris(jobId: String): RemoteIrisCancelOutcome {
        val response = httpClient.post("$rootUrl$REMOTE_LIVE_IRIS_CANCEL_PATH") {
            header(HttpHeaders.Accept, "application/json")
            contentType(ContentType.Application.Json)
            setBody(encodeRemoteIrisJobRequest(jobId))
        }
        return parseRemoteIrisCancelOutcome(response.status.value, response.bodyAsText())
    }

    override suspend fun fetchFrame(
        source: RemoteLiveSource,
        expectedGeneration: Long,
    ): RemoteLiveFrameResult {
        val response = httpClient.get(
            "$rootUrl$REMOTE_LIVE_FRAME_PATH?source=${source.wireName}"
        ) {
            header(HttpHeaders.Accept, "image/jpeg")
            header(HttpHeaders.CacheControl, "no-cache")
        }
        val status = response.status.value
        val bytes = if (status == 200) response.readRawBytes() else null
        return interpretRemoteLiveFrameResponse(
            statusCode = status,
            expectedGeneration = expectedGeneration,
            generationHeader = response.headers[REMOTE_LIVE_GENERATION_HEADER],
            etag = response.headers[HttpHeaders.ETag],
            bytes = bytes,
        )
    }
}

internal fun interpretRemoteLiveStateResponse(
    statusCode: Int,
    body: String,
): RemoteLiveStateResult = when (statusCode) {
    200 -> {
        val snapshot = parseRemoteLiveState(body)
        when {
            snapshot != null -> RemoteLiveStateResult.Success(snapshot)
            parseRemoteLiveErrorCode(body) == REMOTE_LIVE_REVOKED_CODE ->
                RemoteLiveStateResult.Revoked
            else -> RemoteLiveStateResult.Unavailable
        }
    }
    401, 410 -> RemoteLiveStateResult.Revoked
    else -> RemoteLiveStateResult.Unavailable
}

internal fun interpretRemoteLiveFrameResponse(
    statusCode: Int,
    expectedGeneration: Long,
    generationHeader: String?,
    etag: String?,
    bytes: ByteArray?,
): RemoteLiveFrameResult = when (statusCode) {
    200 -> {
        val generation = generationHeader?.trim()?.toLongOrNull()
        when {
            generation == null || generation != expectedGeneration ->
                RemoteLiveFrameResult.Revoked
            bytes == null || !hasPublicJpegMarkers(bytes) ->
                RemoteLiveFrameResult.InvalidFrame
            else -> RemoteLiveFrameResult.Ready(
                bytes = bytes,
                generation = generation,
                etag = etag,
            )
        }
    }
    204 -> RemoteLiveFrameResult.NotReady
    401, 410 -> RemoteLiveFrameResult.Revoked
    403 -> RemoteLiveFrameResult.Forbidden
    409 -> RemoteLiveFrameResult.Paused
    else -> RemoteLiveFrameResult.Unavailable
}
