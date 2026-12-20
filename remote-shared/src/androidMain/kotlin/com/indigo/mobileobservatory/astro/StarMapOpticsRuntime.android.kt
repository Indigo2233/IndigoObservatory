package com.indigo.mobileobservatory.astro

internal object StarMapOpticsNative {
    val available: Boolean = try {
        System.loadLibrary("observatory_domain_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun execute(operation: String, inputJson: String): String
}

internal actual fun computeStarMapFovWithHostRust(
    request: StarMapFovRequest
): FovComputation? {
    if (!StarMapOpticsNative.available) return null
    val output = try {
        StarMapOpticsNative.execute("optics.computeFov", request.toHostRpcJson())
    } catch (_: LinkageError) {
        return null
    }
    return parseStarMapFovResponse(output, request)
}
