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
    FOCUSER_MOVE("focuser.move"),
    MOUNT_GOTO("mount.goto"),
    MOUNT_STOP("mount.stop"),
    MOUNT_MANUAL_LEASE("mount.manualLease"),
    SEQUENCE_SIMPLE("sequence.simple"),
    LIVE_STACK_CONTROL("stack.control")
}

data class RemoteControlState(
    val held: Boolean = false,
    val isController: Boolean = false,
    val expiresAtMs: Long? = null
)

data class RemoteRequestContext(
    val sessionId: String,
    val role: RemoteSessionRole,
    val clientKind: RemoteClientKind,
    val control: RemoteControlState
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
    val message: String? = null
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
    val jpeg: ByteArray
)

data class RemotePowerSnapshot(
    val batteryPercent: Int? = null,
    val externalPower: Boolean = false,
    val batteryOptimized: Boolean = false,
    val thermalStatus: Int = 0
)

internal interface RemoteHostPort {
    fun statusJson(context: RemoteRequestContext, clients: Int): String
    fun frame(kind: String): EncodedRemoteFrame?
    fun execute(context: RemoteRequestContext, command: RemoteCommandEnvelope): String
    fun clientsChanged(clients: Int)
}
