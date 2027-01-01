package com.indigo.mobileobservatory.quality

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal expect fun rememberStarCsvSaver(done: (Boolean?) -> Unit): (String) -> Unit

@Composable
internal fun StarCsvExport(frame: StarFrame, report: JsonObject, model: String?) {
    var state by remember(frame.key, report, model) { mutableStateOf<Boolean?>(null) }
    val save = rememberStarCsvSaver { state = it }
    InspectionAction(onClick = { save(starCsv(frame, report, model)) }) {
        Text(stringResource(Res.string.star_save))
    }
    state?.let { Text(stringResource(if (it) Res.string.star_saved else Res.string.star_save_failed)) }
}

// Export only displayed diagnostics. No file paths, session IDs or observing locations.
internal fun starCsv(frame: StarFrame, report: JsonObject, model: String?) = buildString {
    append("\uFEFFsource,width_px,height_px,version,method,model,scope,region,x_px,y_px,status,reason,valid_stars,")
    append("hfr_px,hfr_mad_px,fwhm_px,fwhm_mad_px,fwhm_major_px,fwhm_minor_px,eccentricity,eccentricity_mad,")
    append("angle_deg,residual,peak,flux,moment_major_px,moment_minor_px,saturated,sampled,attempted,")
    append("fwhm_count,eccentricity_count,region_coverage,per_region_limit,selection,cropped,member_index\r\n")
    fun quote(value: String): String {
        val safe = value.replace("\r", " ").replace("\n", " ").replace("\"", "\"\"")
        val guarded = when (safe.trimStart().firstOrNull()) {
            '=', '+', '-', '@' -> "'$safe"
            else -> safe
        }
        return "\"$guarded\""
    }
    fun field(value: JsonElement?) = when {
        value !is JsonPrimitive || value is JsonNull -> ""
        value.isString -> quote(value.content)
        else -> value.content
    }
    val name = quote(frame.label.substringAfterLast('/').substringAfterLast('\\'))
    val prefix = listOf(name, frame.width, frame.height, field(report["version"]),
        field(report["method"])).joinToString(",")
    val columns = listOf("x", "y", "status", "reason", "validStars", "hfr", "hfrMad", "fwhm", "fwhmMad",
        "fwhmMajor", "fwhmMinor", "eccentricity", "eccentricityMad", "angleDeg", "residual", "peak", "flux",
        "major", "minor", "saturated", "sampled", "attempted", "fwhmCount", "eccentricityCount", "coverage")
    fun emit(data: JsonObject, model: String) {
        val start = prefix + "," + quote(model) + ","
        // This export describes one pinned frame. Include rejected stars and the native
        // sample cap so that fast moment axes are never mistaken for fitted PSF widths.
        val end = "," + field(data["perRegionLimit"]) + ",all_samples," + frame.cropped + "," + frame.member
        fun row(type: String, record: JsonObject) {
            append(start).append(type).append(',')
                .append(field(record["index"] ?: record["region"]))
            for (column in columns) {
                val value = when (column) {
                    "angleDeg" -> record[column] ?: record.obj("direction")?.get(column)
                    "status" -> record[column] ?: if (type == "star") {
                        JsonPrimitive(if (record.hasValue("reason")) "rejected" else "valid")
                    } else null
                    else -> record[column]
                }
                append(',').append(field(value))
            }
            append(end).append("\r\n")
        }
        row("field", data)
        data.arr("regions").objects().forEach { row("region", it) }
        data.arr("stars").objects().forEach { row("star", it) }
    }
    emit(report, "fast")
    if (model != null) report.obj("psf")?.takeIf { it.str("model") == model }?.let { emit(it, model) }
}
