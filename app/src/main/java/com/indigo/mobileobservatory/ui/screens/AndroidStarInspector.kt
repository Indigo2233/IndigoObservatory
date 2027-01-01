package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.indigo.mobileobservatory.quality.*
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Composable
internal fun rememberAndroidStarInspector(
    vm: CameraViewModel, screenKey: String, onLibrary: () -> Unit, onPrepared: () -> Unit
): StarWorkspace? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val remote by remember(vm) { vm.remoteClient.state.map { it.isRemoteActive }.distinctUntilChanged() }
        .collectAsState(initial = vm.remoteClient.state.value.isRemoteActive)
    if (remote) return null
    val scope = rememberCoroutineScope()
    val reads = remember(vm, screenKey) { VisibleInspectionReads() }
    val deferred = remember(vm, screenKey) { lazy { StarInspectionService(scope, InspectionSources(vm)) } }
    val service by deferred
    val library by rememberUpdatedState(onLibrary)
    val prepared by rememberUpdatedState(onPrepared)
    val session = remember(deferred, screenKey) {
        val channel = object : StarTransport {
            private fun current() = reads.active && !vm.remoteClient.state.value.isRemoteActive
            override suspend fun record(parameters: Map<String, String>): String = reads.run {
                service.record(parameters, StarInspectionService.LOCAL, ::current).toString()
            }
            override suspend fun image(parameters: Map<String, String>) = reads.run {
                service.image(parameters, StarInspectionService.LOCAL, ::current) { it.asImageBitmap() }
            }
            override val canReview = true
            override val canCancelOpen = true
            override fun cancelOpen(request: String) = service.cancelOpen(StarInspectionService.LOCAL, request)
            override suspend fun review(body: String) = reads.run {
                service.reviews.handle(org.json.JSONObject(body), StarInspectionService.LOCAL, ::current).toString()
            }
            override fun endReview(key: String, batch: String?) =
                service.reviews.discard(StarInspectionService.LOCAL, key, batch)
            override fun cancelReplacement(key: String, proposal: String) =
                service.reviews.cancelReplacement(StarInspectionService.LOCAL, key, proposal)
            override fun close(key: String) = service.discard(StarInspectionService.LOCAL, key)
        }
        StarWorkspace(channel, { prepared() }) { library() }
    }
    DisposableEffect(lifecycle, session) {
        fun visible(started: Boolean) {
            reads.setVisible(started)
            session.setViewingActive(started)
            if (!started && deferred.isInitialized()) service.suspendLocal { !reads.active }
        }
        val listener = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> visible(true)
                Lifecycle.Event.ON_STOP -> visible(false)
                else -> Unit
            }
        }
        visible(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        lifecycle.addObserver(listener)
        onDispose {
            lifecycle.removeObserver(listener)
            reads.setVisible(false)
            if (deferred.isInitialized()) service.discard()
        }
    }
    return session
}

/** Lifecycle notifications can arrive after Compose has stopped scheduling frames.
 * Cancel in-flight calls immediately, including group work waiting behind another read.
 * The hardware and recording scopes never enter this set. */
internal class VisibleInspectionReads {
    @Volatile var active = false
        private set
    private val inFlight = mutableSetOf<Job>()

    fun setVisible(value: Boolean) {
        val cancel = synchronized(inFlight) {
            active = value
            if (value) return
            inFlight.toList()
        }
        cancel.forEach { it.cancel() }
    }

    suspend fun <T> run(read: suspend () -> T): T = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        synchronized(inFlight) {
            if (!active) throw CancellationException("Inspection suspended")
            inFlight.add(job)
        }
        try { read() } finally { synchronized(inFlight) { inFlight.remove(job) } }
    }
}
