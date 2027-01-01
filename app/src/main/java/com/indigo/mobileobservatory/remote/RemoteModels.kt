package com.indigo.mobileobservatory.remote

enum class RemoteHostPhase {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR
}

enum class RemoteSessionRole {
    VIEW,
    CONTROL;

    companion object {
        fun fromWire(value: String?): RemoteSessionRole? =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

enum class RemoteClientKind {
    WEB,
    ANDROID,
    UNKNOWN;

    companion object {
        fun fromWire(value: String?): RemoteClientKind =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: WEB
    }
}

internal enum class RemoteCapability(val wireName: String) {
    SESSION_IDENTITY("session.identity"),
    CONTROL_LEASE("control.lease"),
    IDEMPOTENT_COMMANDS("command.idempotent"),
    MAIN_PREVIEW("frame.main"),
    STACK_PREVIEW("frame.stack"),
    GUIDE_PREVIEW("frame.guide"),
    CAMERA_EXPOSURE("camera.exposure"),
    CAMERA_GAIN("camera.gain"),
    CAMERA_PREVIEW_CONTROL("camera.preview"),
    CAPTURE_SNAPSHOT("camera.snapshot"),
    CAMERA_LONG_EXPOSURE("camera.longExposure"),
    CAMERA_BINNING("camera.binning"),
    CAMERA_ROI("camera.roi"),
    CAMERA_PIXEL_FORMAT("camera.pixelFormat"),
    CAMERA_READOUT_MODE("camera.readoutMode"),
    CAMERA_USB_BANDWIDTH("camera.usbBandwidth"),
    CAMERA_ENVIRONMENT("camera.environment"),
    CAMERA_COOLER("camera.cooler"),
    CAMERA_COOLING_TARGET("camera.coolingTarget"),
    CAMERA_COOLING_RAMP("camera.coolingRamp"),
    CAMERA_AUTO_EXPOSURE("camera.autoExposure"),
    CAMERA_AWB("camera.awb"),
    CAMERA_RECORDING("camera.recording"),
    PREVIEW_STRETCH("preview.stretch"),
    PREVIEW_LP750("preview.lp750"),
    GUIDE_CONTROL("guide.control"),
    GUIDE_CAMERA_SETTINGS("guide.cameraSettings"),
    FILTER_WHEEL_CONTROL("filterWheel.control"),
    COVER_CALIBRATOR_CONTROL("cover.control"),
    ROTATOR_CONTROL("rotator.control"),
    POWER_BOX_CONTROL("powerBox.control"),
    FOCUSER_MOVE("focuser.move"),
    FOCUSER_CONFIG("focuser.config"),
    FOCUSER_AUTOFOCUS("focuser.autofocus"),
    MOUNT_GOTO("mount.goto"),
    MOUNT_STOP("mount.stop"),
    MOUNT_HOME("mount.home"),
    MOUNT_MANUAL_LEASE("mount.manualLease"),
    MOUNT_TRACKING("mount.tracking"),
    MOUNT_RATE("mount.rate"),
    MOUNT_CONNECT("mount.connect"),
    DEVICE_DISCOVERY("device.discovery"),
    CAMERA_CONNECT("camera.connect"),
    GUIDE_CAMERA_CONNECT("guide.cameraConnect"),
    ACCESSORY_CONNECT("accessory.connect"),
    SEQUENCE_SIMPLE("sequence.simple"),
    SEQUENCE_HISTORY("sequence.history"),
    STAR_INSPECTION("inspection.stars"),
    STAR_REVIEW("inspection.review"),
    CANCEL_INSPECTION_OPEN("inspection.cancelOpen"),
    FOCUS_FIELD("inspection.focus"),
    LIVE_STACK_CONTROL("stack.control"),
    SOLAR_SCAN("solar.scan"),
    SOLAR_ROI("solar.roi"),
    SOLAR_RECONSTRUCTION("solar.reconstruct"),
    SOLAR_HISTORY("solar.history"),
    VIRTUAL_OBSERVATION("camera.virtualObservation"),
    POLAR_SOLVE("polar.solve"),
    POLAR_AXIS("polar.axis"),
    POLAR_WORKFLOW("polar.workflow"),
    PLATE_SOLVE("plate.solve"),
    AUXILIARY_POINTING("pointing.auxiliary"),
    MAIN_CENTER_SETTINGS(com.indigo.mobileobservatory.remote.shared.MAIN_CENTER_SETTINGS),
    FILE_BROWSING("files.browse"),
    MEDIA_IMPORT("files.import"),
    MEDIA_PREVIEW("files.preview"),
    FOCUS_PREVIEW("camera.preview.focus"),
    MEDIA_TRASH("files.trash")
}

data class RemoteControlState(
    val held: Boolean = false,
    val isController: Boolean = false,
    val expiresAtMs: Long? = null,
    val epoch: Long = 0L
)

data class RemoteRequestContext(
    val sessionId: String,
    val role: RemoteSessionRole,
    val clientKind: RemoteClientKind,
    val control: RemoteControlState,
    val cameraPanel: String? = null,
    val checkControl: () -> Boolean = { control.isController }
)

data class RemoteObservatoryState(
    val phase: RemoteHostPhase = RemoteHostPhase.STOPPED,
    val useHotspot: Boolean = false,
    val addresses: List<String> = emptyList(),
    val controlUrl: String? = null,
    val viewUrl: String? = null,
    val hotspotSsid: String? = null,
    val hotspotPassphrase: String? = null,
    val clientCount: Int = 0,
    val imageFps: Double = 0.0,
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val batteryOptimized: Boolean = false,
    val thermalStatus: Int = 0,
    val message: String? = null,
    val backgroundRestricted: Boolean? = null,
    val storageLow: Boolean? = null
)

internal data class RemoteCredentials(
    val controlToken: String,
    val viewToken: String
) {
    fun roleFor(token: String?): RemoteSessionRole? = when (token) {
        controlToken -> RemoteSessionRole.CONTROL
        viewToken -> RemoteSessionRole.VIEW
        else -> null
    }
}

data class EncodedRemoteFrame(
    val sequence: Long,
    val capturedAtMs: Long,
    val jpeg: ByteArray,
    /** Host only. Still valid for focus measurements until this source is retired. */
    internal val sourceEpoch: Long = 0L
)

data class RemotePowerSnapshot(
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val batteryOptimized: Boolean = false,
    val thermalStatus: Int = 0,
    val backgroundRestricted: Boolean = false,
    val storageLow: Boolean = false
)

internal interface RemoteHostPort {
    fun statusJson(context: RemoteRequestContext, clients: Int): String
    fun horizonJson(): String? = null
    fun frame(kind: String): EncodedRemoteFrame?
    fun frameRequested(kind: String) {}
    fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String
    fun clientsChanged(clients: Int)
}
