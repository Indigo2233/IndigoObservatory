package com.indigo.mobileobservatory.remote.shared

internal data class PickedSequenceJson(
    val name: String,
    val json: String,
    val error: String? = null
)

internal fun interface RemoteSequenceFilePicker {
    suspend fun pickJsonFile(): PickedSequenceJson?
}

internal expect val remoteSequenceFilePicker: RemoteSequenceFilePicker?

internal expect fun downloadSequenceJsonFile(fileName: String, json: String): String?
