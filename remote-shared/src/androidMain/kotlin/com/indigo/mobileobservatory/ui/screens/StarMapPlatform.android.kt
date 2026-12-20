package com.indigo.mobileobservatory.ui.screens

import android.content.Context
import com.indigo.mobileobservatory.remote.shared.AndroidRemotePlatformRuntime
import com.indigo.mobileobservatory.starmap.HipsTileCache
import com.indigo.mobileobservatory.starmap.HttpHipsTileFetcher
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

private val STAR_MAP_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

actual fun formatStarMapTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()
        .format(STAR_MAP_TIME_FORMATTER)

actual fun parseStarMapTime(text: String): Long? = try {
    LocalDateTime.parse(text.trim(), STAR_MAP_TIME_FORMATTER)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()
} catch (_: DateTimeParseException) {
    null
}

internal object AndroidStarMapRuntime {
    @Volatile
    private var cachedContext: Context? = null

    @Volatile
    private var cachedTileCache: HipsTileCache? = null

    @Synchronized
    fun tileCache(context: Context): HipsTileCache {
        val appContext = context.applicationContext
        val existing = cachedTileCache
        if (existing != null && cachedContext === appContext) return existing
        val clientCacheRoot = File(
            appContext.filesDir,
            "${HipsTileCache.CACHE_DIR_NAME}-client"
        ).apply { mkdirs() }
        return HipsTileCache(
            cacheRoot = clientCacheRoot,
            fetcher = HttpHipsTileFetcher(),
            isOnline = { HipsTileCache.isNetworkAvailable(appContext) }
        ).also {
            cachedContext = appContext
            cachedTileCache = it
        }
    }
}

private class AndroidStarMapPlatform(private val context: Context?) : StarMapPlatform {
    private val prefs = context?.getSharedPreferences(
        "remote_star_map_client",
        Context.MODE_PRIVATE
    )

    override val supportsOrientationSensor: Boolean = false

    override val supportsOnlineSurvey: Boolean
        get() = context != null

    override val supportsImageryCache: Boolean
        get() = context != null

    override fun nowEpochMillis(): Long = System.currentTimeMillis()

    override fun getPreference(key: String): String? = prefs?.getString(key, null)

    override fun putPreference(key: String, value: String?) {
        val editor = prefs?.edit() ?: return
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }

    override fun initialOnlineSurveyEnabled(): Boolean =
        supportsOnlineSurvey && prefs?.getBoolean(HipsTileCache.PREFS_ONLINE_DSS, false) == true

    override fun setOnlineSurveyEnabled(enabled: Boolean) {
        if (!supportsOnlineSurvey) return
        prefs?.edit()?.putBoolean(HipsTileCache.PREFS_ONLINE_DSS, enabled)?.apply()
    }

    override fun imageryCacheBytes(): Long {
        val appContext = context ?: return 0L
        return AndroidStarMapRuntime.tileCache(appContext).cacheSizeBytes()
    }

    override fun clearImageryCache() {
        val appContext = context ?: return
        AndroidStarMapRuntime.tileCache(appContext).clearCache()
    }

    override fun startOrientationFollow(
        latitudeDeg: Double?,
        longitudeDeg: Double?,
        onSample: (StarMapOrientationSample) -> Unit
    ): Boolean = false

    override fun stopOrientationFollow() = Unit
}

fun createAndroidStarMapPlatform(context: Context?): StarMapPlatform =
    AndroidStarMapPlatform(context?.applicationContext)

actual fun createStarMapPlatform(): StarMapPlatform =
    createAndroidStarMapPlatform(AndroidRemotePlatformRuntime.contextOrNull())
