package com.indigo.mobileobservatory.remote

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteFrameLifecycleInstrumentedTest {
    @Test fun stopAndDisconnectRetireThePreviewAndGuideJpegs() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val store = ViewModelStore()
        lateinit var vm: CameraViewModel
        instrumentation.runOnMainSync {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
            vm.startVirtualObservation()
            vm.remoteObservatory.startFramePipelines()
        }
        val host = vm.remoteObservatory
        val sources = listOf("main", "guide")
        suspend fun awaitFrames(after: Long) = withTimeout(30_000) {
            while (sources.any { (host.frame(it)?.sequence ?: 0L) <= after }) {
                sources.forEach(host::frameRequested)
                delay(100)
            }
        }
        try {
            awaitFrames(0L)
            val last = sources.maxOf { requireNotNull(host.frame(it)).sequence }
            instrumentation.runOnMainSync { host.onServiceStopped() }
            sources.forEach { assertNull(host.frame(it)) }
            instrumentation.runOnMainSync { host.startFramePipelines() }
            sources.forEach { assertNull(host.frame(it)) }
            awaitFrames(last)
            instrumentation.runOnMainSync { vm.stopVirtualObservation() }
            withTimeout(15_000) {
                while (vm.capturePreviewFrame.value != null || vm.guideDisplayFrame.value != null) delay(50)
            }
            sources.forEach { host.frameRequested(it) }
            delay(600)
            sources.forEach { assertNull(host.frame(it)) }
        } finally {
            instrumentation.runOnMainSync {
                host.onServiceStopped()
                vm.stopVirtualObservation()
                store.clear()
            }
        }
    }
}
