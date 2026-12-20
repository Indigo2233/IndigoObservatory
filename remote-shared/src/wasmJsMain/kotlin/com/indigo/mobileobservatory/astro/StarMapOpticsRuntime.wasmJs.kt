package com.indigo.mobileobservatory.astro

/**
 * Browser FOV geometry comes from the Host FOV RPC through
 * [StarMapHostFovClient]. This local fallback stays unavailable and adds no
 * browser-side numerical implementation.
 */
@Suppress("UNUSED_PARAMETER")
internal actual fun computeStarMapFovWithHostRust(
    request: StarMapFovRequest
): FovComputation? = null
