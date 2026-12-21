package com.indigo.mobileobservatory.ui.screens

import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.mount.MountSite
import com.indigo.mobileobservatory.pointing.PhoneSiteProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun rememberSavedObserverSite(): PhoneSiteProvider.SavedSite? {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE)
    }
    var saved by remember { mutableStateOf(PhoneSiteProvider.savedSite(context)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key?.startsWith("observer_site_") == true ||
                key in listOf("polar_latitude_deg", "polar_longitude_deg")
            ) {
                saved = PhoneSiteProvider.savedSite(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return saved
}

private fun requestPhoneSite(
    context: Context,
    scope: CoroutineScope,
    onResult: (StarMapObserverSite?, String?) -> Unit
) {
    scope.launch {
        try {
            val site = PhoneSiteProvider.currentSite(context, forcePhoneLocation = true)
            onResult(
                StarMapObserverSite(site.latitudeDeg, site.longitudeDeg, site.elevationMeters),
                null
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Throwable) {
            onResult(null, failure.message)
        }
    }
}

/**
 * Android adapter for the shared [ObserverSiteDialog]. Runtime permission and
 * PhoneSiteProvider stay here; dialog layout, validation and mount-site actions
 * are shared with remote and Web.
 */
@Composable
internal fun ObserverSiteDialog(
    initial: ObserverSite?,
    mountSite: MountSite? = null,
    showMountControls: Boolean = false,
    canReadMountSite: Boolean = false,
    canWriteMountSite: Boolean = false,
    mountBusy: Boolean = false,
    onReadMountSite: (() -> Unit)? = null,
    onWriteMountSite: ((ObserverSite) -> Unit)? = null,
    onOpenHorizonProfile: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeHorizon by remember {
        HorizonProfileRepository.shared(context)
    }.activeProfile.collectAsState()
    val activeHorizonProfile = activeHorizon?.takeIf { it.points.isNotEmpty() }
    val horizonSummary = activeHorizonProfile?.let {
        context.getString(R.string.horizon_site_summary_active, it.name)
    } ?: context.getString(R.string.horizon_site_summary_open)
    val horizonAction = onOpenHorizonProfile
    val horizonActionLabel = horizonAction?.let {
        context.getString(
            if (activeHorizonProfile != null) R.string.horizon_manage_action
            else R.string.horizon_scan_action
        )
    }
    var pendingPhone by remember {
        mutableStateOf<((StarMapObserverSite?, String?) -> Unit)?>(null)
    }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val callback = pendingPhone
        pendingPhone = null
        if (callback == null) return@rememberLauncherForActivityResult
        if (PhoneSiteProvider.hasPermission(context)) {
            requestPhoneSite(context, scope, callback)
        } else {
            callback(null, context.getString(R.string.location_permission_required))
        }
    }
    val platform = object : ObserverSitePlatform {
        override val supportsPhoneLocation: Boolean = true

        override fun requestPhoneLocation(onResult: (StarMapObserverSite?, String?) -> Unit) {
            if (PhoneSiteProvider.hasPermission(context)) {
                requestPhoneSite(context, scope, onResult)
            } else {
                pendingPhone = onResult
                permission.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        override fun savedSite(): SavedObserverSite? =
            PhoneSiteProvider.savedSite(context)?.let {
                SavedObserverSite(
                    StarMapObserverSite(
                        it.site.latitudeDeg,
                        it.site.longitudeDeg,
                        it.site.elevationMeters
                    ),
                    it.origin
                )
            }

        override fun saveSite(site: StarMapObserverSite, origin: String) {
            PhoneSiteProvider.saveSite(
                context,
                ObserverSite(site.latitudeDeg, site.longitudeDeg, site.elevationMeters),
                origin
            )
        }
    }
    val initialUi = initial?.let {
        StarMapObserverSite(it.latitudeDeg, it.longitudeDeg, it.elevationMeters)
    }
    val mountSiteUi = mountSite?.let { StarMapObserverSite(it.latitudeDeg, it.longitudeDeg) }
    ObserverSiteDialog(
        initial = initialUi,
        platform = platform,
        onDismiss = onDismiss,
        mountSite = mountSiteUi,
        showMountControls = showMountControls,
        canReadMountSite = canReadMountSite,
        canWriteMountSite = canWriteMountSite,
        mountBusy = mountBusy,
        onReadMountSite = onReadMountSite,
        onWriteMountSite = onWriteMountSite?.let { callback ->
            { site ->
                callback(ObserverSite(site.latitudeDeg, site.longitudeDeg, site.elevationMeters))
            }
        },
        horizonSummary = horizonSummary,
        horizonActionLabel = horizonActionLabel,
        onOpenHorizonProfile = horizonAction
    )
}
