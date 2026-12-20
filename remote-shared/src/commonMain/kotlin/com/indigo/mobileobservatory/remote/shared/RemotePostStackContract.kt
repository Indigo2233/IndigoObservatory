package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_control_required_body
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_control_required_title
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_disconnected_body
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_disconnected_title
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_platform_unsupported_body
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_platform_unsupported_title
import com.indigo.mobileobservatory.remote.shared.resources.post_stack_title
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

enum class RemotePostStackOrigin { TOOL, MEDIA, MEDIA_DETAIL }

/**
 * Request handed to the Android app slot. [sourceFileId] is null when the user opens
 * post stacking from Tools without a picked recording. The slot always runs the offline
 * workflow and must never route to live stacking.
 */
data class RemotePostStackRequest(
    val controller: RemoteWorkspaceController,
    val sourceItem: ObservatoryMediaItem? = null,
    val sourceFileId: String? = null,
    val sourceName: String? = null,
    val origin: RemotePostStackOrigin = RemotePostStackOrigin.TOOL,
    val onBack: () -> Unit
)

typealias RemotePostStackSlot = @Composable (RemotePostStackRequest) -> Unit

/** Android MainActivity provides a slot; Web has no provider and stays explicitly unsupported. */
val LocalRemotePostStackSlot = staticCompositionLocalOf<RemotePostStackSlot?> { null }

enum class RemotePostStackBlock { PLATFORM_UNSUPPORTED, DISCONNECTED, CONTROL_REQUIRED }

/**
 * Pure admission rule. Local post stacking can run without a Host once a copy is on the
 * device, so control is required only when the route names a Host source file.
 */
fun remotePostStackBlock(
    slotAvailable: Boolean,
    connected: Boolean,
    canControl: Boolean,
    sourceFileId: String?
): RemotePostStackBlock? {
    val source = sourceFileId?.takeIf(String::isNotBlank)
    return when {
        !slotAvailable -> RemotePostStackBlock.PLATFORM_UNSUPPORTED
        source != null && !connected -> RemotePostStackBlock.DISCONNECTED
        source != null && !canControl -> RemotePostStackBlock.CONTROL_REQUIRED
        else -> null
    }
}

/**
 * Shared entry for the post-stack route. It invokes the platform slot when admitted and
 * otherwise explains the block. It never falls back to the live stack screen.
 */
@Composable
fun RemotePostStackEntry(
    controller: RemoteWorkspaceController,
    state: ObservatorySessionUi,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sourceItem: ObservatoryMediaItem? = null,
    sourceFileId: String? = null,
    sourceName: String? = null,
    origin: RemotePostStackOrigin = RemotePostStackOrigin.TOOL
) {
    val slot = LocalRemotePostStackSlot.current
    val source = (sourceItem?.id ?: sourceFileId)?.takeIf(String::isNotBlank)
    val block = remotePostStackBlock(slot != null, state.connected, state.canControl, source)
    if (block == null && slot != null) {
        slot(RemotePostStackRequest(
            controller = controller,
            sourceItem = sourceItem,
            sourceFileId = source,
            sourceName = sourceItem?.name ?: sourceName,
            origin = origin,
            onBack = onBack
        ))
        return
    }
    RemotePostStackUnavailable(block ?: RemotePostStackBlock.PLATFORM_UNSUPPORTED, onBack, modifier)
}

@Composable
fun RemotePostStackUnavailable(
    block: RemotePostStackBlock,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title: String
    val body: String
    when (block) {
        RemotePostStackBlock.PLATFORM_UNSUPPORTED -> {
            title = stringResource(Res.string.post_stack_platform_unsupported_title)
            body = stringResource(Res.string.post_stack_platform_unsupported_body)
        }
        RemotePostStackBlock.DISCONNECTED -> {
            title = stringResource(Res.string.post_stack_disconnected_title)
            body = stringResource(Res.string.post_stack_disconnected_body)
        }
        RemotePostStackBlock.CONTROL_REQUIRED -> {
            title = stringResource(Res.string.post_stack_control_required_title)
            body = stringResource(Res.string.post_stack_control_required_body)
        }
    }
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(title = stringResource(Res.string.post_stack_title), onBack = onBack)
        ObservatoryNotice(
            title = title,
            body = body,
            tone = when (block) {
                RemotePostStackBlock.PLATFORM_UNSUPPORTED -> NoticeTone.WARNING
                RemotePostStackBlock.DISCONNECTED -> NoticeTone.ERROR
                RemotePostStackBlock.CONTROL_REQUIRED -> NoticeTone.WARNING
            },
            modifier = Modifier.testTag("post-stack-unavailable")
        )
    }
}
