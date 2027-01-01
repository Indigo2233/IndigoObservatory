package com.indigo.mobileobservatory.quality

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.indigo.mobileobservatory.media.MediaImageMemory
import com.indigo.mobileobservatory.media.MediaThumbnailLoader
import com.indigo.mobileobservatory.sequence.CompletedSequenceIndex
import com.indigo.mobileobservatory.sequence.SequenceFrameArchive
import com.indigo.mobileobservatory.sequence.sequenceMember
import com.indigo.mobileobservatory.stacking.FitsDraftCommit
import com.indigo.mobileobservatory.stacking.FitsDraftMember
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

/** The capture number is stable across review sorts and filters, including missing files. */
internal fun SequenceFrameArchive.requireReviewHistory(history: JSONObject) {
    require(history.getLong("revision") == revision && history.getInt("count") == frames.size)
    if (history.has("frame") || history.has("number")) {
        val number = history.getInt("number")
        require(number in 1..frames.size && frames[number - 1].frameId == history.getString("frame"))
    }
}

internal class StarReviewService(private val sources: InspectionSources, private val scope: CoroutineScope) {
    private val openings = InspectionOpenings("review", scope) { owner, key -> discard(owner, key) }
    fun cancelOpen(owner: Long, request: String) = openings.cancel(owner, request)

    private val app get() = sources.vm.getApplication<Application>()
    private val notes by lazy { StarReviewNotes(app.filesDir, app.cacheDir) }
    private val drafts = object : ReviewDrafts {
        override suspend fun prepare(members: List<FitsDraftMember>, current: () -> Boolean) =
            sources.vm.stacking.prepareFitsDraft(members, current)
        override suspend fun confirm(token: String, members: List<FitsDraftMember>, replace: Boolean,
            commit: FitsDraftCommit, current: () -> Boolean) =
            sources.vm.stacking.confirmFitsDraft(token, members, replace, commit, current)
        override fun cancel(token: String) { sources.vm.stacking.cancelFitsDraft(token) }
    }
    // Opening can inspect thousands of files. Serialize competing opens, but
    // leave the previous group usable until the replacement is ready.
    private val opening = Mutex()
    private val mutex = Mutex()
    private val thumbnails = java.util.concurrent.ConcurrentHashMap<Job, StarReviewSession>()

    private fun retire(session: StarReviewSession) {
        thumbnails.forEach { (job, owner) -> if (owner === session) job.cancel() }
        session.close()
    }

    private val group = java.util.concurrent.atomic.AtomicReference<StarReviewSession?>(null)

    fun discard(owner: Long?, key: String? = null, batch: String? = null) {
        if (key == null) openings.revoke(owner)
        val old = group.get() ?: return
        if (owner != null && old.owner != owner || key != null && old.key != key) return
        if (batch != null) old.stop(batch) else if (group.compareAndSet(old, null)) retire(old)
    }

    private fun active(owner: Long, key: String): StarReviewSession =
        group.get()?.takeIf { it.owner == owner && it.key == key } ?: throw NoSuchElementException()

    fun cancelReplacement(owner: Long, key: String, proposal: String) {
        group.get()?.takeIf { it.owner == owner && it.key == key }?.cancelReplacement(proposal)
    }

    data class Selection(val key: String, val id: String)

    fun openFile(owner: Long, selection: Selection): InspectionFile =
        active(owner, selection.key).inspect(selection.id)

    suspend fun recordInspection(owner: Long, selection: Selection, file: InspectionFile, result: JSONObject,
                                 allowed: () -> Boolean): Boolean = mutex.withLock {
        val session = group.get()?.takeIf { it.owner == owner && it.key == selection.key } ?: return@withLock false
        session.recordInspection(selection.id, file, result) { group.get() === session && allowed() }
    }

    suspend fun <R> thumbnail(
        owner: Long, query: Map<String, String>, allowed: () -> Boolean, consume: (Bitmap) -> R
    ): R = withContext(Dispatchers.IO) {
        val session = active(owner, query.getValue("group"))
        val job = currentCoroutineContext().job
        thumbnails[job] = session
        fun verify() {
            job.ensureActive()
            if (group.get() !== session || !allowed()) throw CancellationException("Review closed")
        }
        try {
            verify()
            session.inspect(query.getValue("id")).use { member ->
                verify()
                val image = requireNotNull(MediaThumbnailLoader.loadSquareThumbnail(app, member.file, 192)).asAndroidBitmap()
                try {
                    verify()
                    check(member.matches()) { "source_changed" }
                    consume(image)
                } catch (error: Throwable) {
                    if (!image.isRecycled) image.recycle()
                    throw error
                }
            }
        } finally {
            thumbnails.remove(job)
        }
    }

