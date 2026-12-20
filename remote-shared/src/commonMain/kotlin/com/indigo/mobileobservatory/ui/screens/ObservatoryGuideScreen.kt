package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.indigo.mobileobservatory.guide.GuideVisuals
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi

/**
 * Remote session adapter for the shared guide page. Android local and remote sessions bind
 * their own state and slots to [GuidePage]; the page itself lives in commonMain.
 */
@Composable
fun ObservatoryGuideScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    portrait: Boolean,
    preview: @Composable () -> ImageBitmap? = { state.guidePreview },
    visuals: @Composable () -> GuideVisuals? = { null }
) {
    val previewBitmap = preview()
    val currentVisuals = visuals()
    val canControl = state.canControl && state.capabilities.guide
    val canGuideControl = canControl && state.capabilities.guideControl
    val canCameraSettings = canControl && state.capabilities.guideSettings
    val guideDevice = state.equipment.devices.firstOrNull { it.key == "guide_camera" }
    GuidePage(
        state = GuideWorkspaceUi(
            guide = state.guide,
            mount = state.mount,
            guideCandidates = if (canControl) guideDevice?.candidates.orEmpty() else emptyList(),
            guideCameraName = guideDevice?.detail,
            allowDirectGuideConnect = false,
            canControl = canControl,
            canGuideControl = canGuideControl,
            canCameraSettings = canCameraSettings,
            readOnlyReason = state.control.reason?.takeIf(String::isNotBlank),
            preview = previewBitmap,
            visuals = if (canGuideControl) currentVisuals else null,
            sessionKey = state.mount.sessionId?.toString() ?: state.baseUrl,
            controlEpoch = state.mount.controlEpoch
        ),
        actions = GuideWorkspaceActions(
            guide = actions.guide,
            mount = actions.mount,
            back = actions.navigation::closePage
        ),
        portrait = portrait,
        rmsProvider = { window -> currentVisuals?.rmsByWindow?.get(window.capacity) },
        thumbnail = { profile, thumbnailModifier, raw, toggle ->
            RemoteGuideThumbnail(profile, thumbnailModifier, raw, toggle)
        },
        modifier = modifier
    )
}
