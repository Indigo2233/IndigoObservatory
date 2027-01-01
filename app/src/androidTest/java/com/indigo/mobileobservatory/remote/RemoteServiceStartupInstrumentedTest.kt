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
import com.indigo.mobileobservatory.accessories.focuser.AutofocusPhase
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteServiceStartupInstrumentedTest {
    @Test fun losingRemoteFocusDuringAnExposureRestoresTheVirtualCamera() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val store = ViewModelStore()
        lateinit var vm: CameraViewModel
        val authority = RemoteControlAuthority()
        val prefs = app.getSharedPreferences("mobile_observatory", Application.MODE_PRIVATE)
        val previous = prefs.all.filterKeys { it.startsWith("autofocus_") }
        try {
            instrumentation.runOnMainSync {
                vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
                vm.startVirtualObservation()
            }
            withTimeout(30_000) { vm.virtualObservationBusy.first { !it } }
            val session = checkNotNull(vm.virtualObservation.value) { vm.virtualObservationMessage.value }
            val camera = session.primary
            withTimeout(10_000) { camera.isCapturing.first { it } }
            val exposure = camera.currentExposureUs
            val grant = authority.claim("test", RemoteSessionRole.CONTROL, "one")
            authority.onLeaseLost = { _, epoch -> vm.releaseRemoteFocusMotion(epoch) }
            val guard = authority.focuserMotionGuard("test", grant.state.epoch)
            val settings = vm.autofocusSettings().copy(exposureSeconds = if (exposure == 2_000_000f) 3.0 else 2.0)
            instrumentation.runOnMainSync {
                vm.startStandaloneAutofocus(settings, recordField = false, grant = guard)
            }
            withTimeout(10_000) {
                while (camera.currentExposureUs == exposure) {
                    check(vm.autofocusProgress.value.phase != AutofocusPhase.FAILED) { vm.autofocusProgress.value }
                    delay(10)
                }
            }
            authority.revoke()
            withTimeout(10_000) { vm.autofocusProgress.first { it.phase == AutofocusPhase.STOPPED } }
            assertEquals(exposure, camera.currentExposureUs)
            assertTrue(camera.isCapturing.value)
            assertTrue(!session.focuser.isMoving.value)
            instrumentation.runOnMainSync {
                vm.startStandaloneAutofocus(settings, recordField = false, grant = guard)
                assertEquals(AutofocusPhase.STOPPED, vm.autofocusProgress.value.phase)
            }
        } finally {
            authority.clear()
            instrumentation.runOnMainSync {
                vm.stopVirtualObservation()
                store.clear()
            }
            val edit = prefs.edit()
            for (key in listOf("autofocus_exposure_s", "autofocus_step_size", "autofocus_offset_steps",
                "autofocus_frames_per_point")) {
                when (val value = previous[key]) {
                    is Float -> edit.putFloat(key, value)
                    is Int -> edit.putInt(key, value)
                    null -> edit.remove(key)
                }
            }
            edit.apply()
        }
    }

    @Test fun lateStartCannotPublishIntoTheNextService() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val store = ViewModelStore()
        val readingAssets = CountDownLatch(1)
        val resume = CountDownLatch(1)
        var stopped = 0
        val context = object : ContextWrapper(app) {
            // Drive lifecycle callbacks ourselves without launching a foreground service.
            override fun startForegroundService(service: Intent) = requireNotNull(service.component)
            override fun startService(service: Intent): Nothing = error("No background service starts")
            override fun stopService(name: Intent): Boolean { stopped++; return true }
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
                host.stop()
                assertEquals(1, stopped)
                assertEquals(RemoteHostPhase.STOPPED, host.state.value.phase)
                host.start(useHotspot = true)
            }
            resume.countDown()
            withTimeout(30_000) { old.join() }
            assertEquals(RemoteHostPhase.STARTING, host.state.value.phase)
            assertTrue(host.state.value.useHotspot)
            // A stale collector would leave frameJobs populated and prevent the next start.
            instrumentation.runOnMainSync { host.startFramePipelines() }
            instrumentation.runOnMainSync {
                host.close()
                assertEquals(2, stopped)
                assertEquals(RemoteHostPhase.STOPPED, host.state.value.phase)
                assertTrue(RemoteObservatoryRegistry.get() !== host)
                host.close()
                assertEquals(2, stopped)
            }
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
