package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

/** Common site model for the shared observer-location and mount-site dialog. */
data class StarMapObserverSite(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val elevationMeters: Double = 0.0
) {
    val valid: Boolean
        get() = latitudeDeg.isFinite() && longitudeDeg.isFinite() && elevationMeters.isFinite() &&
            latitudeDeg in -90.0..90.0 && longitudeDeg in -180.0..180.0
}

data class SavedObserverSite(
    val site: StarMapObserverSite,
    val origin: String
)

/**
 * Platform location and persistence hooks. Android local supplies PhoneSiteProvider
 * and runtime permissions; remote/Web persists a client-local site in StarMapPlatform.
 */
interface ObserverSitePlatform {
    val supportsPhoneLocation: Boolean
    fun requestPhoneLocation(onResult: (StarMapObserverSite?, String?) -> Unit)
    fun savedSite(): SavedObserverSite? = null
    fun saveSite(site: StarMapObserverSite, origin: String) {}
}

/** Client-local observer site store for remote and Web star maps. */
class StarMapPlatformSiteStore(private val platform: StarMapPlatform) : ObserverSitePlatform {
    override val supportsPhoneLocation: Boolean = false

    override fun requestPhoneLocation(onResult: (StarMapObserverSite?, String?) -> Unit) {
        onResult(null, null)
    }

    override fun savedSite(): SavedObserverSite? {
        val latitude = platform.getPreference(KEY_LATITUDE)?.toDoubleOrNull() ?: return null
        val longitude = platform.getPreference(KEY_LONGITUDE)?.toDoubleOrNull() ?: return null
        val elevation = platform.getPreference(KEY_ELEVATION)?.toDoubleOrNull() ?: 0.0
        val site = StarMapObserverSite(latitude, longitude, elevation)
        if (!site.valid) return null
        return SavedObserverSite(
            site = site,
            origin = platform.getPreference(KEY_ORIGIN)?.takeIf(String::isNotBlank) ?: "saved"
        )
    }

    override fun saveSite(site: StarMapObserverSite, origin: String) {
        if (!site.valid) return
        platform.putPreference(KEY_LATITUDE, site.latitudeDeg.toString())
        platform.putPreference(KEY_LONGITUDE, site.longitudeDeg.toString())
        platform.putPreference(KEY_ELEVATION, site.elevationMeters.toString())
        platform.putPreference(KEY_ORIGIN, origin)
    }

    private companion object {
        const val KEY_LATITUDE = "star_map_client_site_latitude"
        const val KEY_LONGITUDE = "star_map_client_site_longitude"
        const val KEY_ELEVATION = "star_map_client_site_elevation"
        const val KEY_ORIGIN = "star_map_client_site_origin"
    }
}

/**
 * Shared observer-location dialog. Native and remote callers bind their own
 * location service and mount-site actions. Unsupported capabilities are stated
 * explicitly in the dialog instead of appearing as silent no-ops.
 */
