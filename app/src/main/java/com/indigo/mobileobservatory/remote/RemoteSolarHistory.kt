package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.solar.*
import com.indigo.mobileobservatory.ui.screens.formatInstant
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanUiState
import com.indigo.mobileobservatory.ui.viewmodel.toRemoteJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun appendSolarProducts(files: JSONArray, leg: SolarScanLegRecord, repository: RemoteFileRepository) {
    val summary = leg.reconstruction ?: return
    for (product in SolarOutputProduct.entries) {
        val path = summary.pathFor(product) ?: continue
        val entry = repository.findByFile(File(path), "captures")
            ?: repository.findByFile(File(path), "recordings") ?: continue
        files.put(JSONObject()
            .put("fileId", entry.id).put("name", entry.name).put("product", product.name)
            .put("scope", entry.scope).put("kind", entry.kind)
            .put("size", entry.size).put("modifiedMs", entry.modifiedMs))
    }
}

/** Keep manifests, source paths and raw spectra off the periodic status channel. */
internal fun remoteSolarHistory(
    state: SolarScanUiState, ids: List<String>, repository: RemoteFileRepository
): JSONObject {
    val selection = ids.toSet()
    val details = selection.isNotEmpty()
    fun encode(run: SolarScanTaskRecord) = JSONObject()
        .put("id", run.id).put("batchId", run.batchId).put("title", run.title)
        .put("date", formatInstant(run.completedAtUtc ?: run.createdAtUtc))
        .put("legs", JSONArray(run.legs.map { leg ->
            JSONObject().put("number", leg.number).put("recordingFrames", leg.recordingFrames).apply {
                if (details) {
                    leg.coverage?.let { report ->
                        put("coverage", JSONObject()
                            .put("first", report.firstContactFraction).put("last", report.lastContactFraction)
                            .put("start", report.startBlankArcsec).put("end", report.endBlankArcsec)
                            .put("complete", report.completeDiskCovered).put("stable", report.stableCoverageFraction)
                            .put("acceleration", report.accelerationOverlapsDisk)
                            .put("deceleration", report.decelerationOverlapsDisk))
                    }
                    put("slitTracking", leg.slitTracking.toRemoteJson())
                    put("slitHistory", JSONArray(leg.slitReports.map { it.json() }))
                    put("files", JSONArray().also { appendSolarProducts(it, leg, repository) })
                }
            }
        })).apply {
            if (details) put("warnings", JSONArray(run.warnings))
        }
    val active = if (details) state.runs.filter { it.id in selection } else state.runs
    require(!details || active.size == selection.size) { "solar history selection changed" }
    return JSONObject().put("runs", JSONArray(active.map(::encode))).apply {
        if (!details) put("trash", JSONArray(state.trashedRuns.map(::encode)))
    }
}
