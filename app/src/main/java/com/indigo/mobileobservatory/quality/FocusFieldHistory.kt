package com.indigo.mobileobservatory.quality

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Device-private recent reports. Access is by scan ID, never by a remotely supplied path.
 * The opt-in lasts only for this local session. Remote controllers have their own switches. */
internal class FocusFieldHistory(
    private val ui: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Main,
    private val directory: () -> File
) : FocusFieldSource {
    override val key = UUID.randomUUID().toString()
    private var active by mutableStateOf(false)
    override val recording get() = active
    override fun setRecording(enabled: Boolean) { active = enabled }
    private var generation by mutableLongStateOf(0L)
    override val revision get() = generation
    private val lock = Mutex()
    // For individual FITS, a small session cache avoids writing identifiers to portable originals.
    // Sequence exposures use the private acquisition manifest and survive restart.
    private val photos = LinkedHashMap<Pair<String, String>, String>()

    fun attach(file: File, scanId: String) {
        val revision = file.starRevision() ?: return
        synchronized(photos) {
            photos[file.absolutePath to revision] = scanId
            if (photos.size > 64) photos.remove(photos.keys.first())
        }
    }

    fun linkedScan(file: File, revision: String) = synchronized(photos) {
        if (photos.isEmpty()) null else photos[file.absolutePath to revision]
    }

    private val label = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private fun files() = directory().listFiles().orEmpty()
        .filter { it.extension == "json" && it.isFile && it.length() in 1L..262144L }
        .sortedByDescending { it.lastModified() }

    private fun read(file: File) = runCatching {
        JSONObject(file.readText()).takeIf { it.getString("scanId") == file.nameWithoutExtension }
    }.getOrNull()

    suspend fun publish(scan: FocusFieldSurvey) = withContext(Dispatchers.IO) {
        lock.withLock {
            val recent = files()
            val previous = JSONArray()
            recent.take(LIMIT).forEach { file -> read(file)?.let { prior ->
                // Repeatability uses only the fit summary of earlier scans.
                prior.remove("regions")
                previous.put(prior)
            } }
            val report = scan.report(previous).put("label", label.format(OffsetDateTime.now()))
            writeReviewRecord(File(directory(), scan.id + ".json"), report)
            recent.drop(LIMIT - 1).forEach { it.delete() }
        }
        withContext(ui) { generation++ }
    }

    override suspend fun scans(): List<FocusFieldScan> = withContext(Dispatchers.IO) {
        lock.withLock {
            files().take(LIMIT).mapNotNull { file ->
                val data = read(file) ?: return@mapNotNull null
                FocusFieldScan(data.getString("scanId"), data.optString("label"),
                    data.optString("filter").takeUnless { data.isNull("filter") },
                    data.optString("interruption").takeUnless { data.isNull("interruption") })
            }
        }
    }

    override suspend fun report(scanId: String): String? = withContext(Dispatchers.IO) {
        lock.withLock { files().firstOrNull { it.nameWithoutExtension == scanId }?.let(::read)?.toString() }
    }

    suspend fun response(query: Map<String, String>): JSONObject = when (query["action"]) {
        "focusList" -> JSONObject().put("scans", JSONArray(scans().map {
            JSONObject().put("id", it.id).put("label", it.label).put("filter", it.filter).put("reason", it.reason)
        }))
        "focusReport" -> JSONObject(report(query.getValue("id")) ?: throw NoSuchElementException()).apply {
            // The opaque optical identity is for local repeatability checks only.
            remove("signature")
        }
        else -> error("unknown request")
    }

    private companion object { const val LIMIT = 12 }
}
