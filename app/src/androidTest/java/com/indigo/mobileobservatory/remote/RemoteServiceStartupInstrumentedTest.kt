package com.indigo.mobileobservatory.remote

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetManager
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteServiceStartupInstrumentedTest {
    @Test fun lateStartCannotPublishIntoTheNextService() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val store = ViewModelStore()
        val readingAssets = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val context = object : ContextWrapper(app) {
            // Drive lifecycle callbacks ourselves without launching a foreground service.
            override fun startForegroundService(service: Intent) = requireNotNull(service.component)
            override fun startService(service: Intent) = requireNotNull(service.component)
            override fun getAssets(): AssetManager {
                if (Looper.myLooper() != Looper.getMainLooper() && readingAssets.count > 0L) {
                    readingAssets.countDown()
                    check(resume.await(15, TimeUnit.SECONDS))
                }
                return super.getAssets()
            }
        }
        lateinit var host: RemoteObservatoryController
        instrumentation.runOnMainSync {
            val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
            host = RemoteObservatoryController(context, vm)
            host.start(useHotspot = false)
        }
        val old = launch(Dispatchers.Default) { host.onServiceStarted(useHotspot = false) }
        try {
            assertTrue(readingAssets.await(30, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                host.onServiceStopRequested()
                host.onServiceStopped()
                host.start(useHotspot = true)
            }
            resume.countDown()
            withTimeout(30_000) { old.join() }
            assertEquals(RemoteHostPhase.STARTING, host.state.value.phase)
            assertTrue(host.state.value.useHotspot)
            // A stale collector would leave frameJobs populated and prevent the next start.
            instrumentation.runOnMainSync { host.startFramePipelines() }
        } finally {
            resume.countDown()
            instrumentation.runOnMainSync {
                host.onServiceStopped()
                host.close()
                store.clear()
            }
        }
    }
}
