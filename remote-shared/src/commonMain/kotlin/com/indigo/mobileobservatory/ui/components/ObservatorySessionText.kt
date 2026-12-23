package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_connecting
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_disconnected
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_error
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_holding
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_local
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_occupied
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_read_only
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_reconnecting
import com.indigo.mobileobservatory.remote.shared.resources.observatory_control_waiting
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

/** Localized short status for the persistent connection strip and host settings summary. */
@Composable
fun ObservatorySessionUi.controlSummaryText(): String = when {
    phase == ObservatorySessionPhase.CONNECTING -> stringResource(Res.string.observatory_control_connecting)
    phase == ObservatorySessionPhase.RECONNECTING -> stringResource(Res.string.observatory_control_reconnecting)
    phase == ObservatorySessionPhase.ERROR -> stringResource(Res.string.observatory_control_error)
    !connected -> stringResource(Res.string.observatory_control_disconnected)
    role == ObservatoryRole.VIEW -> stringResource(Res.string.observatory_control_read_only)
    role == ObservatoryRole.HOST -> stringResource(Res.string.observatory_control_local)
    control.isController -> stringResource(Res.string.observatory_control_holding)
    control.heldByOther -> stringResource(Res.string.observatory_control_occupied)
    else -> stringResource(Res.string.observatory_control_waiting)
}
