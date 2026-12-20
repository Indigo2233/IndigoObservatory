package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astro.StarMapHostFovRpc
import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONObject

internal sealed interface HostStarMapFovResult {
    data class Ok(val body: String) : HostStarMapFovResult
    data class Invalid(val message: String) : HostStarMapFovResult
    data class Unavailable(val message: String) : HostStarMapFovResult
}

/** Host-side Rust FOV computation. Session and control checks stay in the HTTP server. */
internal object HostStarMapFovEndpoint {
    const val PATH = StarMapHostFovRpc.PATH
    const val MAX_REQUEST_CHARS = 8_192

    fun compute(inputJson: String): HostStarMapFovResult {
        if (inputJson.length > MAX_REQUEST_CHARS) {
            return HostStarMapFovResult.Invalid("star map geometry request is too large")
        }
        val input = runCatching { JSONObject(inputJson) }.getOrElse {
            return HostStarMapFovResult.Invalid("invalid star map geometry request")
        }
        return try {
            val value = callObservatoryDomain("optics.computeFov", input) as? JSONObject
                ?: return HostStarMapFovResult.Unavailable("star map geometry response is invalid")
            HostStarMapFovResult.Ok(
                JSONObject()
                    .put("ok", true)
                    .put("value", value)
                    .toString()
            )
        } catch (failure: IllegalArgumentException) {
            HostStarMapFovResult.Invalid(
                failure.message ?: "invalid star map geometry"
            )
        } catch (_: IllegalStateException) {
            HostStarMapFovResult.Unavailable("star map geometry service is unavailable")
        } catch (_: Throwable) {
            HostStarMapFovResult.Unavailable("star map geometry service is unavailable")
        }
    }
}
