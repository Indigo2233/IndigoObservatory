package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.VulkanPreviewStatus
import com.indigo.mobileobservatory.stacking.SerCfaInterpretation

/** Choices stay local until Apply. Reset wording makes destruction of the old stack explicit. */
@Composable fun CameraCfaDialog(selection: SerCfaInterpretation, rawAvailable: Boolean,
    requiresStackReset: Boolean, applying: Boolean, issue: (SerCfaInterpretation) -> String?,
    onApply: (SerCfaInterpretation, Boolean, Boolean) -> Unit, onDismiss: () -> Unit,
    supportsVulkan: Boolean = false, vulkanEnabled: Boolean = false,
    vulkanStatus: VulkanPreviewStatus = VulkanPreviewStatus.OFF) {
    var useVulkan by rememberSaveable(vulkanEnabled) { mutableStateOf(vulkanEnabled) }
    CameraCfaDialog(
        selection = selection.name,
        rawAvailable = rawAvailable,
        requiresStackReset = requiresStackReset,
        applying = applying,
        issue = { issue(SerCfaInterpretation.valueOf(it)) },
        onApply = { draft, reset -> onApply(SerCfaInterpretation.valueOf(draft), reset, useVulkan) },
        onDismiss = onDismiss
    ) {
        if (supportsVulkan) {
            Row(Modifier.fillMaxWidth().testTag("camera-cfa-vulkan")
                .toggleable(value = useVulkan, enabled = !applying, role = Role.Switch, onValueChange = { useVulkan = it }),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.camera_cfa_vulkan), modifier = Modifier.weight(1f))
                Switch(checked = useVulkan, onCheckedChange = null, enabled = !applying)
            }
            if (useVulkan && vulkanEnabled) Text(stringResource(when (vulkanStatus) {
                VulkanPreviewStatus.ACTIVE -> R.string.camera_cfa_vulkan_active
                VulkanPreviewStatus.CPU_FALLBACK -> R.string.camera_cfa_vulkan_cpu
                else -> R.string.camera_cfa_vulkan_wait
            }), style = MaterialTheme.typography.bodySmall)
        }
    }
}
