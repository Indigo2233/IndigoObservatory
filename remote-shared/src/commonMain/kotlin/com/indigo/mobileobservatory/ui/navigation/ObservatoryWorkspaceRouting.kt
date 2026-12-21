package com.indigo.mobileobservatory.ui.navigation

import androidx.compose.runtime.Composable

/** Platform-independent classification of the active navigation entry. */
enum class ObservatoryRouteKind {
    WORKSPACE, SETTINGS, TARGETS, PLAYER, PREPARATION, POINTING_CALIBRATION, PUSH_TO,
    PLATE_SOLVE, SOLVED_FRAMING, POLAR_ALIGNMENT, GUIDE, SOLAR_SCAN, SEQUENCE, STACK, HORIZON_PROFILE,
    PHONE_DEBUG
}

data class ObservatoryResolvedRoute(
    val navigation: ObservatoryNavigation,
    val workspace: ObservatoryWorkspace,
    val page: ObservatoryPage?,
    val kind: ObservatoryRouteKind
)

fun ObservatoryNavigation.resolveRoute(): ObservatoryResolvedRoute {
    val kind = when (current) {
        null, ObservatoryDestination.WORKSPACE_ROOT -> ObservatoryRouteKind.WORKSPACE
        ObservatoryDestination.SETTINGS -> ObservatoryRouteKind.SETTINGS
        ObservatoryDestination.TARGETS -> ObservatoryRouteKind.TARGETS
        ObservatoryDestination.PLAYER -> ObservatoryRouteKind.PLAYER
        ObservatoryDestination.PREPARATION -> ObservatoryRouteKind.PREPARATION
        ObservatoryDestination.POINTING_SETUP, ObservatoryDestination.AUXILIARY_CALIBRATION ->
            ObservatoryRouteKind.POINTING_CALIBRATION
        ObservatoryDestination.PUSH_TO, ObservatoryDestination.PUSH_TO_AUXILIARY -> ObservatoryRouteKind.PUSH_TO
        ObservatoryDestination.PLATE_SOLVE -> ObservatoryRouteKind.PLATE_SOLVE
        ObservatoryDestination.SOLVED_FRAMING -> ObservatoryRouteKind.SOLVED_FRAMING
        ObservatoryDestination.POLAR_ALIGNMENT -> ObservatoryRouteKind.POLAR_ALIGNMENT
        ObservatoryDestination.GUIDE -> ObservatoryRouteKind.GUIDE
        ObservatoryDestination.SOLAR_SCAN -> ObservatoryRouteKind.SOLAR_SCAN
        ObservatoryDestination.SEQUENCE -> ObservatoryRouteKind.SEQUENCE
        ObservatoryDestination.STACK -> ObservatoryRouteKind.STACK
        ObservatoryDestination.HORIZON_PROFILE -> ObservatoryRouteKind.HORIZON_PROFILE
        ObservatoryDestination.PHONE_DEBUG -> ObservatoryRouteKind.PHONE_DEBUG
    }
    return ObservatoryResolvedRoute(this, workspace, pages.lastOrNull(), kind)
}

/** Named bindings for platform pages. The shared host owns route selection and back wiring. */
interface ObservatoryPageBindings {
    @Composable fun workspace(route: ObservatoryResolvedRoute)
    @Composable fun settings(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun targets(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun player(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun preparation(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun pointingCalibration(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun pushTo(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun plateSolve(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun solvedFraming(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun polarAlignment(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun guide(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun solarScan(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun sequence(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun stack(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun horizonProfile(route: ObservatoryResolvedRoute, onBack: () -> Unit)
    @Composable fun phoneDebug(route: ObservatoryResolvedRoute, onBack: () -> Unit)
}

@Composable
fun ObservatoryWorkspaceRouteHost(
    navigation: ObservatoryNavigation,
    onBack: () -> Unit,
    bindings: ObservatoryPageBindings
) {
    val route = navigation.resolveRoute()
    when (route.kind) {
        ObservatoryRouteKind.WORKSPACE -> bindings.workspace(route)
        ObservatoryRouteKind.SETTINGS -> bindings.settings(route, onBack)
        ObservatoryRouteKind.TARGETS -> bindings.targets(route, onBack)
        ObservatoryRouteKind.PLAYER -> bindings.player(route, onBack)
        ObservatoryRouteKind.PREPARATION -> bindings.preparation(route, onBack)
        ObservatoryRouteKind.POINTING_CALIBRATION -> bindings.pointingCalibration(route, onBack)
        ObservatoryRouteKind.PUSH_TO -> bindings.pushTo(route, onBack)
        ObservatoryRouteKind.PLATE_SOLVE -> bindings.plateSolve(route, onBack)
        ObservatoryRouteKind.SOLVED_FRAMING -> bindings.solvedFraming(route, onBack)
        ObservatoryRouteKind.POLAR_ALIGNMENT -> bindings.polarAlignment(route, onBack)
        ObservatoryRouteKind.GUIDE -> bindings.guide(route, onBack)
        ObservatoryRouteKind.SOLAR_SCAN -> bindings.solarScan(route, onBack)
        ObservatoryRouteKind.SEQUENCE -> bindings.sequence(route, onBack)
        ObservatoryRouteKind.STACK -> bindings.stack(route, onBack)
        ObservatoryRouteKind.HORIZON_PROFILE -> bindings.horizonProfile(route, onBack)
        ObservatoryRouteKind.PHONE_DEBUG -> bindings.phoneDebug(route, onBack)
    }
}

/** One Back contract for workspace navigation, overlays and retained native pages. */
@Composable
expect fun ObservatoryWorkspaceBackHandler(
    navigation: ObservatoryNavigation,
    popupVisible: Boolean = false,
    onBack: () -> Unit
)
