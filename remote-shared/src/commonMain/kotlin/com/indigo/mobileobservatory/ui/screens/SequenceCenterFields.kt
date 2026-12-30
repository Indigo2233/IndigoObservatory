package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.sequence.SequenceCenterPath
import com.indigo.mobileobservatory.sequence.SequenceCenterPolicy
import com.indigo.mobileobservatory.ui.components.SequenceDropdownField
import com.indigo.mobileobservatory.ui.components.SequenceInlineNotice
import com.indigo.mobileobservatory.ui.components.SequenceToggleChip
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import org.jetbrains.compose.resources.stringResource

@Composable
internal expect fun sequenceUsesChinese(): Boolean

@Composable
internal fun SequenceCenterFields(
    policy: SequenceCenterPolicy?,
    rotate: Boolean,
    enabled: Boolean,
    onChange: (SequenceCenterPolicy) -> Unit
) {
    val chinese = sequenceUsesChinese()
    val paths = SequenceCenterPath.entries.filter { !rotate || it == SequenceCenterPath.PRIMARY }
    val selected = policy?.takeIf { it.path in paths }
    SequenceDropdownField(
        value = selected?.path?.name.orEmpty(),
        valueLabel = selected?.sourceLabel(chinese) ?: stringResource(Res.string.sequence_center_invalid),
        label = stringResource(Res.string.sequence_center_source),
        options = paths.map { it.name to SequenceCenterPolicy(it).sourceLabel(chinese) },
        onSelect = { source ->
            val path = SequenceCenterPath.valueOf(source)
            if (path != selected?.path) onChange(SequenceCenterPolicy(path, policy?.toleranceArcmin ?: 1))
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled && (!rotate || selected == null),
        testTag = "sequence_center_source"
    )
    if (rotate) SequenceInlineNotice(stringResource(Res.string.sequence_center_rotate_hint))
    if (selected == null) return
    val angle = selected.toleranceArcmin
    val field = stringResource(Res.string.sequence_center_field)
    SequenceDropdownField(
        value = angle?.toString() ?: "FIELD",
        valueLabel = angle?.let { "$it′" } ?: field,
        label = stringResource(Res.string.sequence_center_acceptance),
        options = buildList {
            if (selected.path == SequenceCenterPath.AUX_TO_PRIMARY) add("FIELD" to field)
            (1..30).forEach { add(it.toString() to "$it′") }
        },
        onSelect = { onChange(selected.copy(toleranceArcmin = it.toIntOrNull())) },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        testTag = "sequence_center_acceptance"
    )
    if (selected.auxiliary) SequenceToggleChip(
        label = stringResource(Res.string.sequence_center_allow_handoff),
        checked = selected.allowGuideHandoff,
        onCheckedChange = { onChange(selected.copy(allowGuideHandoff = it)) },
        enabled = enabled,
        testTag = "sequence_center_handoff"
    )
}

@Composable
internal fun sequenceCenterMessage(message: String?): String? {
    if (message == null || !message.startsWith("sequence_center_")) return message
    val issue = message.removePrefix("sequence_center_issue_")
    CenteringIssue.entries.firstOrNull { it.name == issue }?.let {
        // A preflight status is informational. Do not label it like an executable repair action.
        return stringResource(when (it) {
            CenteringIssue.MOUNT_DISCONNECTED -> Res.string.sequence_issue_mount
            CenteringIssue.MOUNT_READ_ONLY -> Res.string.sequence_issue_readonly
            CenteringIssue.MOUNT -> Res.string.aux_center_readback
            CenteringIssue.SITE -> Res.string.sequence_issue_site
            CenteringIssue.OPTICS -> Res.string.sequence_issue_optics
            CenteringIssue.DATABASE -> Res.string.sequence_issue_database
            CenteringIssue.EXPOSURE -> Res.string.sequence_issue_exposure
            CenteringIssue.RAW -> Res.string.sequence_issue_raw
            CenteringIssue.PREVIEW -> Res.string.sequence_issue_preview
            CenteringIssue.CALIBRATION -> Res.string.sequence_issue_alignment
            CenteringIssue.GUIDING -> Res.string.sequence_issue_guiding
            CenteringIssue.BUSY -> Res.string.aux_center_busy
            CenteringIssue.SAME_CAMERA -> Res.string.sequence_issue_same_camera
        })
    }
    return stringResource(when (message) {
        "sequence_center_invalid" -> Res.string.sequence_center_invalid
        "sequence_center_unsupported" -> Res.string.sequence_center_unsupported
        "sequence_center_guide_camera" -> Res.string.sequence_center_guide_camera
        "sequence_center_handoff" -> Res.string.sequence_center_handoff
        "sequence_center_eyepiece" -> Res.string.sequence_center_eyepiece
        "sequence_center_main" -> Res.string.sequence_center_main
        "sequence_center_timeout" -> Res.string.sequence_center_timeout
        "sequence_center_disconnected" -> Res.string.sequence_center_disconnected
        "sequence_center_failed" -> Res.string.sequence_center_failed
        "sequence_center_guide_lost" -> Res.string.sequence_center_guide_lost
        "sequence_center_verify_failed" -> Res.string.sequence_center_verify_failed
        else -> Res.string.sequence_center_invalid
    })
}
