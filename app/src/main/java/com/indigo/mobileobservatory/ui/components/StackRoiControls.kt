package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.screens.MountMotionStopBanner
import com.indigo.mobileobservatory.ui.screens.collectAsStateWithPageLifecycle
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.delay

/** Both capture ROI and live stacking use the same context and action boundary. */
@Composable
fun StackRoiControls(
    viewModel: CameraViewModel,
    showBinning: Boolean = false,
    showTitle: Boolean = !showBinning
) {
    var context by remember { mutableStateOf(viewModel.stackRoiContext()) }
    LaunchedEffect(viewModel) { while (true) { context = viewModel.stackRoiContext(); delay(300) } }
    val application by viewModel.stackRoiApplyState.collectAsStateWithPageLifecycle()
    val current = context
    if (current == null) Text(stringResource(R.string.stack_roi_need_camera), style = MaterialTheme.typography.bodySmall)
    else StackRoiPanel(current, showBinning, showTitle, viewModel::setStackPlanningBin, application) { roi ->
        val applied = viewModel.applyStackRoi(current, roi)
        context = viewModel.stackRoiContext()
        applied
    }
}

@Composable
internal fun StackRoiPanel(context: StackRoiContext, showBinning: Boolean = false,
                          showTitle: Boolean = !showBinning,
                          onBin: (Int) -> Unit = {}, application: StackRoiApplyState = StackRoiApplyState(),
                          onApply: (Roi) -> Boolean) {
    SharedStackRoiPanel(
        context.panel(0, application), showBinning, showTitle, onBin,
        plan = { choice -> remember(context, choice) { context.plan(choice) } },
        onApply = { roi, _ -> onApply(roi) }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StackRoiDialog(viewModel: CameraViewModel, onClose: () -> Unit) {
    val motion by viewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val recording by viewModel.isRecording.collectAsStateWithPageLifecycle()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        PopupWindowBackHandler(onBack = onClose)
        Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .85f).dp).navigationBarsPadding().padding(16.dp)) {
            MountMotionStopBanner(motion, viewModel::stopMountMotion)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.stack_roi_title), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (recording) TextButton(onClick = viewModel::stopRecording) { Text(stringResource(R.string.stop_recording)) }
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { StackRoiControls(viewModel, showBinning = true) }
        }
    }
}
