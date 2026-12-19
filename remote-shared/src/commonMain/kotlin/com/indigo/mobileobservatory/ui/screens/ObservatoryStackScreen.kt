package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryChoiceRow
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryStackScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    advancedSlot: (@Composable () -> Unit)? = null,
    postStackSlot: (@Composable () -> Unit)? = null,
    previewImage: ImageBitmap? = state.preview
) {
    val stack = state.stack
    val canControl = state.canControl && state.capabilities.liveStack
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.canControl) {
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        val previewModifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
        if (previewSlot != null) {
            previewSlot(previewModifier, previewImage)
        } else {
            Box(
                modifier = previewModifier
                    .background(Color.Black)
                    .testTag("stack-preview")
            ) {
                if (previewImage != null) {
                    Image(
                        bitmap = previewImage,
                        contentDescription = stringResource(Res.string.observatory_stack_preview),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Layers,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            stringResource(Res.string.observatory_stack_preview),
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        ObservatoryCard(
            title = stringResource(Res.string.observatory_tool_live_stack),
            subtitle = stack.phase
        ) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_stack_status))
            ObservatoryItemLine(stringResource(Res.string.observatory_stack_status), stack.phase)
            ObservatoryItemLine(
                stringResource(Res.string.observatory_stack_target),
                when (stack.target.uppercase()) {
                    "PLANETARY" -> stringResource(Res.string.observatory_stack_planetary)
                    "DEEP_SKY" -> stringResource(Res.string.observatory_stack_deep_sky)
                    else -> stack.target.ifBlank { "—" }
                }
            )
            if (stack.received > 0) {
                ObservatoryProgressBar(
                    stack.accepted.toFloat() / stack.received.toFloat(),
                    Modifier.fillMaxWidth()
                )
            }
            ObservatoryItemLine(
                stringResource(Res.string.observatory_stack_counts),
                "${stack.received} / ${stack.accepted} / ${stack.rejected} / ${stack.dropped}"
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_stack_quality),
                "${stack.stars} · ${formatDecimal(stack.rmsPixels, 2)} px"
            )
            if (stack.exposureSeconds > 0.0) {
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_exposure_label),
                    "${formatDecimal(stack.exposureSeconds, 2)} s"
                )
            }
            stack.reason?.takeIf(String::isNotBlank)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_stack_start),
                    onClick = actions.tasks::startLiveStack,
                    enabled = canControl && !stack.active,
                    tone = ObservatoryButtonTone.GOOD,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_stack_pause),
                    onClick = actions.tasks::pauseLiveStack,
                    enabled = canControl && stack.running,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_stack_continue),
                    onClick = actions.capture::continueAfterRecordLimit,
                    enabled = canControl && stack.paused,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_stack_reset),
                    onClick = actions.tasks::resetLiveStack,
                    enabled = canControl,
                    tone = ObservatoryButtonTone.DANGER,
                    modifier = Modifier.weight(1f)
                )
            }
            ObservatoryChoiceRow(
                options = listOf(
                    "DEEP_SKY" to stringResource(Res.string.observatory_stack_deep_sky),
                    "PLANETARY" to stringResource(Res.string.observatory_stack_planetary)
                ),
                selected = stack.target.uppercase(),
                onSelect = actions.tasks::setLiveStackTarget,
                enabled = canControl && !stack.active
            )
        }
        advancedSlot?.invoke()
        if (postStackSlot != null) {
            postStackSlot()
        } else {
            ObservatoryCard(title = stringResource(Res.string.observatory_tool_post_stack)) {
                if (state.capabilities.postStack) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_tool_post_stack),
                        onClick = actions.tasks::openPostStack,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        stringResource(Res.string.observatory_stack_post_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

