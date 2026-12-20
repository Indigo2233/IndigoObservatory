@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.ui.screens

@JsFun("() => Date.now()")
private external fun starMapJsNow(): Double

@JsFun(
    "(epoch) => { const d = new Date(Number(epoch)); " +
        "if (!isFinite(d.getTime())) return ''; " +
        "const pad = (value, width) => String(value).padStart(width, '0'); " +
        "return pad(d.getFullYear(), 4) + '-' + pad(d.getMonth() + 1, 2) + '-' + " +
        "pad(d.getDate(), 2) + ' ' + pad(d.getHours(), 2) + ':' + pad(d.getMinutes(), 2); }"
)
private external fun starMapJsFormatTime(epoch: Double): String

@JsFun(
    "(year, month, day, hour, minute) => new Date(year, month - 1, day, hour, minute, 0, 0).getTime()"
)
private external fun starMapJsLocalTimeMillis(
    year: Int,
    month: Int,
    day: Int,
    hour: Int,
    minute: Int
): Double

actual fun formatStarMapTime(epochMillis: Long): String =
    starMapJsFormatTime(epochMillis.toDouble())

actual fun parseStarMapTime(text: String): Long? {
    val trimmed = text.trim()
    val match = STAR_MAP_TIME_PATTERN.matchEntire(trimmed) ?: return null
    val values = match.groupValues.drop(1).mapNotNull(String::toIntOrNull)
    if (values.size != 5) return null
    val millis = starMapJsLocalTimeMillis(
        year = values[0],
        month = values[1],
        day = values[2],
        hour = values[3],
        minute = values[4]
    )
    if (!millis.isFinite()) return null
    if (starMapJsFormatTime(millis) != trimmed) return null
    return millis.toLong()
}

private val STAR_MAP_TIME_PATTERN = Regex("""^(\d{4})-(\d{2})-(\d{2}) (\d{2}):(\d{2})$""")

private const val STAR_MAP_STORAGE_KEY = "indigo-observatory.star-map.preferences.v1"

@JsFun(
    "(key) => { try { const storage = globalThis.localStorage; " +
        "return storage ? (storage.getItem(key) || '') : ''; } catch (_) { return ''; } }"
)
private external fun readStarMapLocalStorage(key: String): String

@JsFun(
    "(key, value) => { try { const storage = globalThis.localStorage; " +
        "if (storage) storage.setItem(key, value); } catch (_) { } }"
)
private external fun writeStarMapLocalStorage(key: String, value: String)

@JsFun(
    "(key) => { try { const storage = globalThis.localStorage; " +
        "if (storage) storage.removeItem(key); } catch (_) { } }"
)
private external fun removeStarMapLocalStorage(key: String)

private class LocalStorageStarMapPreferenceStorage : StarMapPreferenceStorage {
    override fun read(): String? =
        readStarMapLocalStorage(STAR_MAP_STORAGE_KEY).takeIf { it.isNotEmpty() }

    override fun write(value: String?) {
        if (value == null) removeStarMapLocalStorage(STAR_MAP_STORAGE_KEY)
        else writeStarMapLocalStorage(STAR_MAP_STORAGE_KEY, value)
    }
}

private class WasmStarMapPlatform : StarMapPlatform {
    private val preferences = StarMapPreferenceStore(LocalStorageStarMapPreferenceStorage())

    override val supportsOrientationSensor: Boolean = false
    override val supportsOnlineSurvey: Boolean = false
    override val supportsImageryCache: Boolean = false

    override fun nowEpochMillis(): Long = starMapJsNow().toLong()

    override fun getPreference(key: String): String? = preferences.get(key)

    override fun putPreference(key: String, value: String?) {
        preferences.put(key, value)
    }

}

actual fun createStarMapPlatform(): StarMapPlatform = WasmStarMapPlatform()
