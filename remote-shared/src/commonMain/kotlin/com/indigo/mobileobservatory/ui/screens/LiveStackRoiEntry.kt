package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.components.SharedStackRoiPanel
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.launch

/** Dialog rather than an Android bottom sheet. Keep emergency Stop outside the scrolling content. */
@Composable
internal fun LiveStackRoiEntry(
    state: ObservatorySessionUi, actions: ObservatoryActions, target: StackTarget, planner: StackRoiPanelUi?
) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.stack_roi_title)
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("stack-roi-open")) {
        Text(title)
    }
    if (!open || !state.canControl) return
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 680.dp).fillMaxWidth().heightIn(max = 840.dp),
            shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Button(onClick = actions.mount::stopMountMotion,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError)) { Text("STOP") }
                    IconButton(onClick = { open = false }) { Icon(Icons.Default.Close, stringResource(Res.string.close)) }
                }
                if (state.camera.recording.active) {
                    TextButton(onClick = actions.capture::stopRecording) {
                        Text(stringResource(Res.string.observatory_record_stop_recording))
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (planner == null) {
                        Text(stringResource(Res.string.stack_roi_need_camera), style = MaterialTheme.typography.bodySmall)
                    } else key(planner.revision) {
                        val edit = LiveStackEdit(StackOperation.ROI_PLAN, state.stack.generation, target,
                            layoutRevision = planner.revision)
                        val scope = rememberCoroutineScope()
                        var pending by remember { mutableStateOf(false) }
                        var rejected by remember { mutableStateOf(false) }
                        var review by remember { mutableIntStateOf(0) }
                        fun change(proposal: LiveStackEdit) {
                            if (pending) return
                            pending = true
                            rejected = false
                            scope.launch {
                                try {
                                    rejected = !actions.tasks.changeStackRoi(proposal)
                                    if (rejected) review++
                                } finally { pending = false }
                            }
                        }
                        if (rejected) Text(stringResource(Res.string.stack_roi_changed),
                            color = MaterialTheme.colorScheme.error)
                        SharedStackRoiPanel(
                            if (pending) planner.copy(application = StackRoiApplyState(StackRoiApplyPhase.APPLYING))
                            else planner, showBinning = true,
                            onBin = { change(edit.copy(operation = StackOperation.ROI_BIN, recommendedBin = it)) },
                            plan = { choice -> key(review) { ReviewRange(planner, choice, edit, actions) } },
                            onApply = { roi, choice ->
                                change(edit.copy(operation = StackOperation.ROI_APPLY,
                                    recommendedRoi = roi, choice = choice))
                                true // Only Host readback can display "applied".
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewRange(
    planner: StackRoiPanelUi, choice: StackRoiChoice, edit: LiveStackEdit, actions: ObservatoryActions
): StackRoiPlan? = key(planner, choice) {
    var retry by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<StackRoiPlan?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        answer = actions.tasks.planStackRoi(edit.copy(choice = choice))
        failed = answer == null
    }
    if (failed) {
        Text(stringResource(Res.string.stack_roi_changed), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { failed = false; retry++ }) { Text(stringResource(Res.string.observatory_retry)) }
    } else if (answer == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    answer
}