@Composable
fun ObserverSiteDialog(
    initial: StarMapObserverSite?,
    platform: ObserverSitePlatform,
    onDismiss: () -> Unit,
    mountSite: StarMapObserverSite? = null,
    showMountControls: Boolean = false,
    canReadMountSite: Boolean = false,
    canWriteMountSite: Boolean = false,
    mountBusy: Boolean = false,
    onReadMountSite: (() -> Unit)? = null,
    onWriteMountSite: ((StarMapObserverSite) -> Unit)? = null,
    horizonSummary: String? = null,
    horizonActionLabel: String? = null,
    onOpenHorizonProfile: (() -> Unit)? = null
) {
    var manual by rememberSaveable { mutableStateOf(false) }
    var latitude by rememberSaveable { mutableStateOf(initial?.latitudeDeg?.toString().orEmpty()) }
    var longitude by rememberSaveable { mutableStateOf(initial?.longitudeDeg?.toString().orEmpty()) }
    var phoneBusy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val lat = latitude.toDoubleOrNull()
    val lon = longitude.toDoubleOrNull()
    val valid = lat != null && lon != null && lat.isFinite() && lon.isFinite() &&
        lat in -90.0..90.0 && lon in -180.0..180.0
    val phoneUnavailable = stringResource(Res.string.star_site_phone_unavailable)
    val locationFailed = stringResource(Res.string.star_site_location_failed)
    val mountSent = stringResource(Res.string.star_site_mount_sent)
    val currentMountSite = mountSite
    val readMountSiteAction = onReadMountSite
    val writeMountSiteAction = onWriteMountSite

    fun locatePhone() {
        if (!platform.supportsPhoneLocation) {
            error = phoneUnavailable
            return
        }
        phoneBusy = true
        error = null
        status = null
        platform.requestPhoneLocation { site, message ->
            phoneBusy = false
            if (site != null && site.valid) {
                platform.saveSite(site, "gps")
                onDismiss()
            } else {
                error = message ?: locationFailed
            }
        }
    }

    fun currentDraftSite(): StarMapObserverSite? {
        val latitudeValue = lat ?: return null
        val longitudeValue = lon ?: return null
        val site = StarMapObserverSite(latitudeValue, longitudeValue)
        return site.takeIf { it.valid }
    }

    AlertDialog(
        onDismissRequest = { if (!phoneBusy) onDismiss() },
        title = { Text(stringResource(Res.string.wf_observer_site)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ObservatoryPrimaryButton(
                    enabled = platform.supportsPhoneLocation && !phoneBusy && !mountBusy,
                    onClick = { locatePhone() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (phoneBusy) Res.string.wf_observer_locating else Res.string.wf_observer_phone
                        )
                    )
                }
                if (!platform.supportsPhoneLocation) {
                    Text(
                        phoneUnavailable,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { manual = !manual },
                    enabled = !phoneBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(Res.string.wf_observer_manual))
                }
                if (manual) {
                    OutlinedTextField(
                        value = latitude,
                        onValueChange = { latitude = it },
                        modifier = Modifier.fillMaxWidth().testTag("observer-latitude"),
                        label = { Text(stringResource(Res.string.wf_observer_latitude)) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = longitude,
                        onValueChange = { longitude = it },
                        modifier = Modifier.fillMaxWidth().testTag("observer-longitude"),
                        label = { Text(stringResource(Res.string.wf_observer_longitude)) },
                        singleLine = true
                    )
                }
                if (showMountControls) {
                    HorizontalDivider()
                    Text(
                        stringResource(Res.string.star_site_mount_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    val mount = currentMountSite
                    if (mount != null && mount.valid) {
                        Text(
                            "${formatDecimal(mount.latitudeDeg, 4)}°, " +
                                "${formatDecimal(mount.longitudeDeg, 4)}°",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            stringResource(Res.string.star_site_mount_unknown),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (canReadMountSite && readMountSiteAction != null) {
                        TextButton(
                            enabled = !mountBusy && !phoneBusy,
                            onClick = {
                                error = null
                                status = null
                                readMountSiteAction?.invoke()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(Res.string.observatory_mount_read_site))
                        }
                    }
                    if (mount != null && mount.valid) {
                        TextButton(
                            enabled = !mountBusy && !phoneBusy,
                            onClick = {
                                latitude = mount.latitudeDeg.toString()
                                longitude = mount.longitudeDeg.toString()
                                manual = true
                                error = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(Res.string.star_site_use_mount))
                        }
                    }
                    if (canWriteMountSite && writeMountSiteAction != null) {
                        ObservatorySecondaryButton(
                            enabled = valid && !mountBusy && !phoneBusy,
                            onClick = {
                            val site = currentDraftSite() ?: return@ObservatorySecondaryButton
                                writeMountSiteAction?.invoke(site)
                                status = mountSent
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(Res.string.mount_write_site))
                        }
                    }
                    if (!canReadMountSite && !canWriteMountSite) {
                        Text(
                            stringResource(Res.string.star_site_mount_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                status?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                val summary = horizonSummary?.takeIf(String::isNotBlank)
                val actionLabel = horizonActionLabel?.takeIf(String::isNotBlank)
                val openHorizonProfile = onOpenHorizonProfile
                if (summary != null || (actionLabel != null && openHorizonProfile != null)) {
                    HorizontalDivider()
                    summary?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (actionLabel != null && openHorizonProfile != null) {
                        TextButton(
                            enabled = !phoneBusy && !mountBusy,
                            onClick = {
                                onDismiss()
                                openHorizonProfile()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(actionLabel)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (manual) {
                TextButton(
                    enabled = valid && !phoneBusy,
                    onClick = {
                        val site = currentDraftSite() ?: return@TextButton
                        platform.saveSite(site, "manual")
                        onDismiss()
                    }
                ) {
                    Text(stringResource(Res.string.wf_observer_use))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !phoneBusy) {
                Text(stringResource(Res.string.cancel))
            }
        }
    )
}