    private suspend fun resolve(owner: Long, request: JSONObject, checkActive: () -> Unit): StarReviewSession {
        // Include edits that race the initial per-member reads.
        val marksVersion = notes.change.version
        val run = request.optString("run")
        val entries: List<StarReviewMember>
        val current: () -> Boolean
        var checkPageMembers = false
        if (run.isNotBlank()) {
            require(CompletedSequenceIndex.isReviewGroupId(run) && !request.has("items"))
            val job = currentCoroutineContext().job
            val archive = sources.groups.resolve(run) { job.isActive } ?: throw NoSuchElementException()
            if (request.has("history")) archive.requireReviewHistory(request.getJSONObject("history"))
            current = sources.groups.reviewGuard(archive)
            admit(archive.frames.size)
            entries = archive.frames.mapIndexed { index, meta ->
                checkActive()
                val file = sequenceMember(archive.directory, meta.name)
                StarReviewMember.build(file, run, index + 1, meta, notes)
            }
        } else {
            require(!request.has("history"))
            val array = request.getJSONArray("items")
            require(array.length() in 1..256)
            val files = ArrayList<File>()
            val directories = mutableMapOf<File, String>()
            val expected = mutableMapOf<File, String>()
            repeat(array.length()) { i ->
                checkActive()
                val input = array.getJSONObject(i)
                val file = sources.saved(input.getString("id")) ?: throw NoSuchElementException()
                val stamp = file.lastModified()
                if (input.has("modified")) require(input.getLong("modified") == stamp)
                if (file.isDirectory) {
                    require(owner == StarInspectionService.LOCAL)
                    val version = requireNotNull(file.recordingRevision())
                    directories[file] = requireNotNull(file.recordingRevision(includeContents = false))
                    files.addAll(inspectionMembers(file))
                    check(file.recordingRevision() == version && file.lastModified() == stamp) { "source_changed" }
                } else {
                    if (input.has("contentRevision")) expected[file] = input.getString("contentRevision")
                    files.add(file)
                }
                require(files.size <= MAX_MEMBERS)
            }
            admit(files.size)
            val identities = HashSet<File>()
            entries = StarReviewMember.inCaptureOrder(files.mapIndexed { index, file ->
                checkActive()
                require(sources.available(file) && identities.add(file.canonicalFile))
                StarReviewMember.build(file, reviewId(file.canonicalFile.parent), index + 1, null, notes).also { member ->
                    expected[file]?.let { require(it == member.revision) { "source_changed" } }
                }
            })
            checkPageMembers = directories.isNotEmpty()
            current = { directories.all { (directory, identity) ->
                directory.recordingRevision(includeContents = false) == identity &&
                    sources.vm.getActiveRecordingFile()?.canonicalFile?.startsWith(directory.canonicalFile) != true
            } }
        }
        checkActive()
        check(current()) { "source_changed" }
        return StarReviewSession(owner, StarReviewIndex(entries), notes, drafts, marksVersion, checkPageMembers, current)
    }

    private fun admit(count: Int) {
        require(count in 1..MAX_MEMBERS)
        MediaImageMemory.check(8192L * count, 4096L * count)
    }

    suspend fun handle(request: JSONObject, owner: Long, allowed: () -> Boolean): JSONObject =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext().job
            fun checkActive() { job.ensureActive(); check(allowed()) }
            checkActive()
            when (val action = request.getString("action")) {
                "cancelReplacement" -> {
                    cancelReplacement(owner, request.getString("key"), request.getString("proposal"))
                    JSONObject().put("ok", true)
                }
                "stop", "close" -> {
                    val token = if (action == "stop") request.getString("batch") else null
                    discard(owner, request.getString("key"), token)
                    JSONObject().put("ok", true)
                }
                "open" -> opening.withLock {
                    val token = if (request.isNull("request")) null else request.getString("request")
                    openings.open(owner, token) {
                        val next = resolve(owner, request, ::checkActive)
                        var published = false
                        try {
                            mutex.withLock {
                                checkActive()
                                group.getAndSet(next)?.let(::retire)
                                published = true
                                next.expireWhenIdle(scope) { discard(owner, next.key) }
                                checkActive()
                                JSONObject().put("key", next.key)
                            }
                        } catch (e: Exception) {
                            if (published) discard(owner, next.key) else next.close()
                            throw e
                        }
                    }
                }
                else -> mutex.withLock {
                    val current = active(owner, request.getString("key"))
                    openings.claim(owner, current.key)
                    current.handle(request) { job.isActive && allowed() }
                }
            }
        }

    private companion object {
        const val MAX_MEMBERS = 8192
    }
}
