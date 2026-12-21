package com.indigo.mobileobservatory.horizon

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Process-wide reactive holder for horizon profiles.
 */
object HorizonProfileStore {
    fun repository(context: Context): HorizonProfileRepository =
        HorizonProfileRepository.shared(context)

    fun profiles(context: Context): StateFlow<List<HorizonProfile>> =
        HorizonProfileRepository.shared(context).profiles

    fun activeProfile(context: Context): StateFlow<HorizonProfile?> =
        HorizonProfileRepository.shared(context).activeProfile
}

/**
 * Durable repository for site horizon profiles stored under `filesDir/horizons` with the active
 * profile ID tracked in `SharedPreferences("mobile_observatory")`.
 */
class HorizonProfileRepository internal constructor(
    private val directory: File,
    private val readActiveId: () -> String?,
    private val writeActiveId: (String?) -> Unit,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {
    constructor(context: Context) : this(
        directory = File(context.applicationContext.filesDir, HORIZONS_DIR),
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    constructor(directory: File, prefs: SharedPreferences) : this(
        directory = directory,
        readActiveId = { prefs.getString(KEY_ACTIVE_PROFILE_ID, null)?.takeIf { it.isNotBlank() } },
        writeActiveId = { id ->
            prefs.edit().apply {
                if (id.isNullOrBlank()) remove(KEY_ACTIVE_PROFILE_ID)
                else putString(KEY_ACTIVE_PROFILE_ID, id)
            }.apply()
        }
    )

    private val lock = Any()
    private val _profiles = MutableStateFlow<List<HorizonProfile>>(emptyList())
    val profiles: StateFlow<List<HorizonProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<HorizonProfile?>(null)
    val activeProfile: StateFlow<HorizonProfile?> = _activeProfile.asStateFlow()

    init {
        synchronized(lock) {
            refreshLocked()
        }
    }

    fun listProfiles(): List<HorizonProfile> = synchronized(lock) {
        refreshLocked()
        _profiles.value
    }

    fun activeProfile(): HorizonProfile? = synchronized(lock) {
        refreshLocked()
        _activeProfile.value
    }

    fun activeProfileId(): String? = synchronized(lock) {
        readActiveId()?.takeIf { it.isNotBlank() }
    }

    fun saveProfile(profile: HorizonProfile, activate: Boolean = true): HorizonProfile = synchronized(lock) {
        val trimmedName = profile.name.trim()
        require(trimmedName.isNotEmpty()) { "Horizon profile name cannot be empty" }
        validatePoints(profile.points)
        val existingById = loadAllLocked()
        val id = profile.id.trim().ifEmpty { UUID.randomUUID().toString() }
        val existing = existingById[id]?.second
        val now = clockMillis()
        val created = when {
            existing != null && existing.createdAtMillis > 0L -> existing.createdAtMillis
            profile.createdAtMillis > 0L -> profile.createdAtMillis
            else -> now
        }
        val normalized = profile.copy(
            id = id,
            name = trimmedName,
            createdAtMillis = created,
            updatedAtMillis = now
        )
        Files.createDirectories(directory.toPath())
        val destination = existingById[id]?.first ?: profileFileFor(id)
        writeAtomic(destination, encodeProfile(normalized).toString(2))
        if (activate) {
            writeActiveId(id)
        }
        refreshLocked()
        normalized
    }

    fun setActiveProfile(id: String?): HorizonProfile? = synchronized(lock) {
        val trimmed = id?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmed == null) {
            writeActiveId(null)
            refreshLocked()
            return null
        }
        val loaded = loadAllLocked()
        val found = loaded[trimmed]?.second ?: return null
        writeActiveId(found.id)
        refreshLocked()
        found
    }

    fun renameProfile(id: String, newName: String): HorizonProfile? = synchronized(lock) {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "Horizon profile name cannot be empty" }
        val loaded = loadAllLocked()
        val entry = loaded[id] ?: return null
        val updated = entry.second.copy(
            name = trimmed,
            updatedAtMillis = clockMillis()
        )
        writeAtomic(entry.first, encodeProfile(updated).toString(2))
        refreshLocked()
        updated
    }

    fun deleteProfile(id: String) = synchronized(lock) {
        val loaded = loadAllLocked()
        loaded[id]?.first?.delete()
        val direct = profileFileFor(id)
        if (direct.exists()) direct.delete()
        if (readActiveId() == id) {
            writeActiveId(null)
        }
        refreshLocked()
    }

    fun importHrz(
        text: String,
        fallbackName: String,
        latitudeDeg: Double? = null,
        longitudeDeg: Double? = null,
        activate: Boolean = true
    ): Pair<HorizonProfile, List<String>> {
        val parsed = HorizonDomainBridge.parseHrz(text)
        require(parsed.points.isNotEmpty()) { "Imported horizon file contains no valid points" }
        val resolvedName = parsed.nameHint?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackName.trim().ifEmpty { DEFAULT_IMPORT_NAME }
        val now = clockMillis()
        val saved = saveProfile(
            HorizonProfile(
                id = UUID.randomUUID().toString(),
                name = resolvedName,
                points = parsed.points,
                source = HorizonSource.IMPORTED_HRZ,
                latitudeDeg = latitudeDeg,
                longitudeDeg = longitudeDeg,
                createdAtMillis = now,
                updatedAtMillis = now,
                // Legacy and third-party HRZ files have no marker and retain the original
                // assumption that their azimuth reference is true north.
                northCalibrated = parsed.northCalibrated ?: true
            ),
            activate = activate
        )
        return saved to parsed.warnings
    }

    fun exportHrz(profile: HorizonProfile): String = HorizonDomainBridge.formatHrz(profile)

    fun updatePoints(
        id: String,
        points: List<HorizonPoint>,
        northCalibrated: Boolean? = null
    ): HorizonProfile? = synchronized(lock) {
        validatePoints(points)
        val loaded = loadAllLocked()
        val entry = loaded[id] ?: return null
        val updated = entry.second.copy(
            points = points,
            northCalibrated = northCalibrated ?: entry.second.northCalibrated,
            updatedAtMillis = clockMillis()
        )
        writeAtomic(entry.first, encodeProfile(updated).toString(2))
        refreshLocked()
        updated
    }

    private fun refreshLocked() {
        val loaded = loadAllLocked()
        val sorted = loaded.values
            .map { it.second }
            .sortedWith(
                compareByDescending<HorizonProfile> { it.updatedAtMillis }
                    .thenBy { it.name.lowercase() }
                    .thenBy { it.id }
            )
        _profiles.value = sorted
        val activeId = readActiveId()?.takeIf { it.isNotBlank() }
        _activeProfile.value = activeId?.let { loaded[it]?.second }
    }

    private fun loadAllLocked(): Map<String, Pair<File, HorizonProfile>> {
        if (!directory.isDirectory) return emptyMap()
        val files = directory.listFiles { file ->
            file.isFile && file.extension.equals("json", ignoreCase = true) && !file.name.startsWith(".")
        } ?: return emptyMap()
        val map = LinkedHashMap<String, Pair<File, HorizonProfile>>()
        for (file in files) {
            val parsed = runCatching { decodeProfile(JSONObject(file.readText(Charsets.UTF_8))) }.getOrNull()
                ?: continue
            map[parsed.id] = file to parsed
        }
        return map
    }

    private fun profileFileFor(id: String): File {
        val stem = if (SAFE_ID_REGEX.matches(id) && id != "." && id != "..") {
            id
        } else {
            "p-" + sha256Hex(id).take(32)
        }
        return File(directory, "$stem.json")
    }

    private fun validatePoints(points: List<HorizonPoint>) {
        require(points.isNotEmpty()) { "Horizon profile must contain at least one point" }
        require(points.all { it.azimuthDeg.isFinite() && it.altitudeDeg.isFinite() }) {
            "Horizon profile points must be finite"
        }
    }

    private fun encodeProfile(profile: HorizonProfile): JSONObject {
        val points = JSONArray().also { array ->
            profile.points.forEach { point ->
                array.put(
                    JSONObject()
                        .put("azimuthDeg", point.azimuthDeg)
                        .put("altitudeDeg", point.altitudeDeg)
                )
            }
        }
        return JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("id", profile.id)
            .put("name", profile.name)
            .put("source", profile.source.wireValue)
            .put("createdAtMillis", profile.createdAtMillis)
            .put("updatedAtMillis", profile.updatedAtMillis)
            .put("northCalibrated", profile.northCalibrated)
            .put("points", points)
            .apply {
                profile.latitudeDeg?.takeIf(Double::isFinite)?.let { put("latitudeDeg", it) }
                profile.longitudeDeg?.takeIf(Double::isFinite)?.let { put("longitudeDeg", it) }
            }
    }

    private fun decodeProfile(json: JSONObject): HorizonProfile? {
        val id = (json.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val name = (json.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val pointsArray = json.optJSONArray("points") ?: return null
        if (pointsArray.length() == 0) return null
        val points = ArrayList<HorizonPoint>(pointsArray.length())
        for (index in 0 until pointsArray.length()) {
            val item = pointsArray.optJSONObject(index) ?: return null
            val az = (item.opt("azimuthDeg") as? Number)?.toDouble() ?: return null
            val alt = (item.opt("altitudeDeg") as? Number)?.toDouble() ?: return null
            if (!az.isFinite() || !alt.isFinite()) return null
            points += HorizonPoint(az, alt)
        }
        val source = HorizonSource.fromWire(json.opt("source") as? String)
        val lat = (json.opt("latitudeDeg") as? Number)?.toDouble()?.takeIf(Double::isFinite)
        val lon = (json.opt("longitudeDeg") as? Number)?.toDouble()?.takeIf(Double::isFinite)
        val created = (json.opt("createdAtMillis") as? Number)?.toLong() ?: 0L
        val updated = (json.opt("updatedAtMillis") as? Number)?.toLong() ?: created
        val northCalibrated = json.optBoolean("northCalibrated", false)
        return HorizonProfile(
            id = id,
            name = name,
            points = points,
            source = source,
            latitudeDeg = lat,
            longitudeDeg = lon,
            createdAtMillis = created,
            updatedAtMillis = updated,
            northCalibrated = northCalibrated
        )
    }

    private fun writeAtomic(target: File, content: String) {
        val parent = requireNotNull(target.parentFile)
        Files.createDirectories(parent.toPath())
        val temporary = Files.createTempFile(parent.toPath(), ".horizon-", ".tmp")
        try {
            temporary.toFile().writeText(content, Charsets.UTF_8)
            try {
                Files.move(
                    temporary,
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    companion object {
        const val HORIZONS_DIR = "horizons"
        const val PREFS_NAME = "mobile_observatory"
        const val KEY_ACTIVE_PROFILE_ID = "active_horizon_profile_id"
        private const val SCHEMA_VERSION = 1
        private const val DEFAULT_IMPORT_NAME = "Imported horizon"
        private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,80}$")

        @Volatile
        private var instance: HorizonProfileRepository? = null

        fun shared(context: Context): HorizonProfileRepository {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: HorizonProfileRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
