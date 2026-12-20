package com.indigo.mobileobservatory.ui.screens

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.starmap.StarMapPhoneOrientation

/**
 * Wraps the shared Android platform service with the existing browse-only
 * orientation sensor. The adapter lives with the composition, so no Activity
 * reference is retained globally.
 */
@Composable
fun rememberAndroidStarMapPlatform(): StarMapPlatform {
    val appContext = LocalContext.current.applicationContext
    val adapter = remember(appContext) {
        AndroidStarMapPlatformAdapter(
            base = createAndroidStarMapPlatform(appContext),
            orientation = StarMapPhoneOrientation(appContext),
            mainHandler = Handler(Looper.getMainLooper())
        )
    }
    DisposableEffect(adapter) {
        onDispose { adapter.dispose() }
    }
    return adapter
}

/** Integration entry point: wrap a shared workspace with real Android star-map services. */
@Composable
fun ProvideAndroidStarMapPlatform(content: @Composable () -> Unit) {
    val platform = rememberAndroidStarMapPlatform()
    CompositionLocalProvider(LocalStarMapPlatform provides platform, content = content)
}

private class AndroidStarMapPlatformAdapter(
    private val base: StarMapPlatform,
    private val orientation: StarMapPhoneOrientation,
    private val mainHandler: Handler
) : StarMapPlatform by base {
    private var generation = 0L

    override val supportsOrientationSensor: Boolean
        get() = orientation.available

    override fun startOrientationFollow(
        latitudeDeg: Double?,
        longitudeDeg: Double?,
        onSample: (StarMapOrientationSample) -> Unit
    ): Boolean {
        if (!orientation.available) return false
        val site = if (latitudeDeg != null && longitudeDeg != null &&
            latitudeDeg.isFinite() && longitudeDeg.isFinite() &&
            latitudeDeg in -90.0..90.0 && longitudeDeg in -180.0..180.0
        ) {
            ObserverSite(latitudeDeg, longitudeDeg)
        } else {
            null
        }
        val token = ++generation
        val registered = orientation.start(site) { direction, utcMillis ->
            mainHandler.post {
                if (token != generation) return@post
                onSample(
                    StarMapOrientationSample(
                        azimuthDeg = direction.azimuthDeg,
                        altitudeDeg = direction.altitudeDeg,
                        utcMillis = utcMillis
                    )
                )
            }
        }
        if (!registered) generation++
        return registered
    }

    override fun stopOrientationFollow() {
        generation++
        orientation.stop()
    }

    fun dispose() {
        stopOrientationFollow()
    }
}
