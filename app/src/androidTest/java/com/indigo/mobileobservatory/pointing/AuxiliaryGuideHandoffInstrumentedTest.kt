package com.indigo.mobileobservatory.pointing

import android.app.Application
import com.indigo.mobileobservatory.sequence.*
import com.indigo.mobileobservatory.remote.*
import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.remote.shared.RemoteWorkspaceController
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketAddress
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import android.content.Context
import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.indigo.mobileobservatory.astrometry.ImagePlateSolver
import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.ui.WorkflowTestActivity
import com.indigo.mobileobservatory.ui.screens.SkyWorkspaceScreen
import com.indigo.mobileobservatory.ui.screens.StarMapTarget
import org.junit.Rule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.astro.PointingOpticsConfiguration
import com.indigo.mobileobservatory.astro.StarMapOpticsPrefs
import com.indigo.mobileobservatory.camera.*
import com.indigo.mobileobservatory.guide.GuideCalibration
import com.indigo.mobileobservatory.guide.GuideCalibrationState
import com.indigo.mobileobservatory.guide.GuideMeasurements
import com.indigo.mobileobservatory.guide.GuideStar
import com.indigo.mobileobservatory.mount.MountAccessMode
import com.indigo.mobileobservatory.mount.MountModule
import com.indigo.mobileobservatory.mount.PrecisionGotoPhase
import com.indigo.mobileobservatory.simulation.VirtualMountSession
import com.indigo.mobileobservatory.simulation.VirtualObservatory
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.ui.viewmodel.AuxiliaryCenterProblem
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** No hardware. A replay solver supplies known WCS, never a substitute for ASTAP validation. */
class AuxiliaryGuideHandoffInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()
    private val observatory = VirtualObservatory()
    private class TestApplication(base: Context) : Application() {
        private val prefix = "guide-handoff-${System.nanoTime()}-"
        private val root = File(base.cacheDir, prefix).apply { mkdirs() }
        init { attachBaseContext(base) }
        override fun getFilesDir() = root
        override fun getExternalFilesDir(type: String?) = File(root, "external/${type ?: "root"}").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
    }

    private class FixtureCamera(
        serial: String,
        source: SimulatedCamera = SimulatedCamera("Guide handoff").apply { setPixelFormat(PixelFormat.MONO8) }
    ) : Camera by source {
        override val cameraInfo = source.cameraInfo.copy(serialNumber = serial, pixelSizeUm = 2.9f)
        override val recordsLiveViewAsScience = true
        override val sciencePixelTraits = PixelTraits(validBits = 8)
        override val isCapturing = MutableStateFlow(false)
        @Volatile var starts = 0
        override val scienceCaptureGeneration get() = starts.toLong()
        @Volatile var replay: ByteArray? = null
        private var stream: Job? = null
        override fun startCapture(callback: FrameCallback) {
            starts++
            isCapturing.value = true
            val pixels = replay ?: return
            val generation = scienceCaptureGeneration
            stream = CoroutineScope(Dispatchers.Default).launch {
                var frame = 0L
                while (isActive && generation == scienceCaptureGeneration) {
                    delay((currentExposureUs / 1000).toLong() + 25L)
                    callback.onFrame(FrameData(pixels.copyOf(), 640, 480, PixelFormat.MONO8,
                        ++frame, System.currentTimeMillis(), generation))
                }
            }
        }
        override fun stopCapture() { stream?.cancel(); isCapturing.value = false }
    }

    private lateinit var app: TestApplication
    private lateinit var store: ViewModelStore
    private lateinit var vm: CameraViewModel
    private lateinit var guide: FixtureCamera
    private val oldStar = GuideStar(32f, 40f, 20f, 100f, 2f)
    private val newStar = GuideStar(240f, 160f, 20f, 100f, 2f)
    private var sequence = 0L

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T = javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }.get(this) as T

    private fun Any.setField(name: String, value: Any?) {
        javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
    }

    private suspend fun Any.callSuspend(name: String, vararg arguments: Any?): Any? =
        suspendCoroutineUninterceptedOrReturn { continuation ->
            javaClass.declaredMethods.single { it.name == name }.apply { isAccessible = true }
                .invoke(this, *arguments, continuation)
        }

    private suspend fun waitFor(ready: () -> Boolean) {
        withTimeout(8_000) { while (!ready()) delay(20) }
    }

    private fun deliver(star: GuideStar) {
        val buffer = vm.field<GuideMeasurements>("guideMeasurements")
        val generation = guide.scienceCaptureGeneration
        buffer.delivered(generation, ++sequence, SystemClock.elapsedRealtime())
        checkNotNull(buffer.processed(generation, sequence, listOf(star)))
    }

    @Before fun setUp(): Unit = runBlocking {
        app = TestApplication(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext)
        app.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE).edit()
            .putBoolean("update_auto_check", false)
            .putString("star_map_fov_mode", "EYEPIECE")
            .putString("star_map_eyepiece_id", "ep_40_68")
            .putString("star_map_secondary_fov_mode", "SENSOR")
            .putString(StarMapOpticsPrefs.focalOverrideKey(OpticsTrainId.PRIMARY), "1800")
            .putString(StarMapOpticsPrefs.focalOverrideKey(OpticsTrainId.SECONDARY), "200")
            .putBoolean(PointingOpticsConfiguration.confirmationKey(OpticsTrainId.PRIMARY), true)
            .putBoolean(PointingOpticsConfiguration.confirmationKey(OpticsTrainId.SECONDARY), true)
            .commit()
        File(app.filesDir, "astap").apply { mkdirs() }.resolve("d50_preflight_fixture.1476").writeBytes(byteArrayOf(0))
        store = ViewModelStore()
        guide = FixtureCamera("finder")
        withContext(Dispatchers.Main) {
            vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[CameraViewModel::class.java]
            val module = vm.field<MountModule>("mountModule")
            module.setMountAccessMode(MountAccessMode.READ_WRITE)
            module.connectVirtual(VirtualMountSession(observatory))
            vm.guideCameraManager.setField("activeCamera", guide)
            vm.guideCameraManager.field<MutableStateFlow<ConnectionState>>("_connectionState").value =
                ConnectionState.Connected(guide.cameraInfo)
        }
        waitFor { vm.guideExposing.value && vm.guideCameraGeometry.value != null &&
            vm.mountAccessMode.value == MountAccessMode.READ_WRITE }
        assertEquals(AuxiliaryCenterProblem.CALIBRATION, vm.auxiliaryCenterOffer()?.problem)
        val id = CameraReferenceIdentity.of(guide)
        val relation = OpticalCalibration("finder", 1, OpticalIdentity(id, "sensor", "secondary"),
            OpticalIdentity("telescope", "axis", "primary"), ImageParity.NORMAL, SkyVector(0.0, 0.0, 1.0),
            null, setOf("a", "b"), setOf("c", "d"), .01, .03, System.currentTimeMillis(),
            "$id/sensor-center-frame-v1")
        vm.pointingRepository.field<MutableStateFlow<List<OpticalCalibration>>>("_relationships").value = listOf(relation)
        assertNull(requireNotNull(vm.auxiliaryCenterOffer()).problem)
    }

    @After fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }
        guide.stopCapture()
        app.filesDir.deleteRecursively()
    }

    @Test fun nativeTargetLibraryToEyepieceThroughRealGuideStreamAndThreeSeparateGroups() =
        centerWithReplayedField(guiding = false)

    @Test fun activeGuidingHandsOffThroughBothSlewsAndRelocksInTheNewField() =
        centerWithReplayedField(guiding = true)

    private fun centerWithReplayedField(guiding: Boolean) {
        if (guiding) runBlocking { beginGuiding() }
        val relations = vm.pointingRepository.field<MutableStateFlow<List<OpticalCalibration>>>("_relationships")
        // Half a degree is well outside the acceptance radius (one quarter of the field).
        val diameter = requireNotNull(vm.auxiliaryCenterOffer()?.fieldDiameterDeg)
        assertTrue("Test requires a narrow field, got $diameter", diameter in 1.0..1.8)
        val offset = Math.toRadians(.5)
        relations.value = listOf(relations.value.single().copy(
            axisInSource = SkyVector(0.0, -kotlin.math.sin(offset), kotlin.math.cos(offset))))
        val target = StarMapTarget("Test field", 10.0, 20.0, "JNOW")
        val seen = installReplay(guiding)
        if (guiding) {
            val offer = requireNotNull(vm.auxiliaryCenterOffer())
            assertTrue(offer.handoff)
            assertTrue(vm.startAuxiliaryCenter(offer, target.name, target.raHours, target.decDegrees, target.frame, null))
        } else {
            compose.setContent {
                MaterialTheme {
                    SkyWorkspaceScreen(vm, target, false, false, {}, {}, {}, {}, {}, onTargetSelected = {},
                        onBack = {}, onReturnToCameraPreview = {})
                }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("center-request").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("center-request").performClick()
            compose.onNodeWithTag("center-goal-eye").assertIsSelected()
            assertFalse(vm.mountMotionState.value.isActive)
            compose.onNodeWithTag("center-confirm").performClick()
        }
        var lastDeliveredMs = 0L
        compose.waitUntil(55_000) {
            val now = SystemClock.elapsedRealtime()
            if (guiding && seen.size == 9 && guide.currentExposureUs == 100_000f &&
                guide.isCapturing.value && !vm.guideRunning.value && now - lastDeliveredMs >= 120) {
                deliver(newStar)
                lastDeliveredMs = now
            }
            vm.precisionGotoProgress.value.phase != PrecisionGotoPhase.IDLE &&
                !vm.precisionGotoProgress.value.isActive && !vm.mountMotionState.value.isActive
        }
        val result = vm.precisionGotoProgress.value
        assertEquals("$result, captures=$seen", PrecisionGotoPhase.SUCCEEDED, result.phase)
        assertEquals(2, result.iteration)
        assertEquals(9, seen.map { it.second }.distinct().size)
        assertEquals(listOf(3, 3, 3), seen.groupingBy { it.first }.eachCount().values.toList())
        assertEquals(20.0, seen[3].third, .001)
        assertEquals(20.5, seen[6].third, .01)
        assertNull(vm.cameraManager.activeCamera)
        assertEquals(guiding, vm.guideRunning.value)
        if (guiding) {
            assertTrue(vm.guideLocked())
            assertEquals(100_000f, guide.currentExposureUs, 0f)
            assertEquals(newStar, vm.guideReferenceStar.value)
            assertFalse(vm.guideCalibrating.value)
        }
        assertTrue(guide.isCapturing.value)
    }

    private fun installReplay(guiding: Boolean = false): List<Triple<Long, String, Double>> {
        val seen = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, Double>>()
        guide.replay = ByteArray(640 * 480) { 10 }.also { image ->
            for (y in listOf(60, 240, 420)) for (x in listOf(80, 320, 560)) {
                for (j in -6..6) for (i in -6..6) {
                    image[(y + j) * 640 + x + i] = (10 + 190 * kotlin.math.exp(-(i*i + j*j) / 4.0)).toInt().toByte()
                }
            }
        }
        vm.setField("astapRunner", object : ImagePlateSolver {
            override val ready = true
            override suspend fun solve(inputFile: File, fovDeg: Double, mountCoordinates: MountCoordinates?,
                                       searchRadiusDeg: Double?): PlateSolveResult {
                check((inputFile.name.startsWith("secondary_") || inputFile.name.startsWith("finder_")) && inputFile.length() > 640 * 480 && fovDeg > 0)
                val pos = observatory.coordinates()
                val sky = SkyDirection(pos.raDeg, pos.decDeg, SkyEpoch.JNOW).j2000(System.currentTimeMillis())
                check(!vm.guideRunning.value)
                seen += Triple(guide.scienceCaptureGeneration, inputFile.name, pos.decDeg)
                if (guiding && seen.size == 9) {
                    // After the last solve, feed the new field through the guide measurement
                    // buffer only. No fixture pixels from the old preview may establish lock.
                    guide.replay = null
                }
                val wcs = File(app.filesDir, "test.wcs")
                wcs.writeText("""
                    PLTSOLVD=T
                    CRVAL1=${sky.raDeg}
                    CRVAL2=${sky.decDeg}
                    CRPIX1=320.5
                    CRPIX2=240.5
                    CD1_1=0.00083
                    CD2_1=0
                    CD1_2=0
                    CD2_2=-0.00083
                """.trimIndent())
                return PlateSolveResult(true, "replay", sky.raDeg, sky.decDeg,
                    fovWidthDeg = .53, fovHeightDeg = .4, rotationDeg = 0.0, rmsResidualDeg = .01, wcsHeaderPath = wcs.absolutePath)
            }
        })
        return seen
    }

    @Test fun standaloneFinderNeverFallsBackToPrimaryFocalLength() = runBlocking {
        val seen = installReplay()
        app.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE).edit()
            .putBoolean(PointingOpticsConfiguration.confirmationKey(OpticsTrainId.SECONDARY), false)
            .putFloat("plate_focal_length_mm", 1800f).commit()
        val failure = runCatching { vm.solveAuxiliaryFrame() }.exceptionOrNull()
        assertEquals(app.getString(com.indigo.mobileobservatory.R.string.finder_confirm_optics), failure?.message)
        assertTrue(seen.isEmpty())
    }

    @Test fun standaloneFinderUsesItsOwnFrameAndOnlyAnnotatesAnInstalledAxis() = runBlocking {
        val seen = installReplay()
        val installed = vm.solveAuxiliaryFrame()
        assertTrue(installed.result.success)
        assertEquals("primary", installed.primaryEstimate?.opticalPathId)
        vm.pointingRepository.field<MutableStateFlow<List<OpticalCalibration>>>("_relationships").value = emptyList()
        val independent = vm.solveAuxiliaryFrame()
        assertTrue(independent.result.success)
        assertNull(independent.primaryEstimate)
        assertEquals(2, seen.map { it.second }.distinct().size)
        assertTrue(seen.all { it.second.startsWith("finder_") })
        assertEquals(PrecisionGotoPhase.IDLE, vm.precisionGotoProgress.value.phase)
        assertNull(vm.cameraManager.activeCamera)
    }

    @Test fun finderOnlyCanFinishWithoutMainOrCalibrationButCannotClaimEyepiece() {
        val seen = installReplay()
        vm.pointingRepository.field<MutableStateFlow<List<OpticalCalibration>>>("_relationships").value = emptyList()
        assertEquals(AuxiliaryCenterProblem.CALIBRATION, vm.auxiliaryCenterOffer()?.problem)
        val direct = requireNotNull(vm.auxiliaryCenterOffer(secondaryOnly = true))
        assertNull(direct.problem)
        assertFalse(direct.eyepiece)
        assertFalse(vm.startAuxiliaryCenter(direct, "Finder", 10.0, 20.0, "JNOW", null))
        assertTrue(seen.isEmpty())
        assertTrue(vm.startAuxiliaryCenter(direct, "Finder", 10.0, 20.0, "JNOW", 10.0))
        compose.waitUntil(45_000) {
            seen.isNotEmpty() && !vm.precisionGotoProgress.value.isActive && !vm.mountMotionState.value.isActive
        }
        val result = vm.precisionGotoProgress.value
        assertEquals("$result", PrecisionGotoPhase.SUCCEEDED, result.phase)
        assertTrue(result.auxiliary?.secondaryOnly == true)
        assertEquals(listOf(3, 3), seen.groupingBy { it.first }.eachCount().values.toList())
        assertNull(vm.cameraManager.activeCamera)
    }

    @Test fun hostRejectsStaleOrReadOnlyConfirmationAndRunsAuthoritativeOffer() {
        val seen = installReplay()
        val host = vm.remoteObservatory
        // Enter the in-process command dispatcher without binding the emulator's network interface.
        val state = host.field<MutableStateFlow<RemoteObservatoryState>>("_state")
        state.value = state.value.copy(phase = RemoteHostPhase.RUNNING)
        val grant = RemoteRequestContext("test", RemoteSessionRole.CONTROL, RemoteClientKind.WEB,
            RemoteControlState(held = true, isController = true, epoch = 42L))
        val viewer = grant.copy(role = RemoteSessionRole.VIEW, control = RemoteControlState(), checkControl = { false })
        fun mount(request: RemoteRequestContext) = JSONObject(host.statusJson(request, 1)).getJSONObject("mount")
        fun revision(request: RemoteRequestContext) = mount(request).getJSONObject("auxiliary").getString("revision")
        fun command(request: RemoteRequestContext, revision: String): JSONObject {
            val body = RemoteCommandCodec.encode(RemoteCommand.StartAuxiliaryCenter(revision, "Host test",
                10.0, 20.0, "JNOW", null, false, null, false))
            val envelope = RemoteCommandCodec.parseEnvelope(body.put("commandId", java.util.UUID.randomUUID()).toString())
            return JSONObject(host.execute(request, envelope))
        }
        val initial = revision(grant)
        assertFalse(mount(viewer).has("auxiliary"))
        assertFalse(command(viewer, initial).getBoolean("ok"))
        assertEquals(initial, revision(grant))
        val next = grant.copy(control = grant.control.copy(epoch = 43L))
        assertFalse(command(next, initial).getBoolean("ok"))
        assertTrue(seen.isEmpty())
        val response = command(next, revision(next))
        assertTrue(response.toString(), response.getBoolean("ok"))
        compose.waitUntil(45_000) {
            seen.isNotEmpty() && !vm.precisionGotoProgress.value.isActive && !vm.mountMotionState.value.isActive
        }
        assertEquals(PrecisionGotoPhase.SUCCEEDED, vm.precisionGotoProgress.value.phase)
        assertEquals(6, seen.size)
        assertEquals("Host test", mount(next).getJSONObject("precisionGoto").getJSONObject("auxiliary").getString("name"))
        assertNull(vm.cameraManager.activeCamera)
    }

    @Test fun sharedClientToAndroidHostOnLoopbackCentersAndDropsEvidenceAfterRelease(): Unit = runBlocking {
        val seen = installReplay()
        val host = vm.remoteObservatory
        // Exercise production session, control lease, codec, Host dispatch and shared state parser.
        // Skip hotspot/foreground-service startup and only accept local emulator connections.
        val state = host.field<MutableStateFlow<RemoteObservatoryState>>("_state")
        state.value = state.value.copy(phase = RemoteHostPhase.RUNNING)
        val token = java.util.UUID.randomUUID().toString()
        val server = RemoteHttpServer(0, RemoteCredentials(token, java.util.UUID.randomUUID().toString()), host, "")
        server.setServerSocketFactory {
            object : ServerSocket() {
                override fun bind(endpoint: SocketAddress?, backlog: Int) {
                    super.bind(InetSocketAddress("127.0.0.1", 0), backlog)
                }
            }
        }
        val client = RemoteWorkspaceController(pollIntervalMs = 200)
        try {
            server.start(1_000, true)
            client.start("http://127.0.0.1:${server.listeningPort}/session?token=$token")
            val passive = withTimeout(15_000) { client.state.first { it.snapshot != null } }
            assertFalse(passive.canControl)
            assertNull(passive.snapshot?.mount?.auxiliary)
            client.claimControl()
            val controller = withTimeout(15_000) {
                client.state.first { it.canControl && it.snapshot?.mount?.auxiliary != null }
            }
            val source = requireNotNull(controller.snapshot?.mount?.auxiliary)
            assertTrue(source.primary?.eyepiece == true)
            assertNull(source.primary?.issue)
            val accepted = CompletableDeferred<Unit>()
            client.sendCommand(RemoteCommands.startAuxiliaryCenter(source.revision, "Loopback",
                10.0, 20.0, "JNOW", null, false, null, false)) { accepted.complete(Unit) }
            withTimeout(10_000) { accepted.await() }
            val done = withTimeout(45_000) {
                client.state.first { it.snapshot?.mount?.precisionGotoPhase == PrecisionGotoPhase.SUCCEEDED.name }
            }
            val result = requireNotNull(done.snapshot?.mount?.auxiliaryProgress)
            assertEquals("Loopback", result.target.name)
            assertEquals(vm.precisionGotoProgress.value.ownerToken, result.id)
            assertTrue(result.eyepiece && !result.secondaryOnly && !result.handoff)
            assertEquals(6, seen.size)
            assertNull(vm.cameraManager.activeCamera)
            client.releaseControl()
            withTimeout(10_000) {
                client.state.first { !it.isController && it.snapshot?.mount?.let { mount ->
                    mount.auxiliary == null && mount.auxiliaryProgress == null
                } == true }
            }
        } finally {
            client.close()
            server.stop()
        }
    }

    @Test fun savedCenterOnlySequenceUsesItsOwnAuxiliaryTaskWithoutMainCamera() {
        val seen = installReplay()
        val runtime = vm.sequenceRuntime
        // Replace the emulator's scripted hardware only. Use the production adapter against
        // the isolated VM's virtual mount and live fixture camera, including task ownership.
        runtime.setField("hardware", com.indigo.mobileobservatory.ui.viewmodel.CameraSequenceHardware(vm))
        val policy = SequenceCenterPolicy(SequenceCenterPath.AUX_TO_PRIMARY, null)
        compose.runOnIdle {
            runtime.setMode(SequenceEditorMode.Simple)
            runtime.updateDraft(SimpleSequenceDraft("Finder test", 10.0, 20.0, emptyList(),
                centerBefore = true, centerPolicy = policy))
            runtime.save("handoff")
            runtime.load("handoff")
            assertTrue(runtime.exportJson().contains("AUX_TO_PRIMARY"))
            runtime.start()
        }
        compose.waitUntil(55_000) { runtime.state.value.phase != SequencePhase.Running }
        assertEquals(runtime.state.value.toString(), SequencePhase.Completed, runtime.state.value.phase)
        val progress = vm.precisionGotoProgress.value
        assertEquals(PrecisionGotoPhase.SUCCEEDED, progress.phase)
        assertEquals(requireNotNull(progress.auxiliary).id, progress.ownerToken)
        assertEquals(6, seen.size)
        assertNull(vm.cameraManager.activeCamera)
    }

    private suspend fun beginGuiding() {
        vm.setGuideExposure(100_000f)
        waitFor { vm.auxiliaryCenterOffer()?.problem == AuxiliaryCenterProblem.EXPOSURE &&
            guide.isCapturing.value && !vm.guideGainWriteInProgress.value &&
            vm.field<MutableList<Camera>>("pendingGuideWrites").isEmpty() }
        vm.field<MutableStateFlow<GuideCalibration?>>("_guideCalibration").value = GuideCalibration(.01f, 0f, 0f, .01f, 500)
        vm.field<MutableStateFlow<GuideCalibrationState>>("_guideCalibrationState").value = GuideCalibrationState.COMPLETE
        vm.field<MutableStateFlow<GuideStar?>>("_guideReferenceStar").value = oldStar
        deliver(oldStar)
        vm.setGuideRunning(true)
        vm.setField("guideStarLost", false)
        waitFor { vm.guideRunning.value }
        assertTrue(vm.guideLocked())
        val offer = requireNotNull(vm.auxiliaryCenterOffer())
        assertTrue(offer.handoff)
        assertNull(offer.problem)
        assertEquals(1_000_000f, requireNotNull(offer.temporaryExposureUs), 0f)
        assertTrue("Preparing the confirmation must not pause guiding", vm.guideLocked())
    }

    @Test fun idlePreviewWithoutPrimaryCanReachRealCaptureStopAndRetry(): Unit = runBlocking {
        assertNull(vm.cameraManager.activeCamera)
        repeat(2) {
            val offer = requireNotNull(vm.auxiliaryCenterOffer())
            assertTrue(offer.eyepiece)
            assertFalse(offer.handoff)
            assertNull(offer.problem)
            val before = guide.starts
            assertTrue(vm.startAuxiliaryCenter(offer, "M42", 5.58, -5.4, "J2000", null))
            try {
                waitFor { vm.auxiliaryCaptureBusy.value && guide.starts > before }
                vm.setGuideGain(125f)
                vm.startGuideCalibration()
                assertFalse(vm.guideCalibrating.value)
                assertEquals(100f, guide.currentGain, 0f)
                assertEquals(app.getString(com.indigo.mobileobservatory.R.string.wfa_capture_busy), runCatching { vm.captureAuxiliaryReference() }.exceptionOrNull()?.message)
            } finally {
                vm.stopMountMotion()
            }
            waitFor { !vm.auxiliaryCaptureBusy.value && !vm.mountMotionState.value.isActive &&
                vm.precisionGotoProgress.value.phase == PrecisionGotoPhase.CANCELLED &&
                vm.auxiliaryCenterOffer()?.problem == null }
            assertFalse(vm.guideRunning.value)
            assertTrue(guide.isCapturing.value)
            assertNull(vm.cameraManager.activeCamera)
        }
    }

    @Test fun physicalAliasPendingWritesAndCompetingMainCaptureAreRejectedInBothDirections(): Unit = runBlocking {
        val stale = requireNotNull(vm.auxiliaryCenterOffer())
        val alias = FixtureCamera("finder")
        vm.cameraManager.setField("activeCamera", alias)
        assertEquals(AuxiliaryCenterProblem.SAME_CAMERA, vm.auxiliaryCenterOffer()?.problem)
        assertFalse(vm.startAuxiliaryCenter(stale, "M42", 5.58, -5.4, "J2000", null))
        alias.close()
        val independent = FixtureCamera("primary")
        vm.cameraManager.setField("activeCamera", independent)
        val owner = vm.field<AtomicReference<Camera?>>("primaryCaptureOwner")
        owner.set(independent)
        assertEquals(AuxiliaryCenterProblem.BUSY, vm.auxiliaryCenterOffer()?.problem)
        owner.set(null)
        for (key in listOf("pendingPrimaryWrites", "pendingGuideWrites")) {
            val writes = vm.field<MutableList<Camera>>(key)
            writes.add(if (key == "pendingPrimaryWrites") independent else guide)
            try { assertEquals(AuxiliaryCenterProblem.BUSY, vm.auxiliaryCenterOffer()?.problem) }
            finally { writes.clear() }
        }
        val calibrating = vm.field<MutableStateFlow<Boolean>>("_guideCalibrating")
        calibrating.value = true
        assertEquals(AuxiliaryCenterProblem.GUIDING, vm.auxiliaryCenterOffer()?.problem)
        calibrating.value = false
        assertNull(requireNotNull(vm.auxiliaryCenterOffer()).problem)
        val lease = checkNotNull(vm.callSuspend("borrowAuxiliaryCenter", guide, false, null))
        try {
            vm.setGain(120f)
            vm.setGuideExposure(2_000_000f)
            assertEquals(100f, independent.currentGain, 0f)
            assertEquals(1_000_000f, guide.currentExposureUs, 0f)
            assertEquals(AuxiliaryCenterProblem.BUSY, vm.auxiliaryCenterOffer()?.problem)
            assertEquals(app.getString(com.indigo.mobileobservatory.R.string.solar_trial_capture_busy),
                runCatching { vm.withSolarCapture { Unit } }.exceptionOrNull()?.message)
            assertEquals(app.getString(com.indigo.mobileobservatory.R.string.wfa_capture_busy), runCatching { vm.captureAuxiliaryReference() }.exceptionOrNull()?.message)
        } finally { lease.callSuspend("release") }
        assertNull(requireNotNull(vm.auxiliaryCenterOffer()).problem)
        assertEquals(0, independent.starts)
    }

    @Test fun sequenceWaitsForThreeSettledCorrectionsAndDoesNotOwnAnExistingRun(): Unit = runBlocking {
        beginGuiding()
        val hardware = com.indigo.mobileobservatory.ui.viewmodel.CameraSequenceHardware(vm)
        val history = vm.field<MutableStateFlow<List<com.indigo.mobileobservatory.guide.GuideHistoryPoint>>>("_guideHistory")
        val pending = launch(start = CoroutineStart.UNDISPATCHED) { hardware.guide(true) }
        assertFalse("Star detection is not settled guiding", pending.isCompleted)
        fun correction(error: Float) {
            deliver(oldStar)
            history.value = history.value + com.indigo.mobileobservatory.guide.GuideHistoryPoint(
                SystemClock.elapsedRealtime(), error, 0f)
        }
        delay(20)
        correction(6f)
        repeat(2) { delay(20); correction(0f) }
        assertFalse(hardware.guidingLocked())
        pending.cancelAndJoin()
        assertTrue(vm.guideRunning.value)
        delay(20)
        correction(0f)
        assertTrue(hardware.guidingLocked())
        withTimeout(1_000L) { hardware.guide(true) }
    }

    @Test fun autoStartOwnsTheStarUntilCancellationAndDuplicateStartCannotRotateTheRun() = runBlocking {
        beginGuiding()
        val run = vm.field<Any>("guideRunToken")
        vm.setGuideRunning(true)
        assertSame(run, vm.field<Any>("guideRunToken"))
        vm.setGuideRunning(false)
        withContext(Dispatchers.Main) {
            vm.startGuiding()
            assertTrue(vm.guideAutoStarting.value)
            val prior = vm.field<Job>("guideAutoStartJob")
            val multi = vm.field<MutableStateFlow<Boolean>>("_guideMultiStarEnabled")
            val previous = multi.value
            vm.setGuideMultiStarEnabled(!previous)
            vm.lockGuideStar()
            assertEquals(previous, multi.value)
            vm.setGuideRunning(true)
            vm.startGuideCalibration()
            assertTrue(runCatching { vm.awaitSequenceGuideStart() }.isFailure)
            assertFalse(vm.sequenceGuideRunning)
            assertFalse(vm.guideCalibrating.value)
            assertSame(run, vm.field<Any>("guideRunToken"))
            vm.setGuideRunning(false)
            vm.startGuiding()
            val replacement = vm.field<Job>("guideAutoStartJob")
            assertNotSame(prior, replacement)
            prior.join()
            assertTrue(vm.guideAutoStarting.value)
            assertSame(replacement, vm.field<Job>("guideAutoStartJob"))
            vm.setGuideRunning(false)
            replacement.join()
        }
        assertEquals(oldStar, vm.guideReferenceStar.value)
        assertFalse(vm.guideAutoStarting.value)
        assertFalse(vm.sequenceGuideRunning)
    }

    @Test fun simultaneousRoleRequestsCheckTheActualSerialAfterWaitingForTheOtherOpen(): Unit = runBlocking {
        // Inert SDK objects only. Neither side should get as far as vendor I/O.
        val gate = vm.field<kotlinx.coroutines.sync.Mutex>("cameraOpenMutex")
        val main = DahengCamera().apply { setField("cameraInfo", guide.cameraInfo.copy(serialNumber = "A")) }
        val finder = DahengCamera().apply { setField("cameraInfo", guide.cameraInfo.copy(serialNumber = "B")) }
        val entries = listOf(DeviceEntry(0, "MER", "B", CameraBrand.DAHENG),
            DeviceEntry(1, "MER", "A", CameraBrand.DAHENG))
        for (manager in listOf(vm.cameraManager, vm.guideCameraManager)) {
            manager.field<MutableStateFlow<List<DeviceEntry>>>("_devices").value = entries
        }
        gate.lock()
        try {
            vm.connectCamera(0)
            vm.connectGuideCameraBySn("A")
            // Both devices change hands before the pending requests can be admitted.
            vm.cameraManager.setField("activeCamera", main)
            vm.guideCameraManager.setField("activeCamera", finder)
            assertEquals(listOf(entries[1]), vm.camerasAvailableToMain(entries))
            assertEquals(listOf(entries[0]), vm.camerasAvailableToGuide(entries))
        } finally { gate.unlock() }
        try {
            waitFor { vm.statusMessage.value == app.getString(com.indigo.mobileobservatory.R.string.camera_in_use_as_guide) &&
                vm.guideStatus.value == app.getString(com.indigo.mobileobservatory.R.string.select_different_guide_camera) }
            assertSame(main, vm.cameraManager.activeCamera)
            assertSame(finder, vm.guideCameraManager.activeCamera)
        } finally {
            vm.cameraManager.setField("activeCamera", null)
            vm.guideCameraManager.setField("activeCamera", guide)
        }
    }

    @Test fun readOnlyTakesEffectBeforeTheUiMirrorAndDisconnectDrainsSdkWrites() = runBlocking {
        beginGuiding()
        vm.setGuideRunning(false)
        withContext(Dispatchers.Main) {
            vm.field<MountModule>("mountModule").setMountAccessMode(MountAccessMode.READ_ONLY)
            vm.startGuiding()
            vm.setGuideRunning(true)
            vm.startGuideCalibration()
            assertFalse(vm.guideAutoStarting.value)
            assertFalse(vm.sequenceGuideRunning)
            assertFalse(vm.guideCalibrating.value)
            assertEquals(AuxiliaryCenterProblem.MOUNT_READ_ONLY, vm.auxiliaryCenterOffer()?.problem)
        }
        val sdk = vm.field<kotlinx.coroutines.sync.Mutex>("guideGainWriteMutex")
        sdk.lock()
        try {
            vm.disconnectGuideCamera()
            assertTrue(vm.field<Boolean>("guideClosing"))
            assertSame(guide, vm.guideCameraManager.activeCamera)
            assertTrue(guide.isCapturing.value)
        } finally { sdk.unlock() }
        waitFor { vm.guideCameraManager.activeCamera == null }
        assertFalse(guide.isCapturing.value)
    }

    @Test fun cancelledSequenceStopsOnlyItsOwnUnsettledGuideStart(): Unit = runBlocking {
        beginGuiding()
        vm.setGuideRunning(false)
        val hardware = com.indigo.mobileobservatory.ui.viewmodel.CameraSequenceHardware(vm)
        val first = launch(start = CoroutineStart.UNDISPATCHED) { hardware.guide(true) }
        // Inspect the synchronous owner before each cancellation. The UI mirror publishes separately.
        assertTrue(vm.sequenceGuideRunning)
        assertFalse(first.isCompleted)
        waitFor { vm.guideRunning.value }
        first.cancelAndJoin()
        assertFalse(vm.sequenceGuideRunning)
        waitFor { !vm.guideRunning.value }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { hardware.guide(true) }
        assertTrue(vm.sequenceGuideRunning)
        assertFalse(second.isCompleted)
        vm.setGuideRunning(false)
        assertFalse(vm.sequenceGuideRunning)
        vm.setGuideRunning(true)
        assertTrue(vm.sequenceGuideRunning)
        second.cancelAndJoin()
        assertTrue("The observer took ownership of a new run", vm.sequenceGuideRunning)
        waitFor { vm.guideRunning.value }
    }

    @Test fun guidingOnlyRestartsAfterFreshSelectionAndStableMeasurement(): Unit = runBlocking {
        beginGuiding()
        val lease = checkNotNull(vm.callSuspend("borrowAuxiliaryCenter", guide, true, null))
        try {
            assertFalse(vm.guideLocked())
            assertEquals(1_000_000f, guide.currentExposureUs, 0f)
            val recovery = async { lease.callSuspend("resumeGuiding") }
            waitFor { guide.currentExposureUs == 100_000f && guide.isCapturing.value }
            delay(150)
            assertFalse("Old-field measurements cannot confirm lock", recovery.isCompleted)
            withTimeout(5_000) {
                while (!recovery.isCompleted) {
                    deliver(newStar)
                    delay(100)
                }
            }
            assertEquals(true, recovery.await())
            assertFalse("Reservation must still inhibit pulses", vm.guideLocked())
        } finally { lease.callSuspend("release") }
        waitFor { vm.guideRunning.value && vm.guideReferenceStar.value == newStar }
        assertTrue(vm.guideLocked())
        assertTrue("A verified handoff must not start another wait", vm.sequenceGuideLocked())
        assertEquals(100_000f, guide.currentExposureUs, 0f)
        assertFalse(vm.guideCalibrating.value)
    }

    @Test fun unconfirmedPhysicalStopRevokesTheOfferAndBlocksGuideCommands(): Unit = runBlocking {
        val stale = requireNotNull(vm.auxiliaryCenterOffer())
        val module = vm.field<MountModule>("mountModule")
        module.markStopUnconfirmed()
        assertTrue(module.stopUnconfirmed())
        assertNotNull(requireNotNull(vm.auxiliaryCenterOffer()).problem)
        assertFalse(vm.startAuxiliaryCenter(stale, "M42", 5.58, -5.4, "J2000", null))
        vm.setGuideRunning(true)
        val warning = app.getString(com.indigo.mobileobservatory.R.string.aux_center_stop_unknown)
        waitFor { vm.guideStatus.value == warning }
        vm.startGuideCalibration()
        assertEquals(warning, vm.field<MutableStateFlow<String>>("_guideStatus").value)
        assertFalse(vm.guideRunning.value)
        assertFalse(vm.guideCalibrating.value)
        assertFalse(vm.mountMotionState.value.isActive)
    }

    @Test fun changedGuideCalibrationCannotIssueUnrequestedCalibrationPulses(): Unit = runBlocking {
        beginGuiding()
        val lease = checkNotNull(vm.callSuspend("borrowAuxiliaryCenter", guide, true, null))
        try {
            vm.setGuideReverseRa(!vm.guideReverseRa.value)
            assertEquals(false, lease.callSuspend("resumeGuiding"))
        } finally { lease.callSuspend("release") }
        assertFalse(vm.guideLocked())
        assertFalse(vm.guideCalibrating.value)
        assertEquals(100_000f, guide.currentExposureUs, 0f)
        assertTrue(guide.isCapturing.value)
    }

    @Test fun userStopDuringReselectionCancelsTheBorrowerAndSuppressesLateFrames(): Unit = runBlocking {
        beginGuiding()
        val entered = CompletableDeferred<Unit>()
        val borrower = launch {
            val lease = checkNotNull(vm.callSuspend("borrowAuxiliaryCenter", guide, true, null))
            try {
                entered.complete(Unit)
                lease.callSuspend("resumeGuiding")
            } finally { withContext(NonCancellable) { lease.callSuspend("release") } }
        }
        entered.await()
        waitFor { guide.currentExposureUs == 100_000f && guide.isCapturing.value }
        vm.setGuideRunning(false)
        borrower.join()
        assertTrue(borrower.isCancelled)
        repeat(5) { deliver(newStar) }
        assertFalse(vm.guideLocked())
        assertFalse(vm.guideRunning.value)
        assertNull(vm.field<Any?>("auxiliaryCenterLease"))
        assertTrue(guide.isCapturing.value)
    }
}
