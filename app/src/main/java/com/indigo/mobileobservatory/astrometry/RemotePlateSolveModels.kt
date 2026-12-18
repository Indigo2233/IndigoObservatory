package com.indigo.mobileobservatory.astrometry

/** A Host-side plate solve result with the FITS/raster hints captured on the Host. */
data class RemotePlateSolveOutcome(
    val result: PlateSolveResult,
    val hints: FitsSolveHints = FitsSolveHints()
)
