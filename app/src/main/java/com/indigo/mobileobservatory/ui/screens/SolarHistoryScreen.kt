package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.indigo.mobileobservatory.solar.*
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanUiState
import com.indigo.mobileobservatory.ui.viewmodel.SolarHistoryAction
import java.io.File

@Composable
internal fun SolarHistoryTab(
    state: SolarScanUiState,
    onOpenResult: (File) -> Unit,
    onUpdate: (ids: List<String>, action: SolarHistoryAction) -> Unit
) {
    val foreground = rememberPageForeground()
    SharedSolarHistoryTab(
        activeRuns = remember(state.runs) { state.runs.map { it.summaryUi() } },
        trashedRuns = remember(state.trashedRuns) { state.trashedRuns.map { it.summaryUi() } },
        busy = state.busy, historyUpdating = state.historyUpdating, historyMessage = state.historyMessage,
        backHandler = { enabled, back -> BackHandler(enabled && foreground, back) },
        resultsDialog = { group, dismiss, trash ->
            val ids = group.map { it.id }.toSet()
            SolarResultsDialog(state.runs.filter { it.id in ids }, dismiss, trash) {
                dismiss()
                onOpenResult(it)
            }
        },
        onUpdate = onUpdate
    )
}

private fun SolarScanTaskRecord.summaryUi() = SolarRunUi(
    id, batchId, title, formatInstant(completedAtUtc ?: createdAtUtc),
    legs.map { SolarLegUi(it.number, it.recordingFrames) }
)

@Composable
internal fun SolarResultsDialog(
    records: List<SolarScanTaskRecord>,
    onDismiss: () -> Unit,
    onTrashRun: ((String) -> Unit)? = null,
    onOpenResult: (File) -> Unit
) {
    val results = remember(records) {
        records.map { run ->
            run.summaryUi().copy(warnings = run.warnings, legs = run.legs.map { leg ->
                val files = SolarOutputProduct.entries.mapNotNull { product ->
                    val path = leg.reconstruction?.pathFor(product) ?: return@mapNotNull null
                    val file = File(path).takeIf(File::isFile) ?: return@mapNotNull null
                    SolarProductFileUi(path, file.name, product.name)
                }
                SolarLegUi(leg.number, leg.recordingFrames, leg.coverage, leg.slitTracking, leg.slitReports, files)
            })
        }
    }
    SharedSolarResultsDialog(results, onDismiss, onTrashRun) { onOpenResult(File(it.fileId)) }
}
