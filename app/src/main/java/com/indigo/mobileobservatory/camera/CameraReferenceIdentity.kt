package com.indigo.mobileobservatory.camera

import java.util.WeakHashMap
import java.util.UUID

/** Driver-qualified physical serial; anonymous cameras are deliberately connection-local. */
object CameraReferenceIdentity {
    private val anonymous = WeakHashMap<Camera, String>()
    @Synchronized fun of(camera: Camera): String {
        val info = camera.cameraInfo
        return if (info != null && info.serialNumber.isNotBlank())
            "${camera.javaClass.name}:${info.serialNumber.trim()}${info.referenceSuffix}"
        else
            anonymous.getOrPut(camera) { "session:${camera.javaClass.name}:${UUID.randomUUID()}" }
    }
}
