package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.pointing.CalibrationBlocker

/** The list that disables Start is also the complete, actionable explanation beside it. */
@Composable
internal fun PointingCalibrationBlockers(issues: List<CalibrationBlocker>, onResolve: (CalibrationBlocker) -> Unit) {
    val labels = mapOf(
        CalibrationBlocker.UNFIXED to stringResource(R.string.wfc_need_fixed),
        CalibrationBlocker.UNLOCKED to stringResource(R.string.wfc_need_locked),
        CalibrationBlocker.SITE to stringResource(R.string.wfc_need_site),
        CalibrationBlocker.PHONE_PERMISSION to stringResource(R.string.wfc_camera_permission),
        CalibrationBlocker.PHONE_LENS to stringResource(R.string.wfc_need_lens),
        CalibrationBlocker.MAIN_OPTICS to stringResource(R.string.wfc_need_main_optics),
        CalibrationBlocker.AUXILIARY_OPTICS to stringResource(R.string.wfc_need_auxiliary_optics),
        CalibrationBlocker.AUXILIARY_CAMERA to stringResource(R.string.wfc_need_auxiliary_camera),
        CalibrationBlocker.AUXILIARY_FORMAT to stringResource(R.string.wfc_need_raw),
        CalibrationBlocker.GUIDING to stringResource(R.string.wfc_need_stop_guiding),
        CalibrationBlocker.AUXILIARY_SETTINGS to stringResource(R.string.wfa_wait_settings),
        CalibrationBlocker.AUXILIARY_EXPOSURE to stringResource(R.string.wfc_need_exposure),
        CalibrationBlocker.MAIN_CAMERA to stringResource(R.string.wfc_need_main_camera),
        CalibrationBlocker.DATABASE to stringResource(R.string.wfa_install_database),
        CalibrationBlocker.CENTERING to stringResource(R.string.wfc_need_centering)
    )
    val blockers = issues.map { issue ->
        ObservatoryCalibrationBlockerUi(
            message = labels.getValue(issue),
            testTag = "pointing-blocker-${issue.name}",
            onClick = if (issue == CalibrationBlocker.AUXILIARY_SETTINGS) null else {
                { onResolve(issue) }
            }
        )
    }
    ObservatoryCalibrationBlockerList(blockers)
}

@Composable
internal fun PointingAdvancedToggle(expanded: Boolean, onClick: () -> Unit) {
    val state = stringResource(if (expanded) R.string.wfc_expanded else R.string.wfc_collapsed)
    TextButton(onClick = onClick, modifier = Modifier.testTag("pointing-options").semantics { stateDescription = state }) {
        Text(stringResource(R.string.wfc_advanced))
        Spacer(Modifier.width(4.dp))
        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null, modifier = Modifier.testTag("pointing-options-arrow"))
    }
}
