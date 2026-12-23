package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.remote.RemoteClientPhase
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.remote.RemoteHostPhase
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastState
import com.indigo.mobileobservatory.remote.RemoteLiveBroadcastStatus
import com.indigo.mobileobservatory.remote.RemoteObservatoryState
import com.indigo.mobileobservatory.remote.RemoteSessionRole

internal data class IrisRemoteProjection(
    val remoteAuthority: String,
    val hostService: String,
    val useHotspot: Boolean,
    val controlLinkAvailable: Boolean,
    val viewingLinkAvailable: Boolean,
    val clients: Int,
    val publicBroadcast: String,
    val broadcastPortReady: Boolean,
    val broadcastViewers: Int?,
    val clientConnection: String,
    val remoteQualification: String?,
    val controlHeld: Boolean?,
    val isController: Boolean?,
    val clientConnecting: Boolean,
    val clientReconnecting: Boolean,
    val hostError: Boolean,
    val clientError: Boolean,
) {
    fun format(): String = buildString {
        append("remoteAuthority=$remoteAuthority")
        append(" hostService=$hostService")
        append(" useHotspot=$useHotspot")
        append(" controlLinkAvailable=$controlLinkAvailable")
        append(" viewingLinkAvailable=$viewingLinkAvailable")
        append(" clients=$clients")
        append(" publicBroadcast=$publicBroadcast")
        append(" broadcastPortReady=$broadcastPortReady")
        broadcastViewers?.let { append(" broadcastViewers=$it") }
        append(" clientConnection=$clientConnection")
        if (remoteQualification != null) append(" remoteQualification=$remoteQualification")
        controlHeld?.let { append(" controlHeld=$it") }
        isController?.let { append(" isController=$it") }
        if (clientConnecting) append(" clientConnecting=true")
        if (clientReconnecting) append(" clientReconnecting=true")
        if (hostError) append(" hostError=true")
        if (clientError) append(" clientError=true")
    }.trim()

    fun toTypedValue(): IrisValue.Record {
        val fields = linkedMapOf<String, IrisValue>(
            "remoteAuthority" to IrisValue.Text(remoteAuthority),
            "hostService" to IrisValue.Text(hostService),
            "useHotspot" to IrisValue.Flag(useHotspot),
            "controlLinkAvailable" to IrisValue.Flag(controlLinkAvailable),
            "viewingLinkAvailable" to IrisValue.Flag(viewingLinkAvailable),
            "clients" to IrisValue.Quantity(clients.toDouble(), "count"),
            "publicBroadcast" to IrisValue.Text(publicBroadcast),
            "broadcastPortReady" to IrisValue.Flag(broadcastPortReady),
            "clientConnection" to IrisValue.Text(clientConnection),
        )
        broadcastViewers?.let { fields["broadcastViewers"] = IrisValue.Quantity(it.toDouble(), "count") }
        remoteQualification?.let { fields["remoteQualification"] = IrisValue.Text(it) }
        controlHeld?.let { fields["controlHeld"] = IrisValue.Flag(it) }
        isController?.let { fields["isController"] = IrisValue.Flag(it) }
        fields["clientConnecting"] = IrisValue.Flag(clientConnecting)
        fields["clientReconnecting"] = IrisValue.Flag(clientReconnecting)
        fields["hostError"] = IrisValue.Flag(hostError)
        fields["clientError"] = IrisValue.Flag(clientError)
        return IrisValue.Record(fields)
    }
}

/**
 * Summarizes the same remote state used by the controls. URLs, tokens, SSIDs,
 * credentials, free-form device text and broadcast copy stay out of model context.
 */
internal fun irisRemoteProjection(
    host: RemoteObservatoryState,
    client: RemoteClientState,
    broadcast: RemoteLiveBroadcastState,
): IrisRemoteProjection {
    val clientActive = client.isRemoteActive
    val authority = when {
        clientActive && client.isController -> "controller"
        clientActive -> "viewer"
        host.phase == RemoteHostPhase.STARTING || host.phase == RemoteHostPhase.RUNNING || host.phase == RemoteHostPhase.STOPPING -> "host"
        else -> "local"
    }
    val qualification = if (clientActive) when (client.role) {
        RemoteSessionRole.VIEW -> "view_only"
        RemoteSessionRole.CONTROL -> if (client.isController) "active_controller" else "control_not_held"
        null -> "unknown"
    } else null
    return IrisRemoteProjection(
        remoteAuthority = authority,
        hostService = host.phase.name,
        useHotspot = host.useHotspot,
        controlLinkAvailable = host.controlUrl != null,
        viewingLinkAvailable = host.viewUrl != null,
        clients = host.clientCount,
        publicBroadcast = broadcast.status.name,
        broadcastPortReady = broadcast.port != null,
        broadcastViewers = broadcast.viewerCount.takeIf { broadcast.status != RemoteLiveBroadcastStatus.STOPPED },
        clientConnection = client.phase.name,
        remoteQualification = qualification,
        controlHeld = client.controlHeld.takeIf { clientActive },
        isController = client.isController.takeIf { clientActive },
        clientConnecting = client.phase == RemoteClientPhase.CONNECTING,
        clientReconnecting = client.phase == RemoteClientPhase.RECONNECTING,
        hostError = host.phase == RemoteHostPhase.ERROR,
        clientError = client.phase == RemoteClientPhase.ERROR,
    )
}

internal fun irisRemoteContext(
    host: RemoteObservatoryState,
    client: RemoteClientState,
    broadcast: RemoteLiveBroadcastState,
): String = irisRemoteProjection(host, client, broadcast).format()
