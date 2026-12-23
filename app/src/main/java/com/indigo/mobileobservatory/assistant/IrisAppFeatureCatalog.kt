package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.iris.capability.IrisAccessLevel
import com.indigo.mobileobservatory.iris.capability.IrisApplicationFeatureIds
import com.indigo.mobileobservatory.iris.capability.IrisApplicationFeatureModule
import com.indigo.mobileobservatory.iris.capability.IrisFeatureDescriptor
import com.indigo.mobileobservatory.iris.capability.IrisFeatureId
import com.indigo.mobileobservatory.iris.capability.IrisSurface
import com.indigo.mobileobservatory.iris.capability.allows
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatorySettingsSection
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace

/** Platform presentation bound to a registered application feature. */
internal sealed interface IrisFeatureTarget {
    data class Workspace(val workspace: ObservatoryWorkspace) : IrisFeatureTarget
    data class Destination(val destination: ObservatoryDestination, val argument: String? = null) : IrisFeatureTarget
    data class Settings(val section: ObservatorySettingsSection) : IrisFeatureTarget
}

internal data class IrisAppFeature(
    val descriptor: IrisFeatureDescriptor,
    val title: Int,
    val guide: Int,
    val parents: List<Int>,
    val target: IrisFeatureTarget,
) {
    val id: IrisFeatureId get() = descriptor.id

    fun labels(string: (Int) -> String): List<String> = parents.map(string) + string(title)

    fun path(string: (Int) -> String): String = labels(string).joinToString(" → ")

    fun action(string: (Int) -> String): IrisAction = when (target) {
        is IrisFeatureTarget.Workspace -> IrisAction.OpenWorkspace(target.workspace, string(title))
        is IrisFeatureTarget.Destination -> IrisAction.OpenFeature(target.destination, string(title), target.argument)
        is IrisFeatureTarget.Settings -> IrisAction.OpenSettings(target.section, string(title), id.value)
    }
}

/** Android Host presentation registry. Stable capability declarations live in the shared module. */
internal object IrisAppFeatureCatalog {
    private data class Presentation(
        val title: Int,
        val guide: Int,
        val parents: List<Int>,
        val target: IrisFeatureTarget,
    )

