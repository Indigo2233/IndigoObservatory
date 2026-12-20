package com.indigo.mobileobservatory.remote

import java.io.File
import org.json.JSONObject

internal const val REMOTE_STORAGE_LOW_ABSOLUTE_BYTES = 256L * 1024L * 1024L
internal const val REMOTE_STORAGE_LOW_FRACTION = 0.10

internal fun isRemoteStorageLow(availableBytes: Long, totalBytes: Long): Boolean {
    if (availableBytes < 0L) return false
    if (availableBytes < REMOTE_STORAGE_LOW_ABSOLUTE_BYTES) return true
    if (totalBytes <= 0L) return false
    return availableBytes.toDouble() / totalBytes.toDouble() < REMOTE_STORAGE_LOW_FRACTION
}

internal fun selectRemoteStorageRoot(
    recordingsDir: File?,
    capturesDir: File?,
    internalFilesDir: File
): File = recordingsDir ?: capturesDir ?: internalFilesDir

internal fun remotePowerSnapshotJson(power: RemotePowerSnapshot): JSONObject = JSONObject()
    .put("batteryPercent", power.batteryPercent ?: JSONObject.NULL)
    .put("externalPower", power.externalPower)
    .put("batteryOptimized", power.batteryOptimized)
    .put("thermalStatus", power.thermalStatus)
    .put("imageFps", RemoteFrameEncodingPolicy.previewFps(power.thermalStatus))
    .put("backgroundRestricted", power.backgroundRestricted)
    .put("storageLow", power.storageLow)
