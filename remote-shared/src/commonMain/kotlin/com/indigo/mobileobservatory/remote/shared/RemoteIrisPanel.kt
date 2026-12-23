package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_action_accepted
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_action_cancelled
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_action_completed
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_action_expired
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_cancel
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_close
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_controller_role
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_cooldown
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_error_busy
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_error_disabled
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_error_general
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_error_paused
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_error_rate
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_error_unauthorized
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_input
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_paused_role
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_send
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_thinking
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_title
import com.indigo.mobileobservatory.remote.shared.resources.iris_remote_viewer_role

/**
 * Shared floating assistant used by the remote workspace and the public Live
 * page. Availability and cooldown timing come from Host declarations; an old
 * Host that omits the declaration shows no entry point.
 */
@Composable
internal fun RemoteIrisOverlay(
    state: RemoteIrisUiState,
    canAsk: Boolean,
    paused: Boolean = false,
    onAsk: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    showTrigger: Boolean = true,
    onConfirmAction: () -> Unit = {},
    onCancelAction: () -> Unit = {},
) {
    var localExpanded by rememberSaveable { mutableStateOf(false) }
    val isExpanded = expanded ?: localExpanded
    fun changeExpanded(value: Boolean) {
        if (expanded == null) localExpanded = value
        onExpandedChange?.invoke(value)
    }
    var input by rememberSaveable { mutableStateOf("") }
    var submitted by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.available) {
        if (!state.available) {
            changeExpanded(false)
            submitted = null
        }
    }
    LaunchedEffect(state.answer, state.answerQuestion) {
        val question = submitted ?: return@LaunchedEffect
        if (state.answer != null && state.answerQuestion == question) input = ""
    }
    LaunchedEffect(state.busy) {
        if (state.busy) submitted = state.pendingQuestion ?: submitted
    }
    if (!state.available) return
    if (!isExpanded) {
        if (showTrigger) {
            Box(modifier) {
                ObservatoryIrisLauncherButton(
                    onClick = { changeExpanded(true) },
                    modifier = Modifier.testTag("remote-iris-open")
                )
            }
        }
        return
    }

    val busy = state.busy
    val cooldown = if (state.cooldownApplies) state.cooldownRemainingSeconds else 0
    val canSend = canAsk && !busy && cooldown == 0 && input.isNotBlank()
    Surface(
        modifier = modifier.widthIn(max = 440.dp).testTag("remote-iris-panel"),
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.iris_remote_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val role = when {
                        paused -> stringResource(Res.string.iris_remote_paused_role)
                        !canAsk -> stringResource(Res.string.iris_remote_paused_role)
                        state.cooldownApplies -> stringResource(
                            Res.string.iris_remote_viewer_role,
                            state.cooldownSeconds.coerceAtLeast(1),
                        )
                        else -> stringResource(Res.string.iris_remote_controller_role)
                    }
                    Text(
                        text = role,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        if (busy) onCancel()
                        changeExpanded(false)
                    },
                    modifier = Modifier.testTag("remote-iris-close"),
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(Res.string.iris_remote_close)
                    )
                }
            }
            state.answer?.let { answer ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Text(
                        text = answer,
                        modifier = Modifier.padding(10.dp).testTag("remote-iris-answer"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            state.actionMessageCode?.let { code ->
                val message = when (code) {
                    "IRIS_ACTION_COMPLETED" -> stringResource(Res.string.iris_remote_action_completed)
                    "IRIS_ACTION_ACCEPTED" -> stringResource(Res.string.iris_remote_action_accepted)
                    "IRIS_ACTION_CANCELLED" -> stringResource(Res.string.iris_remote_action_cancelled)
                    else -> null
                }
                if (message != null) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("remote-iris-action-result"),
                    )
                }
            }
            state.errorCode?.let { code ->
                Text(
                    text = irisRemoteErrorText(code),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("remote-iris-error"),
                )
            }
            state.pendingAction?.let { action ->
                OutlinedCard(Modifier.fillMaxWidth().testTag("remote-iris-action-card")) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(action.title, style = MaterialTheme.typography.titleSmall)
                        Text(action.current, style = MaterialTheme.typography.bodySmall)
                        Text(action.requested, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            action.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = onCancelAction,
                                enabled = !busy && canAsk,
                                modifier = Modifier.testTag("remote-iris-action-cancel"),
                            ) {
                                Text(stringResource(Res.string.iris_remote_cancel))
                            }
                            Button(
                                onClick = onConfirmAction,
                                enabled = !busy && canAsk,
                                modifier = Modifier.testTag("remote-iris-action-confirm"),
                            ) {
                                Text(action.confirmLabel)
                            }
                        }
                    }
                }
            }
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.iris_remote_thinking),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("remote-iris-cancel"),
                    ) {
                        Text(stringResource(Res.string.iris_remote_cancel))
                    }
                }
            } else {
                OutlinedTextField(
                    value = input,
                    onValueChange = { if (it.length <= REMOTE_IRIS_MAX_QUESTION_CHARS) input = it },
                    enabled = canAsk,
                    modifier = Modifier.fillMaxWidth().testTag("remote-iris-input"),
                    placeholder = { Text(stringResource(Res.string.iris_remote_input)) },
                    maxLines = 3,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (cooldown > 0) {
                        Text(
                            text = stringResource(Res.string.iris_remote_cooldown, cooldown),
                            modifier = Modifier.weight(1f).testTag("remote-iris-cooldown"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            val question = input.trim()
                            if (question.isNotEmpty()) {
                                submitted = question
                                onAsk(question)
                            }
                        },
                        enabled = canSend,
                        modifier = Modifier.testTag("remote-iris-send"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(Res.string.iris_remote_send)
                        )
                    }
                }
            }
        }
    }
}

/** Shared assistant entry button; platform hosts may supply their own portrait artwork. */
@Composable
fun ObservatoryIrisLauncherButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {
        Icon(
            Icons.Default.AutoAwesome,
            contentDescription = stringResource(Res.string.iris_remote_title)
        )
    }
) {
    IconButton(onClick = onClick, modifier = modifier) { content() }
}

@Composable
private fun irisRemoteErrorText(code: String): String = when (code) {
    "IRIS_RATE_LIMITED" -> stringResource(Res.string.iris_remote_error_rate)
    "IRIS_DISABLED" -> stringResource(Res.string.iris_remote_error_disabled)
    "LIVE_PAUSED", "IRIS_PAUSED" -> stringResource(Res.string.iris_remote_error_paused)
    "IRIS_UNAUTHORIZED" -> stringResource(Res.string.iris_remote_error_unauthorized)
    "IRIS_ACTION_EXPIRED", "IRIS_ACTION_NOT_FOUND", "IRIS_ACTION_NOT_AVAILABLE" ->
        stringResource(Res.string.iris_remote_action_expired)
    "IRIS_BUSY", "IRIS_UNAVAILABLE", "IRIS_NETWORK_ERROR", "IRIS_TIMEOUT", "IRIS_JOB_NOT_FOUND",
    "IRIS_ACTION_UNAVAILABLE", "IRIS_ACTION_COMMAND_CONFLICT", "IRIS_ACTION_IN_PROGRESS" ->
        stringResource(Res.string.iris_remote_error_busy)
    else -> stringResource(Res.string.iris_remote_error_general)
}
