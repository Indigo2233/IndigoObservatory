package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.astro.OpticsTrainConfig
import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.pointing.MountModelRevision
import com.indigo.mobileobservatory.pointing.OpticalCalibration

typealias AuxiliaryCenterProblem = com.indigo.mobileobservatory.ui.model.CenteringIssue

/** No frame counters, polling timestamps, or derived guide errors in the confirmation identity. */
data class AuxiliaryCenterOffer(
    val cameraName: String,
    val eyepiece: Boolean,
    val fieldDiameterDeg: Double?,
    val handoff: Boolean,
    val temporaryExposureUs: Float?,
    val problem: AuxiliaryCenterProblem?,
    val residualArcmin: Double? = null,
    val binding: AuxiliaryCenterBinding? = null,
    val secondaryOnly: Boolean = false,
    val remoteRevision: String? = null
)

/** A local permission snapshot, not a command payload. Direction revisions expire on every slew. */
data class AuxiliaryCenterBinding internal constructor(
    internal val camera: Camera,
    internal val identity: String,
    internal val site: ObserverSite,
    internal val revision: MountModelRevision,
    internal val relationship: OpticalCalibration?,
    internal val primaryInstallation: Long,
    internal val secondaryInstallation: Long,
    internal val primary: OpticsTrainConfig,
    internal val secondary: OpticsTrainConfig,
    internal val primaryFocal: Float?,
    internal val secondaryFocal: Float,
    internal val fieldDiameterDeg: Double?,
    internal val pixelSizeUm: Float,
    internal val roi: Roi,
    internal val scale: Int,
    internal val bin: Int,
    internal val pixelFormat: PixelFormat,
    internal val gain: Float,
    internal val exposureUs: Float,
    internal val stopSignal: Long
)