    private val presentations: Map<IrisFeatureId, Presentation> = mapOf(
        IrisApplicationFeatureIds.STAR_MAP to Presentation(
            R.string.star_map, R.string.iris_guide_sky, emptyList(), IrisFeatureTarget.Workspace(ObservatoryWorkspace.STAR_MAP),
        ),
        IrisApplicationFeatureIds.TARGET_LIBRARY to Presentation(
            R.string.target_library_title, R.string.iris_guide_targets, listOf(R.string.star_map), IrisFeatureTarget.Destination(ObservatoryDestination.TARGETS),
        ),
        IrisApplicationFeatureIds.PUSH_TO to Presentation(
            R.string.sse_find_with_scope, R.string.iris_guide_push_to, listOf(R.string.star_map, R.string.wf_star_map_preparation), IrisFeatureTarget.Destination(ObservatoryDestination.PUSH_TO),
        ),
        IrisApplicationFeatureIds.EQUIPMENT to Presentation(
            R.string.wf_equipment, R.string.iris_guide_equipment, emptyList(), IrisFeatureTarget.Workspace(ObservatoryWorkspace.EQUIPMENT),
        ),
        IrisApplicationFeatureIds.CAPTURE to Presentation(
            R.string.wf_capture, R.string.iris_guide_capture, emptyList(), IrisFeatureTarget.Workspace(ObservatoryWorkspace.CAPTURE),
        ),
        IrisApplicationFeatureIds.MEDIA to Presentation(
            R.string.wf_media, R.string.iris_guide_media, emptyList(), IrisFeatureTarget.Workspace(ObservatoryWorkspace.MEDIA),
        ),
        IrisApplicationFeatureIds.PLATE_SOLVE to Presentation(
            R.string.solve_and_offline_database, R.string.iris_guide_plate_solve, listOf(R.string.star_map, R.string.wf_star_map_preparation), IrisFeatureTarget.Destination(ObservatoryDestination.PLATE_SOLVE),
        ),
        IrisApplicationFeatureIds.POINTING_CALIBRATION to Presentation(
            R.string.wf_pointing_setup, R.string.iris_guide_calibration, listOf(R.string.star_map, R.string.wf_star_map_preparation), IrisFeatureTarget.Destination(ObservatoryDestination.POINTING_SETUP),
        ),
        IrisApplicationFeatureIds.POLAR_ALIGNMENT to Presentation(
            R.string.polar_alignment, R.string.iris_guide_polar_alignment, listOf(R.string.star_map, R.string.wf_star_map_preparation), IrisFeatureTarget.Destination(ObservatoryDestination.POLAR_ALIGNMENT),
        ),
        IrisApplicationFeatureIds.GUIDE to Presentation(
            R.string.guiding, R.string.iris_guide_guiding, listOf(R.string.cockpit_tab_tools), IrisFeatureTarget.Destination(ObservatoryDestination.GUIDE),
        ),
        IrisApplicationFeatureIds.SEQUENCE to Presentation(
            R.string.tab_sequence, R.string.iris_guide_sequence, listOf(R.string.cockpit_tab_tools), IrisFeatureTarget.Destination(ObservatoryDestination.SEQUENCE),
        ),
        IrisApplicationFeatureIds.LIVE_STACK to Presentation(
            R.string.stack_live, R.string.iris_guide_live_stack, listOf(R.string.cockpit_tab_tools), IrisFeatureTarget.Destination(ObservatoryDestination.STACK, "LIVE"),
        ),
        IrisApplicationFeatureIds.POST_STACK to Presentation(
            R.string.stack_offline_title, R.string.iris_guide_post_stack, listOf(R.string.wf_media), IrisFeatureTarget.Destination(ObservatoryDestination.STACK, "PLANETARY"),
        ),
        IrisApplicationFeatureIds.SOLAR_SCAN to Presentation(
            R.string.solar_scan, R.string.iris_guide_solar_scan, listOf(R.string.cockpit_tab_tools), IrisFeatureTarget.Destination(ObservatoryDestination.SOLAR_SCAN),
        ),
        IrisApplicationFeatureIds.HORIZON_PROFILE to Presentation(
            R.string.horizon_profiles_title, R.string.iris_guide_horizon_profile, listOf(R.string.cockpit_tab_tools), IrisFeatureTarget.Destination(ObservatoryDestination.HORIZON_PROFILE),
        ),
        IrisApplicationFeatureIds.SETTINGS_GENERAL to Presentation(
            R.string.settings_general, R.string.iris_guide_settings_general, listOf(R.string.settings), IrisFeatureTarget.Settings(ObservatorySettingsSection.GENERAL),
        ),
        IrisApplicationFeatureIds.SETTINGS_REMOTE to Presentation(
            R.string.remote_settings, R.string.iris_guide_settings_remote, listOf(R.string.settings), IrisFeatureTarget.Settings(ObservatorySettingsSection.REMOTE),
        ),
        IrisApplicationFeatureIds.LIVE_BROADCAST to Presentation(
            R.string.remote_live_broadcast_title, R.string.iris_guide_live_broadcast, listOf(R.string.settings, R.string.remote_settings), IrisFeatureTarget.Settings(ObservatorySettingsSection.REMOTE),
        ),
        IrisApplicationFeatureIds.SETTINGS_SEQUENCE to Presentation(
            R.string.tab_sequence, R.string.iris_guide_settings_sequence, listOf(R.string.settings), IrisFeatureTarget.Settings(ObservatorySettingsSection.SEQUENCE),
        ),
        IrisApplicationFeatureIds.SETTINGS_DIAGNOSTICS to Presentation(
            R.string.settings_diagnostics, R.string.iris_guide_settings_diagnostics, listOf(R.string.settings), IrisFeatureTarget.Settings(ObservatorySettingsSection.DIAGNOSTICS),
        ),
    )

    val all: List<IrisAppFeature> = run {
        val descriptors = IrisApplicationFeatureModule.descriptors
        require(descriptors.map { it.id }.toSet() == presentations.keys) {
            "Every registered application feature needs Android presentation or must be hidden by an explicit build rule."
        }
        descriptors.filter { descriptor ->
            IrisSurface.ANDROID_HOST in descriptor.surfaces && com.indigo.mobileobservatory.iris.capability.IrisAuthority.HOST.allows(descriptor.minimumAccess)
        }.map { descriptor ->
            val presentation = presentations.getValue(descriptor.id)
            IrisAppFeature(descriptor, presentation.title, presentation.guide, presentation.parents, presentation.target)
        }
    }

    fun forBuild(sequencerEnabled: Boolean): List<IrisAppFeature> = all.filter { feature ->
        sequencerEnabled || (feature.id != IrisApplicationFeatureIds.SEQUENCE && feature.id != IrisApplicationFeatureIds.SETTINGS_SEQUENCE)
    }

    fun find(id: IrisFeatureId): IrisAppFeature? = all.firstOrNull { it.id == id }

    fun fromModelKey(id: String?): IrisAppFeature? = all.firstOrNull { it.id.value == id }
}
