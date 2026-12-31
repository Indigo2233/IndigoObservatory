package com.indigo.mobileobservatory.stacking

import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Recheck source ownership after staging on IO, then atomically publish the
 * selection under the stack monitor. Only the first check may touch disk. */
internal class FitsDraftCommit(
    val sourceCurrent: () -> Boolean,
    val publish: (install: () -> Unit) -> Boolean
)

/** No images, masters or user callbacks are retained by an outstanding confirmation. */
internal data class FitsDraftWorkspace(
    val generation: Long,
    val occupied: Boolean,
    val target: StackTarget,
    val algorithm: DemosaicAlgorithm,
    val calibrationIds: Map<CalibrationType, String>
)

/** Coordinate preflight and a single guarded commit on the same monitor as the stack worker.
 * Reading headers and making the bounded source preview must not mutate the existing draft.
 * [workspace] returns null while a task, renderer, live stack or calibration owns the workspace.
 * [stage] only builds the ready-to-use source descriptor and preview, never a running task. */
internal class FitsDraftHandoff<T : Any>(
    private val monitor: Any,
    private val workspace: () -> FitsDraftWorkspace?,
    private val calibration: () -> CalibrationSelection,
    private val isBusy: (File) -> Boolean,
    private val stage: (FitsDraftManifest, DemosaicAlgorithm, CalibrationSelection, () -> Unit) -> T,
    private val install: (FitsDraftManifest, T) -> Unit,
    private val discard: (T) -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private class Pending(val manifest: FitsDraftManifest, val state: FitsDraftWorkspace, val issued: Long) {
        var claimed = false
        @Volatile var cancelled = false
    }

    private val pending = mutableMapOf<String, Pending>()
    private var epoch = 0L

    fun cancel(token: String): Boolean = synchronized(monitor) {
        val ticket = pending.remove(token) ?: return@synchronized false
        ticket.cancelled = true
        true
    }

    fun invalidate() = synchronized(monitor) {
        epoch++
        pending.values.forEach { it.cancelled = true }
        pending.clear()
    }

    suspend fun prepare(members: List<FitsDraftMember>, isCurrent: () -> Boolean): FitsDraftResult {
        // Prompt cancellation on the dispatch back from IO can lose the return
        // value after a ticket has already been inserted. Keep its ID here.
        val id = UUID.randomUUID().toString()
        return try {
            val result = submit(null, members.toList(), false, null, isCurrent, issue = id)
            currentCoroutineContext().ensureActive()
            result
        } catch (cancelled: CancellationException) {
            cancel(id)
            throw cancelled
        }
    }

    suspend fun confirm(token: String, members: List<FitsDraftMember>, replaceConfirmed: Boolean,
                        commit: FitsDraftCommit, isCurrent: () -> Boolean): FitsDraftResult =
        submit(token, members.toList(), replaceConfirmed, commit, isCurrent)

    private fun available() = workspace() ?: rejectFitsDraft("busy", "busy")

    private fun expire() {
        val time = now()
        pending.entries.removeAll { time - it.value.issued >= 300_000 && !it.value.claimed }
    }

    private suspend fun submit(token: String?, members: List<FitsDraftMember>, replaceConfirmed: Boolean,
                               commit: FitsDraftCommit?, isCurrent: () -> Boolean,
                               issue: String? = null): FitsDraftResult = withContext(Dispatchers.IO) {
        var claim: Pending? = null
        var staged: T? = null
        val check = {
            ensureActive()
            if (claim?.cancelled == true || !isCurrent()) rejectFitsDraft("cancelled", "cancelled")
        }
        try {
            check()
            val (generation, original, selected) = synchronized(monitor) {
                expire()
                if (token != null) {
                    val ticket = pending[token] ?: rejectFitsDraft("stale", "draft_changed")
                    if (ticket.claimed) rejectFitsDraft("busy", "busy")
                    if (ticket.state.occupied && !replaceConfirmed) {
                        return@withContext FitsDraftResult("conflict", token)
                    }
                    ticket.claimed = true
                    claim = ticket
                }
                val state = available()
                if (claim != null && state != claim?.state) rejectFitsDraft("stale", "draft_changed")
                val selection = try {
                    calibration()
                } catch (_: IllegalStateException) {
                    rejectFitsDraft("failed", "calibration_mismatch")
                }
                Triple(epoch, state, selection)
            }
            val manifest = claim?.manifest ?: FitsDraftManifest(members)
            if (manifest.members != members) {
                val changed = manifest.members.indices.firstOrNull { manifest.members[it] != members.getOrNull(it) }
                rejectFitsDraft("stale", "source_changed",
                    changed?.let { manifest.members[it].frameId } ?: members.lastOrNull()?.frameId)
            }
            manifest.acquire(selected, isBusy, check).use { lease ->
                if (token != null) {
                    staged = stage(manifest, original.algorithm, selected, check)
                    lease.verifyAll(check)
                    if (!requireNotNull(commit).sourceCurrent()) rejectFitsDraft("stale", "source_changed")
                }
                synchronized(monitor) {
                    check()
                    if (epoch != generation || available() != original) rejectFitsDraft("stale", "draft_changed")
                    if (token == null) {
                        expire()
                        if (pending.size >= 8) rejectFitsDraft("busy", "busy")
                        val id = requireNotNull(issue)
                        pending[id] = Pending(manifest, original, now())
                        FitsDraftResult(if (original.occupied) "conflict" else "prepared", id)
                    } else {
                        val published = requireNotNull(commit).publish { install(manifest, requireNotNull(staged)) }
                        if (!published) rejectFitsDraft("stale", "selection_changed")
                        staged = null
                        invalidate()
                        FitsDraftResult("ready")
                    }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: FitsDraftRejected) {
            failure.result
        } catch (_: OutOfMemoryError) {
            FitsDraftResult("failed", failures = listOf(FitsDraftFailure(null, "memory_budget")))
        } catch (_: Exception) {
            FitsDraftResult("failed", failures = listOf(FitsDraftFailure(null, "preview_failed")))
        } finally {
            if (token != null && claim != null) cancel(token)
            staged?.let(discard)
        }
    }
}
