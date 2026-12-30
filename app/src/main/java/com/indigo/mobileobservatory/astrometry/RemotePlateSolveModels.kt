package com.indigo.mobileobservatory.astrometry

/** A Host-side plate solve result with the FITS/raster hints captured on the Host. */
data class RemotePlateSolveOutcome(
    val result: PlateSolveResult,
    val hints: FitsSolveHints = FitsSolveHints(),
    /** Optional display annotation, never a mount reference or a primary capture. */
    val primaryEstimate: com.indigo.mobileobservatory.pointing.PointingEstimate? = null,
    val remoteEstimate: com.indigo.mobileobservatory.ui.model.PrimaryEstimateUi? = null
)
