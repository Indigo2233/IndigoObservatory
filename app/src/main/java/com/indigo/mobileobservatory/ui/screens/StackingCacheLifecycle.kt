package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewModelScope
import com.indigo.mobileobservatory.stacking.StackingCoordinator
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class StackCacheOwnerState(
    val busy: Boolean = false,
    val sourceFile: File? = null
)

/**
 * Owns temporary copies attached to one stacking page. While the page holds authority,
 * unreferenced legacy download groups are released immediately and the selected source
 * stays retained. Leaving the page or losing authority waits for the current task to
 * finish, detaches an offline source that references the copy, and releases it once.
 */
internal class StackCacheLifecycle(
    private val ownerState: Flow<StackCacheOwnerState>,
    private val clearOfflineSource: () -> Unit,
    private val launchDrain: (suspend () -> Unit) -> Unit,
    initiallyAuthorized: Boolean = false
) {
    private data class Lease(
        val ownsSource: (File) -> Boolean,
        val release: () -> Unit
    )

    private val lock = Any()
    private val drainLock = Mutex()
    private val active = mutableListOf<Lease>()
    private var accepting = initiallyAuthorized
    private var disposed = false

    fun setAuthorized(authorized: Boolean) {
        val toDrain = synchronized(lock) {
            if (disposed) return
            if (authorized) {
                accepting = true
                return
            }
            if (!accepting && active.isEmpty()) return
            accepting = false
            active.toList().also { active.clear() }
        }
        toDrain.forEach(::scheduleDrain)
    }

    /**
     * Retains a group downloaded through the legacy RemoteClient file cache. The underlying
     * controller owns eviction after release, so the callback only removes its retention.
     */
    fun retainGroup(files: Collection<File>, release: (List<File>) -> Unit) {
        val group = files.toList()
        if (group.isEmpty()) return
        retain(
            ownsSource = { source -> group.any { sameCachedFile(it, source) } },
            release = { release(group) }
        )
    }

    /** Retains a private task directory whose physical deletion belongs to this lifecycle. */
    fun retainDirectory(
        directory: File,
        release: () -> Unit = { runCatching { directory.deleteRecursively() } }
    ) {
        retain(
            ownsSource = { source -> cachedFileWithin(directory, source) },
            release = release
        )
    }

    private fun retain(ownsSource: (File) -> Boolean, release: () -> Unit) {
        val lease = Lease(ownsSource, release)
        val drainNow = synchronized(lock) {
            if (disposed || !accepting) {
                true
            } else {
                active += lease
                false
            }
        }
        if (drainNow) scheduleDrain(lease)
    }

    /**
     * Releases retained groups no longer referenced by the idle offline task. Groups that
     * still back the selected source stay retained until the page leaves or loses authority.
     */
    fun releaseUnused(state: StackCacheOwnerState) {
        val released = synchronized(lock) {
            if (disposed || !accepting || state.busy) return
            val source = state.sourceFile
            val iterator = active.iterator()
            val completed = mutableListOf<Lease>()
            while (iterator.hasNext()) {
                val lease = iterator.next()
                if (source == null || !lease.ownsSource(source)) {
                    iterator.remove()
                    completed += lease
                }
            }
            completed
        }
        released.forEach { it.release() }
    }

    /** Permanently closes this page scope and drains every retained lease. */
    fun dispose() {
        val toDrain = synchronized(lock) {
            if (disposed) return
            disposed = true
            accepting = false
            active.toList().also { active.clear() }
        }
        toDrain.forEach(::scheduleDrain)
    }

    private fun scheduleDrain(lease: Lease) {
        launchDrain {
            drainLock.withLock {
                drainStackCacheLease(ownerState, clearOfflineSource, lease.ownsSource)
                lease.release()
            }
        }
    }
}

/**
 * Waits for any running stacking task, clears the offline source when it points into the
 * cache, and waits again until the coordinator no longer references that copy.
 */
internal suspend fun drainStackCacheLease(
    ownerState: Flow<StackCacheOwnerState>,
    clearOfflineSource: () -> Unit,
    ownsSource: (File) -> Boolean
) {
    val idle = ownerState.first { !it.busy }
    val source = idle.sourceFile
    if (source == null || !ownsSource(source)) return
    clearOfflineSource()
    ownerState.first { state ->
        !state.busy && state.sourceFile?.let(ownsSource) != true
    }
}

@Composable
internal fun rememberStackCacheLifecycle(
    viewModel: CameraViewModel,
    coordinator: StackingCoordinator,
    initiallyAuthorized: Boolean
): StackCacheLifecycle {
    val ownerState = remember(coordinator) {
        coordinator.task
            .map { StackCacheOwnerState(busy = it.busy, sourceFile = it.source?.file) }
            .distinctUntilChanged()
    }
    return remember(viewModel, coordinator, ownerState) {
        StackCacheLifecycle(
            ownerState = ownerState,
            clearOfflineSource = coordinator::clearPlanetary,
            launchDrain = { block -> viewModel.viewModelScope.launch { block() } },
            initiallyAuthorized = initiallyAuthorized
        )
    }
}
