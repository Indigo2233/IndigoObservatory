package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.stacking.FitsDraftCommit
import com.indigo.mobileobservatory.stacking.FitsDraftMember
import com.indigo.mobileobservatory.stacking.FitsDraftResult
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.json.JSONObject

/** The coordinator's existing generation guard and source preflight also apply to review drafts. */
internal interface ReviewDrafts {
    suspend fun prepare(members: List<FitsDraftMember>, current: () -> Boolean): FitsDraftResult
    suspend fun confirm(token: String, members: List<FitsDraftMember>, replace: Boolean,
                        commit: FitsDraftCommit, current: () -> Boolean): FitsDraftResult
    fun cancel(token: String)
}

/** One page-owned review. No background producer: the client requests each successive
 * item after showing progress. Disconnect or cancellation never starts the next frame. */
internal class StarReviewSession(
    val owner: Long,
    val index: StarReviewIndex,
    private val notes: StarReviewNotes,
    private val drafts: ReviewDrafts,
    private var marksVersion: Long = notes.change.version,
    private val checkPageMembers: Boolean = false,
    private val sourceCurrent: () -> Boolean
) {
    val key = UUID.randomUUID().toString()
    private class Batch(val queue: List<StarReviewMember>, ticket: String?) {
        val token = ticket ?: UUID.randomUUID().toString()
        val legacy = ticket == null
        var cursor = 0
        @Volatile var job: Job? = null
    }

    // The service serializes page, begin, next and edits. A stop may overtake any of them.
    // Hold at most one unused ticket, scoped to this group, without a cancelled-ID history.
    private var batchTicket: String? = null
    @Volatile private var batch: Batch? = null
    // The UI can dismiss exactly one proposal. Never expose the coordinator's
    // actual draft token or let an old dismissal clear a later confirmation.
    private class Proposal(val token: String, val id: String = UUID.randomUUID().toString())
    @Volatile private var pending: Proposal? = null
    @Volatile private var closed = false
    private var expiry: Job? = null
    private var touchedAt = 0L
    private var clock = { System.nanoTime() / 1_000_000L }
    fun current() = !closed && sourceCurrent()

    /** A single sleeping job per remote group. Local workspaces own their
     * lifetime directly. No polling of the filesystem or the controller. */
    @Synchronized fun expireWhenIdle(scope: CoroutineScope, now: () -> Long = clock, release: () -> Unit) {
        if (closed || owner == StarInspectionService.LOCAL) return
        check(expiry == null)
        clock = now
        touchedAt = clock()
        expiry = scope.launch {
            val idleMs = 15 * 60_000L
            while (true) {
                val remaining = synchronized(this@StarReviewSession) {
                    if (closed) return@launch
                    (idleMs - (clock() - touchedAt)).also { if (it <= 0) closed = true }
                }
                if (remaining <= 0) {
                    release()
                    return@launch
                }
                delay(remaining)
            }
        }
    }

    @Synchronized private fun touch() {
        if (closed) throw NoSuchElementException()
        if (expiry != null) touchedAt = clock()
    }

    fun stop(token: String) {
        val job = synchronized(this) {
            if (batchTicket == token) batchTicket = null
            val active = batch?.takeIf { it.token == token } ?: return
            batch = null
            active.job
        }
        job?.cancel()
    }

    // Page and submit already run under this service's mutex on IO. Never read
    // marks from the stack coordinator's guarded commit or on a cache hit.
    private fun refreshMarks() {
        val change = notes.change
        if (marksVersion == change.version) return
        val ids = notes.changesSince(marksVersion)?.mapTo(HashSet()) { it.id }
        var changed = false
        for (member in index.members) {
            if (ids != null && member.markId !in ids) continue
            val excluded = notes.isExcluded(member.markId)
            if (excluded != member.excluded) {
                member.markExcluded(excluded)
                changed = true
            }
        }
        marksVersion = change.version
        if (changed) {
            forgetPending()
            index.changed()
        }
    }

    /** Keep the original ID and revision. A replacement is never silently adopted
     * as the approved frame, even when it reuses the name and capture number. */
    private fun invalidateSources(members: List<StarReviewMember>): JSONObject? {
        if (members.isEmpty()) return null
        for (member in members) member.missing()
        forgetPending()
        index.changed()
        return members.first().draftIssue("source_changed")
    }

    private fun page(request: JSONObject): JSONObject {
        // A refresh after cancellation also settles a lost or reordered stop. A
        // previous batch's cleanup cannot release a replacement with a new token.
        if (request.has("stopBatch")) stop(request.getString("stopBatch"))
        refreshMarks()
        fun read() = index.page(request.getJSONObject("query"), request.getInt("offset"),
            if (request.has("anchor")) request.getString("anchor") else null,
            if (request.has("viewing")) request.getLong("viewing") else null)
        var result = read()
        // A directory timestamp does not detect an in-place rewrite. Recheck just
        // the requested page of a recording, never all 8192 members per viewer step.
        if (checkPageMembers) {
            val rows = result.getJSONArray("frames")
            val invalid = (0 until rows.length()).mapNotNull { i ->
                index.byId.getValue(rows.getJSONObject(i).getString("id")).takeIf { it.available && !it.valid() }
            }
            if (invalidateSources(invalid) != null) result = read()
        }
        val ticket = synchronized(this) {
            check(!closed)
            batchTicket ?: UUID.randomUUID().toString().also { batchTicket = it }
        }
        return result.put("batchTicket", ticket)
    }

    private fun forgetPending(id: String? = null) {
        val previous = synchronized(this) {
            val item = pending ?: return
            if (id != null && item.id != id) return
            pending = null
            item
        }
        drafts.cancel(previous.token)
    }

    fun cancelReplacement(id: String) {
        forgetPending(id)
    }

    fun close() {
        synchronized(this) {
            closed = true
            batchTicket = null
            expiry?.cancel()
            expiry = null
        }
        batch?.let { stop(it.token) }
        forgetPending()
    }

    fun inspect(id: String): InspectionFile {
        touch()
        val member = index.byId.getValue(id)
        if (!current() || !member.available) throw NoSuchElementException()
        return InspectionFile(requireNotNull(member.file), cropped = member.cropped, focusScan = member.focusScan,
            summary = member.savedSummary(), stamp = member.stamp, expectedRevision = requireNotNull(member.revision),
            sourceCurrent = { current() && member.available })
    }

    /** Only the top-level, full-frame quick statistics are compatible with
     * batch review. A precise report's nested PSF never enters this index,
     * the acquisition manifest or the autofocus history. */
    fun recordInspection(id: String, file: InspectionFile, result: JSONObject, allowed: () -> Boolean): Boolean {
        val member = index.byId[id] ?: return false
        val status = when (result.optString("status")) {
            "valid" -> "valid"
            "few_stars" -> "few"
            else -> return false
        }
        if (batch != null || !member.light || member.status !in setOf("unmeasured", "failed", "timeout") ||
            member.file != file.file || member.revision != file.revision ||
            result.optInt("version") != StarQualityReader.VERSION || result.optString("scope") != "full_frame" ||
            result.optString("method") !in setOf("mono", "bayer_bilinear") ||
            inspectionSummary(status, result.finite("hfr"), result.optInt("validStars", -1), null) == null) return false
        fun live() = allowed() && !closed && batch == null && file.matches()
        if (!live()) return false
        notes.storeInspection(member.cacheId, result, ::live)
        if (!live()) return false
        member.update(result)
        index.changed(fromInspection = true)
        return true
    }

    private fun begin(request: JSONObject): JSONObject {
        val query = request.getJSONObject("query")
        require(!query.optBoolean("keptOnly"))
        val ticket = if (request.has("batchTicket")) request.getString("batchTicket") else null
        // Old clients have no ticket until they receive the begin reply. Keep
        // their retry behaviour without letting it displace a ticketed batch.
        if (ticket == null) batch?.takeIf { it.legacy }?.let { stop(it.token) }
        fun available() = !closed && batch == null && (ticket == null || ticket == batchTicket)
        // A delayed begin must not evict the active viewer's saved order.
        synchronized(this) { require(available()) }
        val entries = index.select(query).getJSONArray("ids").strings().map(index.byId::getValue)
            .filter { it.status == "unmeasured" && it.available && it.light }
        val work = Batch(entries, ticket)
        synchronized(this) {
            // Selection can take time. Check the ticket at publication, after a
            // concurrent stop has had a chance to revoke it without blocking.
            require(available())
            batchTicket = null
            batch = work.takeIf { entries.isNotEmpty() }
        }
        forgetPending()
        return JSONObject().put("batch", work.token).put("total", entries.size)
    }

    private suspend fun next(request: JSONObject, allowed: () -> Boolean): JSONObject {
        val active = requireNotNull(batch)
        require(active.token == request.getString("batch") && active.cursor == request.getInt("index"))
        val member = active.queue[active.cursor]
        val job = currentCoroutineContext().job
        active.job = job
        fun live() = batch === active && job.isActive && allowed() && current()
        try {
            if (!live()) throw CancellationException("Review no longer active")
            val result = if (!member.valid()) null else try {
                StarQualityReader.measure(requireNotNull(member.file), requireNotNull(member.revision),
                    details = false, background = true)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            if (!live()) throw CancellationException("Review no longer active")
            when {
                !member.valid() -> member.missing()
                result == null -> member.measurementFailed()
                else -> {
                    member.update(result)
                    notes.store(member.cacheId, result, ::live)
                }
            }
            index.changed()
            active.cursor++
            if (active.cursor == active.queue.size) {
                batch = null
                notes.trim()
            }
            return JSONObject().put("done", active.cursor)
        } finally {
            active.job = null
        }
    }

    private suspend fun submit(request: JSONObject, allowed: () -> Boolean): JSONObject {
        fun status(name: String) = JSONObject().put("status", name)
        val query = request.getJSONObject("query")
        refreshMarks()
        val revision = request.getLong("revision")
        if (index.revision != revision || !query.getBoolean("keptOnly") || batch != null) return status("stale")
        val result = index.select(query)
        if (!result.getBoolean("canSubmit")) return status("stale")
        val kept = result.getJSONArray("keptIds").strings().map(index.byId::getValue)
        val job = currentCoroutineContext().job
        val invalid = kept.filter {
            if (!job.isActive || closed) return status("stale")
            !it.valid()
        }
        invalidateSources(invalid)?.let { return status("stale").put("issue", it) }
        if (kept.isEmpty() || kept.any { !it.light || it.excluded || notes.isExcluded(it.markId) })
            return status("stale")
        val markIds = index.members.mapTo(HashSet()) { it.markId }
        fun response(result: FitsDraftResult): JSONObject {
            // The file could have changed during preflight, staging or final verification.
            val changed = result.failures.mapNotNull { failure ->
                if (failure.reason == "source_changed")
                    failure.frameId?.let(index.byId::get)?.takeUnless { it.valid() }
                else null
            }
            invalidateSources(changed)?.let { return status("stale").put("issue", it) }
            if (result.status != "ready" && !notes.unchanged(marksVersion, markIds)) return status("stale")
            val issue = result.failures.firstNotNullOfOrNull { failure ->
                failure.frameId?.let { index.byId[it] }?.draftIssue(failure.reason)
            }
            return status(result.status).put("issue", issue)
        }
        val members = kept.map(StarReviewMember::forDraft)
        // The coordinator invokes current while holding its monitor. Do not do file I/O there.
        val valid = {
            job.isActive && !closed && index.revision == revision && notes.unchanged(marksVersion, markIds) && allowed()
        }
        if (!valid() || !current()) return status("stale")
        val replace = request.getBoolean("replace")
        val token = if (replace) {
            val proposal = pending ?: return status("stale")
            if (request.optString("proposal") != proposal.id) return status("stale")
            proposal.token
        } else {
            forgetPending()
            val staged = drafts.prepare(members, valid)
            val issued = staged.token ?: return response(staged)
            val proposal = Proposal(issued)
            pending = proposal
            if (!valid()) {
                forgetPending()
                return status("stale")
            }
            if (staged.status == "conflict") return status("conflict").put("proposal", proposal.id)
            issued
        }
        return try {
            if (!current()) return status("stale")
            val commit = FitsDraftCommit(::current) { install -> notes.publishIfUnchanged(marksVersion, markIds, install) }
            response(drafts.confirm(token, members, replace, commit, valid))
        } finally { forgetPending() }
    }

    suspend fun handle(request: JSONObject, allowed: () -> Boolean): JSONObject {
        if (!current() || request.getString("key") != key) throw NoSuchElementException()
        check(allowed())
        touch()
        // A legacy client cannot know a lost begin token. Returning to the list
        // ends that abandoned batch only. Ticketed clients must name their batch.
        if (request.getString("action") == "page") batch?.takeIf { it.legacy }?.let { stop(it.token) }
        val result = when (request.getString("action")) {
            "page" -> page(request)
            "mark" -> {
                val member = index.byId.getValue(request.getString("id"))
                val excluded = request.getBoolean("excluded")
                require(batch == null)
                if (member.available && !member.valid()) invalidateSources(listOf(member))
                forgetPending()
                val edit = notes.mark(member.markId, excluded) { !closed && allowed() && current() }
                // Do not advance past another service's unseen edit.
                if (edit.version == marksVersion + 1) marksVersion = edit.version
                member.markExcluded(excluded)
                index.changed()
                JSONObject().put("ok", true)
            }
            "begin" -> begin(request)
            "next" -> next(request, allowed)
            "submit" -> {
                // A matching confirmation is single-use even if the manifest
                // is stale before we reach the coordinator's confirm step.
                val confirmation = if (request.optBoolean("replace")) request.optString("proposal") else ""
                try { submit(request, allowed) }
                finally { if (confirmation.isNotEmpty()) forgetPending(confirmation) }
            }
            else -> throw IllegalArgumentException("unknown review action")
        }
        if (closed) throw NoSuchElementException()
        check(allowed())
        return result
    }
}
