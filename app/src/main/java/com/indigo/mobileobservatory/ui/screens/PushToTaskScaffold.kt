package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.catalog.CatalogObject

/** Each optical source owns its capture session inside the same target and navigation. */
@Composable
internal fun PushToTaskScaffold(
    title: String,
    onBack: () -> Unit,
    onChooseTarget: (() -> Unit)?,
    onSettings: () -> Unit,
    changeTargetLabel: Int = R.string.push_to_change_target,
    content: @Composable (PaddingValues) -> Unit
) {
    ObservatoryPushToTaskScaffold(
        title = title,
        onBack = onBack,
        onChooseTarget = onChooseTarget,
        chooseTargetLabel = stringResource(changeTargetLabel),
        onSettings = onSettings,
        notice = { LocalFieldGuideNotice.current() },
        content = content
    )
}

@Composable
internal fun PushToTargetPicker(onDismiss: () -> Unit, onSelected: (CatalogObject) -> Unit) {
    BackHandler(enabled = rememberPageForeground(), onBack = onDismiss)
    TargetLibraryScreen(onBack = onDismiss, onGuideTo = onSelected, onSelectTarget = onSelected, showSequenceActions = false,
        onGuideSolarSystemTarget = { id, label ->
            val body = requireNotNull(PushSolarBody.fromId(id))
            val snapshot = body.position(java.time.Instant.now(), null)
            val type = when (body) {
                PushSolarBody.Moon -> "Moon"
                PushSolarBody.Pluto -> "Dwarf Planet"
                else -> "Planet"
            }
            onSelected(CatalogObject(id, label, type,
                snapshot.raDeg / 15.0, snapshot.decDeg, null, solarBody = body))
        })
}
