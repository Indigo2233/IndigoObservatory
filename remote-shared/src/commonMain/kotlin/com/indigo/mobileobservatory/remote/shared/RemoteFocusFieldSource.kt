package com.indigo.mobileobservatory.remote.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.indigo.mobileobservatory.quality.FocusFieldScan
import com.indigo.mobileobservatory.quality.FocusFieldSource
import kotlinx.serialization.json.JsonObject

/** Scoped to one foreground grant. Idle clients never poll for curves or change host settings. */
internal class RemoteFocusFieldSource(
    private val reader: InspectionReader,
    override val key: String,
    private val generation: () -> Long = { 0L }
) : FocusFieldSource {
    override val revision get() = generation()
    private var armed by mutableStateOf(false)
    override val recording get() = armed
    override fun setRecording(enabled: Boolean) { armed = enabled }

    override suspend fun scans(): List<FocusFieldScan> =
        reader.json(mapOf("action" to "focusList")).arr("scans").orEmpty().mapNotNull { entry ->
            val item = entry as? JsonObject ?: return@mapNotNull null
            FocusFieldScan(item.str("id") ?: return@mapNotNull null, item.str("label").orEmpty(),
                item.str("filter"), item.str("reason"))
        }

    override suspend fun report(scanId: String): String =
        reader.text(mapOf("action" to "focusReport", "id" to scanId))
}
