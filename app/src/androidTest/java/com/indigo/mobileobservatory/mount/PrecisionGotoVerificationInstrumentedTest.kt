package com.indigo.mobileobservatory.mount

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.pointing.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/** Real module/runner/protocol, talking only to a loopback fake mount; never physical hardware. */
class PrecisionGotoVerificationInstrumentedTest {
    private class TestApplication(base: Context) : Application() {
        private val prefix = "mount-test-${System.nanoTime()}-"
        init { attachBaseContext(base) }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences(prefix + name, mode)
    }
    internal class LoopbackMount : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        val events = Collections.synchronizedList(mutableListOf<String>())
        @Volatile var followSlews = false
        @Volatile var raReply = "10:00:00#"
        @Volatile var decReply = "+20*00:00#"
        private val abortReceived = CompletableDeferred<Unit>()
        suspend fun awaitAbortReceived() = withTimeout(5000) { abortReceived.await() }
        @Volatile private var client: Socket? = null
        private val worker = Thread {
            runCatching {
                val socket = server.accept().also { client = it }
                val input = socket.getInputStream(); val output = socket.getOutputStream(); val command = StringBuilder()
                var pendingRa = raReply
                var pendingDec = decReply
                while (!socket.isClosed) {
                    val value = input.read(); if (value < 0) break
                    command.append(value.toChar())
                    if (value.toChar() != '#') continue
                    val text = command.toString(); command.clear(); events += text
                    if (text == ":Q#") abortReceived.complete(Unit)
                    val reply = when {
                        text == ":GR#" -> raReply
                        text == ":GD#" -> decReply
                        text == ":GVP#" -> "WF test mount#"
                        text == ":Gt#" || text == ":Gg#" -> "+30*00:00#"
                        followSlews && text.startsWith(":Sr") -> { pendingRa = text.removePrefix(":Sr"); "1" }
                        followSlews && text.startsWith(":Sd") -> { pendingDec = text.removePrefix(":Sd"); "1" }
                        followSlews && text == ":MS#" -> { raReply = pendingRa; decReply = pendingDec; "0" }
                        text.startsWith(":Sr") || text.startsWith(":Sd") || text == ":Te#" || text == ":Td#" -> "1"
                        text == ":MS#" -> "0"
                        text == ":CM#" -> "Coordinates matched#"
                        else -> ""
                    }
                    if (reply.isNotEmpty()) { output.write(reply.toByteArray()); output.flush() }
                }
            }
        }.apply { isDaemon = true; start() }
        suspend fun connect(module: MountModule) {
            module.setMountTransport(MountTransportType.TCP)
            module.setMountProtocol(MountProtocolType.LX200_ONSTEP)
            module.setMountHost("127.0.0.1")
            module.setMountPort(port.toString())
            module.connectMount()
            withTimeout(8000) { module.mountConnectionState.first { it is MountConnectionState.Connected } }
        }
        override fun close() { runCatching { client?.close() }; server.close(); worker.join(1000) }
    }
    /** Holds scheduled operation bodies while letting an explicitly posted STOP run first. */
    private class PausableDispatcher : CoroutineDispatcher() {
        private val lock = Any()
        private var paused = false
        private val pending = ArrayDeque<Pair<CoroutineContext, Runnable>>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val held = synchronized(lock) {
                if (paused) { pending.addLast(context to block); true } else false
            }
            if (!held) Dispatchers.Default.dispatch(context, block)
        }
        fun pause() { synchronized(lock) { paused = true } }
        fun runPosted(action: () -> Unit) {
            val posted = synchronized(lock) {
                check(paused)
                action()
                pending.removeLast()
            }
            posted.second.run()
        }
        fun resume() {
            val held = synchronized(lock) {
                paused = false
                pending.toList().also { pending.clear() }
            }
            held.forEach { (context, block) -> Dispatchers.Default.dispatch(context, block) }
        }
    }
    internal suspend fun withMount(
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        block: suspend (MountModule, LoopbackMount) -> Unit
    ) {
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val application = TestApplication(ApplicationProvider.getApplicationContext())
        LoopbackMount().use { fake ->
            val module = MountModule(application, scope)
            try {
                fake.connect(module)
                block(module, fake)
            } finally { module.cancelJobs(); module.closeController(); scope.cancel() }
        }
    }

    /** Independent training/validation fields and a private, per-test calibration registry. */
    private class GuideReplay(id: String) {
        val site = ObserverSite(30.0, -30.0)
        private val source = OpticalIdentity("guide-only", "sensor", "secondary")
        private val geometry = CameraGeometry(1280, 960, parity = ImageParity.NORMAL, intrinsicsFingerprint = "finder")
        private val stars = listOf(120 to 90, 900 to 75, 850 to 690, 540 to 610, 350 to 200, 770 to 370)
            .map { (x, y) -> OpticalStarPsf(x.toDouble(), y.toDouble(), 1.0, .8, 20.0, 1000.0) }
        private val repository = PointingRepository(object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getFilesDir() = File(cacheDir, id)
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("$id-$name", mode)
        })
        private val calibration: OpticalCalibration

        init {
            // A centered eyepiece star lies 30' south of each guide field center.
            val pairs = listOf(100.0, 170.0).mapIndexed { index, ra ->
                val guide = group("pair-$index", SkyDirection(ra, 20.0), 10_000L + index * 5000, tracking = true)
                val star = OpticalObservation("star-$index", primaryTelescopeAxis, guide.observation.stamp,
                    SkyDirection(ra, 19.5), null, null, 0.06, OpticalObservationKind.CENTERED_STAR)
                ReferencePairing.pair(guide.observation, star, site, true, 0.01, guide.stability)
            }
            calibration = OpticalCalibrationFitter.fit(pairs.first(), pairs.last())
            repository.saveValidated(calibration, pairs)
            check(repository.auxiliaryRelationship(source.deviceId) == calibration)
        }

        private fun group(
            id: String, center: SkyDirection, end: Long, tracking: Boolean,
            utcEnd: Long = 1_700_000_000_000 + end
        ): AuxiliaryStableReference {
            val frames = (0L..2L).map { i ->
                val start = end - (3 - i) * 500
                OpticalFrameStability(i, start, start + 500, 500, end, 1280, 960, stars)
            }
            val samples = frames.map { frame ->
                val stamp = ObservationStamp(utcEnd - (end - frame.exposureMidpointMs), frame.exposureMidpointMs, 500, 0)
                val observation = OpticalObservation(
                    "$id-${frame.frameId}", source, stamp, center, SkyPose.fromSolution(center, 0.0),
                    geometry, 0.01, OpticalObservationKind.AUXILIARY_PLATE, plateScaleDegPerPixel = .0005
                )
                OpticalStabilitySample(observation, stars, frame.startElapsedMs, frame.endElapsedMs, end, frame.frameId)
            }
            val evidence = OpticalPairStabilityEvidence(samples, frames, 0.01, site, tracking)
            val observation = samples.last().observation
            evidence.validate(observation, samples.first().observation)
            return AuxiliaryStableReference(observation, evidence)
        }

        fun beforeSlew() {
            check(repository.directObservations.value.isNotEmpty())
            val previous = repository.captureRevision("secondary")
            repository.invalidateCurrentDirections()
            check(!repository.isCurrent(previous) && repository.isSameInstallation(previous))
        }

        suspend fun capture(index: Int, guideDec: Double, tracking: Boolean): AuxiliaryAxisMeasurement {
            check(repository.directObservations.value.isEmpty())
            delay(1_500) // All three 500 ms exposures start after the settling callback.
            val end = SystemClock.elapsedRealtime()
            val utcEnd = System.currentTimeMillis()
            val center = SkyDirection(150.0, guideDec, SkyEpoch.JNOW).j2000(utcEnd - 250)
            val reference = group("guide-$index", center, end, tracking, utcEnd)
            check(reference.stability.solvedSamples.all { calibration.isIndependentReading(it.observation) })
            repository.recordDirectObservation(reference.observation)
            return AuxiliaryAxisMeasurement(reference, checkNotNull(repository.projectAuxiliary(reference, calibration)))
        }
    }

    /**
     * Replay solved guide fields through the installed optical relationship. The main telescope
     * is fixed 30' south of the guide camera. Input centers are specified independently of the
     * readback and the correction under test.
     */
    private fun auxiliarySession(
        module: MountModule,
        fake: LoopbackMount,
        guideDecs: List<Double>,
        toleranceArcmin: Double? = null,
        handoff: Boolean = false,
        relock: Boolean = true,
        beforeCapture: suspend (Int) -> Unit = {}
    ): AuxiliaryCenterSession {
        val task = AuxiliaryCenterTask(
            id = "aux-${System.nanoTime()}", name = "Guide replay", raHours = 10.0, decDeg = 20.0,
            frame = "JNOW", toleranceArcmin = toleranceArcmin, solarBody = null,
            eyepiece = true, handoff = handoff
        )
        val replay = GuideReplay(task.id)
        var pass = 0
        fake.followSlews = true
        return AuxiliaryCenterSession(
            task, module.modelRevision.value, replay.site, eyepieceFovDeg = 1.0,
            prepare = { fake.events += if (handoff) "pause-guide" else "prepare" },
            validate = { check(module.motionState.value.ownerToken == task.id) },
            measure = { tracking ->
                val index = pass++
                fake.events += "aux-$index"
                beforeCapture(index)
                replay.capture(index, guideDecs[index], tracking.enabled == true)
            },
            restoreGuiding = { fake.events += "relock"; relock },
            release = { fake.events += "release" },
            beforeSlew = replay::beforeSlew
        )
    }

    private suspend fun MountModule.awaitAuxiliaryResult(session: AuxiliaryCenterSession) = withTimeout(25_000) {
        val result = precisionGotoProgress.first { it.auxiliary == session.task && !it.isActive }
        motionState.first { !it.isActive }
        result
    }

    private fun LoopbackMount.auxiliaryTrace() = synchronized(events) {
        events.filter { it in listOf("prepare", "pause-guide", "relock", "release", ":MS#", ":CM#") ||
            it.startsWith("aux-") || it.startsWith(":Sd") || it.startsWith(":Mg") }
    }

    @Test fun auxiliaryCenterCorrectsMainAxisAndRechecksAfterSlewWithoutSyncOrGuiding() = runBlocking {
        withMount { module, fake ->
            val session = auxiliarySession(module, fake, guideDecs = listOf(20.0, 20.0, 20.5))
            assertTrue(module.pointingCapabilities.value.sync)
            assertTrue(module.startAuxiliaryCenter(session))
            val result = module.awaitAuxiliaryResult(session)
            assertEquals(result.message, PrecisionGotoPhase.SUCCEEDED, result.phase)
            assertEquals(2, result.iteration)
            assertEquals(20.0, requireNotNull(result.solvedDecDeg), 0.001)
            assertEquals(0.0, requireNotNull(result.errorArcmin), 0.15)
            // Generic LX200 reports unknown tracking. Charge drift since the final 500 ms frame midpoint.
            val elapsed = SystemClock.elapsedRealtime() - requireNotNull(session.last).stamp.elapsedMidpointMs
            assertTrue(requireNotNull(result.uncertaintyArcmin) in 6.062999..(6.000001 + elapsed * 0.000252))
            assertEquals(10.0, MountProtocolCodec.parseLx200Coordinates(fake.raReply, fake.decReply).raHours, 0.001)
            assertEquals("guide-2-2", session.last?.observation?.id)
            assertEquals(listOf(
                "prepare", "aux-0", ":Sd+20*00:00#", ":MS#", "aux-1",
                ":Sd+20*30:00#", ":MS#", "aux-2", "release"
            ), fake.auxiliaryTrace())
            assertNull(module.fieldSyncFields.value)
        }
    }

    @Test fun auxiliaryCenterLeavesAlignedMainAxisAloneWhenGuideCenterIsOffTarget() = runBlocking {
        withMount { module, fake ->
            val session = auxiliarySession(module, fake, guideDecs = listOf(20.5, 20.5))
            assertTrue(module.startAuxiliaryCenter(session))
            val result = module.awaitAuxiliaryResult(session)
            assertEquals(result.message, PrecisionGotoPhase.SUCCEEDED, result.phase)
            assertEquals(1, result.iteration)
            assertEquals(listOf("prepare", "aux-0", ":Sd+20*00:00#", ":MS#", "aux-1", "release"),
                fake.auxiliaryTrace())
        }
    }

    @Test fun auxiliaryReadOnlyAndRevokedModelRevisionBothPreventCaptureAndSlew() = runBlocking {
        withMount { module, fake ->
            val old = auxiliarySession(module, fake, guideDecs = emptyList())
            module.setMountAccessMode(MountAccessMode.READ_ONLY)
            assertTrue(module.pointingCapabilities.value.readCoordinates)
            assertFalse(module.pointingCapabilities.value.goto)
            val readOnly = auxiliarySession(module, fake, guideDecs = emptyList())
            assertFalse(module.startAuxiliaryCenter(readOnly))
            module.setMountAccessMode(MountAccessMode.READ_WRITE)
            assertTrue(module.pointingCapabilities.value.goto)
            assertNotEquals(old.revision, module.modelRevision.value)
            assertFalse(module.startAuxiliaryCenter(old))
            assertTrue(fake.auxiliaryTrace().isEmpty())
        }
    }

    @Test fun auxiliaryCenterRejectsUnattainablePrecisionBeforeSlewing() = runBlocking {
        withMount { module, fake ->
            val session = auxiliarySession(module, fake, guideDecs = listOf(20.5), toleranceArcmin = 1.0)
            assertTrue(module.startAuxiliaryCenter(session))
            val result = module.awaitAuxiliaryResult(session)
            assertEquals(PrecisionGotoPhase.FAILED, result.phase)
            val context = ApplicationProvider.getApplicationContext<Context>()
            assertEquals(context.getString(R.string.aux_center_uncertain, 6.0), result.message)
            assertEquals(listOf("prepare", "aux-0", "release"), fake.auxiliaryTrace())
            assertEquals(MountConnectionState.Connected, module.mountConnectionState.value)
        }
    }

    @Test fun auxiliaryStopDuringExposureReleasesBorrowedCameraWithoutRelockOrCorrection() = runBlocking {
        withMount { module, fake ->
            val capturing = CompletableDeferred<Unit>()
            val session = auxiliarySession(module, fake, guideDecs = listOf(20.0, 20.0), handoff = true) { pass ->
                if (pass == 1) {
                    capturing.complete(Unit)
                    awaitCancellation()
                }
            }
            assertTrue(module.startAuxiliaryCenter(session))
            withTimeout(15_000) { capturing.await() }
            assertTrue(module.motionState.value.showsGlobalStop)
            module.stopMountMotion()
            val result = module.awaitAuxiliaryResult(session)
            assertEquals(PrecisionGotoPhase.CANCELLED, result.phase)
            fake.awaitAbortReceived()
            assertEquals(listOf("pause-guide", "aux-0", ":Sd+20*00:00#", ":MS#", "aux-1", "release"),
                fake.auxiliaryTrace())
        }
    }

    @Test fun auxiliaryCenterReportsFailedGuideRelockSeparatelyFromOpticalSuccess() = runBlocking {
        withMount { module, fake ->
            val session = auxiliarySession(module, fake, guideDecs = listOf(20.5, 20.5), handoff = true, relock = false)
            assertTrue(module.startAuxiliaryCenter(session))
            val result = module.awaitAuxiliaryResult(session)
            assertEquals(result.message, PrecisionGotoPhase.SUCCEEDED, result.phase)
            val context = ApplicationProvider.getApplicationContext<Context>()
            val reached = context.getString(R.string.aux_center_in_view,
                requireNotNull(result.errorArcmin), requireNotNull(result.uncertaintyArcmin))
            assertEquals(context.getString(R.string.aux_center_lost_guide, reached), result.message)
            assertEquals(listOf("pause-guide", "aux-0", ":Sd+20*00:00#", ":MS#", "aux-1", "relock", "release"),
                fake.auxiliaryTrace())
        }
    }

    @Test fun syncSuccessRequiresAnotherOpticalExposureNotMatchingReadback() = runBlocking {
        withMount { module, fake ->
            val captures = AtomicInteger()
            assertTrue(module.startPrecisionGoto("test", 10.0, 20.0) {
                val count = captures.incrementAndGet(); fake.events += "optical-$count"; MountCoordinates(10.0, 20.0)
            })
            val final = withTimeout(12000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.SUCCEEDED || it.phase == PrecisionGotoPhase.FAILED } }
            assertEquals(final.message, PrecisionGotoPhase.SUCCEEDED, final.phase)
            assertEquals(2, captures.get())
            assertTrue(fake.events.indexOf(":CM#") in (fake.events.indexOf("optical-1") + 1) until fake.events.indexOf("optical-2"))
        }
    }
    @Test fun wrongOpticalResultAfterSyncFailsEvenWhenMountReadbackIsExactlyTarget() = runBlocking {
        withMount { module, _ ->
            val captures = AtomicInteger()
            assertTrue(module.startPrecisionGoto("test", 10.0, 20.0) {
                if (captures.incrementAndGet() == 1) MountCoordinates(10.0, 20.0) else MountCoordinates(10.0, 22.0)
            })
            val final = withTimeout(12000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.SUCCEEDED || it.phase == PrecisionGotoPhase.FAILED } }
            assertEquals(PrecisionGotoPhase.FAILED, final.phase)
            assertEquals(2, captures.get())
        }
    }
    @Test fun fieldDifferentialCenterNeverWritesEvenOnWritableMount() = runBlocking {
        withMount { module, fake ->
            val captures = AtomicInteger()
            val request = FieldMountRequest(FieldMountAction.OFFSET_CENTER, module.modelRevision.value)
            assertTrue(module.startPrecisionGoto("offset", 10.0, 20.0, fieldRequest = request) {
                // The second command should be offset from the reported position by two arcminutes.
                if (captures.incrementAndGet() == 1) {
                    MountCoordinates(10.0, 20.0 - 2.0 / 60.0)
                } else MountCoordinates(10.0, 20.0)
            })
            val final = withTimeout(20_000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.SUCCEEDED || it.phase == PrecisionGotoPhase.FAILED } }
            assertEquals(final.message, PrecisionGotoPhase.SUCCEEDED, final.phase)
            assertEquals(2, captures.get())
            assertEquals(2, fake.events.count { it == ":MS#" })
            assertTrue(fake.events.contains(":Sd+20*02:00#"))
            assertFalse(fake.events.contains(":CM#"))
        }
    }

    @Test fun fieldSyncRequiresConfirmationThenNewTargetReportsUncorrectedIndependentResidual() = runBlocking {
        withMount { module, fake ->
            val sync = FieldMountRequest(FieldMountAction.SYNC_CENTER, module.modelRevision.value)
            assertFalse(module.startPrecisionGoto("first", 10.0, 20.0, fieldRequest = sync) { error("unexpected exposure") })
            assertFalse(fake.events.contains(":MS#"))
            val captures = AtomicInteger()
            assertTrue(module.startPrecisionGoto("first", 10.0, 20.0, fieldRequest = sync.copy(initializationConfirmed = true)) {
                captures.incrementAndGet()
                MountCoordinates(10.0, 20.0)
            })
            withTimeout(15_000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.SUCCEEDED } }
            withTimeout(1_000) { module.motionState.first { !it.isActive } }
            assertEquals(2, captures.get())
            val verify = FieldMountRequest(FieldMountAction.CHECK_POINTING, module.modelRevision.value)
            assertFalse(module.startPrecisionGoto("alias", 10.0, 20.0, fieldRequest = verify) { error("unexpected exposure") })
            fake.decReply = "+25*00:00#"
            assertTrue(module.startPrecisionGoto("other", 10.0, 25.0, fieldRequest = verify) {
                captures.incrementAndGet()
                MountCoordinates(10.0, 25.2)
            })
            val result = withTimeout(15_000) { module.precisionGotoProgress.first { it.targetName == "other" && it.phase == PrecisionGotoPhase.FAILED } }
            assertEquals(12.0, requireNotNull(result.errorArcmin), 1e-6)
            assertEquals(3, captures.get())
            assertEquals(2, fake.events.count { it == ":MS#" })
            assertEquals(1, fake.events.count { it == ":CM#" })
            assertEquals(MountConnectionState.Connected, module.mountConnectionState.value)
        }
    }

    @Test fun expiredConfirmationRechecksOpticsBeforeAnyMotionOrSync() = runBlocking {
        withMount { module, fake ->
            val request = FieldMountRequest(FieldMountAction.SYNC_CENTER, module.modelRevision.value,
                initializationConfirmed = true, referenceValidUntilElapsedMs = 0)
            assertTrue(module.startPrecisionGoto("clouds", 10.0, 20.0, fieldRequest = request) {
                assertTrue(module.motionState.value.showsGlobalStop)
                error("clouds")
            })
            withTimeout(5_000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.FAILED } }
            assertFalse(fake.events.contains(":MS#"))
            assertFalse(fake.events.contains(":CM#"))
            assertNull(module.fieldSyncFields.value)
        }
    }

    @Test fun lunarPointingUsesLocalEphemerisAtExposureRatherThanAtTargetSelectionOrSolveDelivery() = runBlocking {
        withMount { module, fake ->
            val moon = FieldMountMovingTarget(com.indigo.mobileobservatory.astro.PushSolarBody.Moon,
                com.indigo.mobileobservatory.astro.ObserverSite(1.35, 103.82))
            // Inject a different exposure epoch so using the command/solve time cannot pass the test.
            val exposure = System.currentTimeMillis() - 6 * 60 * 60 * 1000L
            val actual = moon.at(exposure)
            val request = FieldMountRequest(FieldMountAction.OFFSET_CENTER, module.modelRevision.value, movingTarget = moon)
            assertTrue(module.startPrecisionGoto("Moon", 10.0, 20.0, maxIterations = 1, fieldRequest = request,
                fieldExposureMidpoint = { exposure }) { actual })
            val final = withTimeout(16_000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.SUCCEEDED || it.phase == PrecisionGotoPhase.FAILED } }
            assertEquals(final.message, PrecisionGotoPhase.SUCCEEDED, final.phase)
            assertEquals(0.0, requireNotNull(final.errorArcmin), .001)
            assertEquals(1, fake.events.count { it == ":MS#" })
            assertFalse(fake.events.contains(":CM#"))
        }
    }
    @Test fun stopCancelsPostSyncVerificationAndNeverLeavesAnActiveOrSuccessfulTask() = runBlocking {
        withMount { module, fake ->
            val captures = AtomicInteger(); val verifying = CompletableDeferred<Unit>(); val cancelled = CompletableDeferred<Unit>()
            assertTrue(module.startPrecisionGoto("test", 10.0, 20.0) {
                if (captures.incrementAndGet() > 1) {
                    verifying.complete(Unit)
                    try { awaitCancellation() } finally { cancelled.complete(Unit) }
                }
                MountCoordinates(10.0, 20.0)
            })
            withTimeout(12000) { verifying.await() }
            assertTrue(module.motionState.value.showsGlobalStop)
            module.stopMountMotion()
            withTimeout(5000) { cancelled.await(); module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.CANCELLED } }
            assertFalse(module.precisionGotoProgress.value.isActive)
            fake.awaitAbortReceived()
            assertTrue(fake.events.contains(":Q#"))
        }
    }

    @Test fun precisionExposureWaitsForThreeSecondsOfSettling() = runBlocking {
        withMount { module, _ ->
            val settlingAt = CompletableDeferred<Long>()
            val observing = launch(start = CoroutineStart.UNDISPATCHED) {
                module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.SETTLING }
                settlingAt.complete(android.os.SystemClock.elapsedRealtime())
            }
            val captured = CompletableDeferred<Long>()
            assertTrue(module.startPrecisionGoto("settling", 10.0, 20.0) {
                captured.complete(android.os.SystemClock.elapsedRealtime())
                awaitCancellation()
            })
            try {
                val time = withTimeout(15_000) { captured.await() }
                assertTrue("Exposure started before a three-second quiet period", time - settlingAt.await() >= 3000)
            } finally {
                module.stopMountMotion()
                withTimeout(5000) { module.motionState.first { !it.isActive } }
                observing.cancelAndJoin()
            }
        }
    }

    @Test fun stopDuringTheFirstSolveKillsItsNativeProcessAndPreventsFurtherSlews() = runBlocking {
        withMount { module, fake ->
            val entered = CompletableDeferred<Process>()
            val cancelled = CompletableDeferred<Unit>()
            val captures = AtomicInteger()
            assertTrue(module.startPrecisionGoto("cancel solver", 10.0, 20.0) {
                captures.incrementAndGet()
                val process = ProcessBuilder("/system/bin/sleep", "300").start()
                entered.complete(process)
                try {
                    com.indigo.mobileobservatory.astrometry.awaitSolverProcess(process, 360_000)
                    error("Unexpected solver completion")
                } finally { cancelled.complete(Unit) }
            })
            val process = withTimeout(15_000) { entered.await() }
            try {
                assertEquals(PrecisionGotoPhase.SOLVING, module.precisionGotoProgress.value.phase)
                module.stopMountMotion()
                withTimeout(3000) { cancelled.await() }
                assertTrue(process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS))
                withTimeout(5000) { module.precisionGotoProgress.first { it.phase == PrecisionGotoPhase.CANCELLED } }
                assertEquals(1, captures.get())
                assertEquals(1, fake.events.count { it == ":MS#" })
            } finally { process.destroyForcibly() }
        }
    }

    @Test fun automaticCalibrationKeepsStopDuringEachCaptureAndNeverWritesSync() = runBlocking {
        withMount { module, fake ->
            withTimeout(15_000) {
                module.runCalibrationMotion { slew ->
                    repeat(2) { sample ->
                        slew("sample-$sample", MountCoordinates(10.0, 20.0))
                        assertTrue(module.motionState.value.showsGlobalStop)
                        assertNotNull(module.motionState.value.ownerToken)
                        fake.events += "calibration-capture-$sample"
                    }
                }
                module.motionState.first { !it.isActive }
            }
            assertEquals(2, fake.events.count { it == ":MS#" })
            assertFalse(fake.events.contains(":CM#"))
            assertTrue(fake.events.indexOf("calibration-capture-0") < fake.events.indexOf("calibration-capture-1"))
        }
    }
    @Test fun automaticCalibrationAcquisitionFailureStopsBeforeTheNextGoto() = runBlocking {
        withMount { module, fake ->
            try {
                withTimeout(15_000) {
                    module.runCalibrationMotion { slew ->
                        repeat(2) { sample ->
                            slew("sample-$sample", MountCoordinates(10.0, 20.0))
                            throw IllegalStateException("No independent optical observation")
                        }
                    }
                }
                fail("Acquisition failure was swallowed")
            } catch (expected: IllegalStateException) {
                assertEquals("No independent optical observation", expected.message)
            }
            withTimeout(5000) { module.motionState.first { !it.isActive } }
            assertEquals(1, fake.events.count { it == ":MS#" })
            fake.awaitAbortReceived()
            assertTrue(fake.events.contains(":Q#"))
            assertFalse(fake.events.contains(":CM#"))
        }
    }
    @Test fun stopCancelsAutomaticCalibrationAcquisitionAndPreventsAllFollowingGoto() = runBlocking {
        withMount { module, fake ->
            val acquiring = CompletableDeferred<Unit>(); val cancelled = CompletableDeferred<Unit>()
            val task = launch {
                module.runCalibrationMotion { slew ->
                    slew("training", MountCoordinates(10.0, 20.0))
                    acquiring.complete(Unit)
                    try { awaitCancellation() } finally { cancelled.complete(Unit) }
                    @Suppress("UNREACHABLE_CODE")
                    slew("verification", MountCoordinates(10.0, 20.0))
                }
            }
            withTimeout(12_000) { acquiring.await() }
            assertTrue(module.motionState.value.showsGlobalStop)
            module.stopMountMotion()
            withTimeout(5000) { cancelled.await(); task.join(); module.motionState.first { !it.isActive } }
            assertEquals(1, fake.events.count { it == ":MS#" })
            fake.awaitAbortReceived()
            assertTrue(fake.events.contains(":Q#"))
            assertFalse(fake.events.contains(":CM#"))
        }
    }

    @Test fun stopBeforeAutomaticCalibrationBodyStartsCancelsItsCallerWithoutHanging() = runBlocking {
        val dispatcher = PausableDispatcher()
        withMount(dispatcher) { module, fake ->
            var bodyRan = false
            dispatcher.pause()
            try {
                val caller = async(start = CoroutineStart.UNDISPATCHED) {
                    module.runCalibrationMotion { bodyRan = true }
                }
                assertNotNull(module.motionState.value.ownerToken)
                assertFalse(bodyRan)
                dispatcher.runPosted { module.stopMountMotion() }
                fake.awaitAbortReceived()
                dispatcher.resume()
                withTimeout(5000) { caller.join(); module.motionState.first { !it.isActive } }
                assertTrue(caller.isCancelled)
                assertFalse(bodyRan)
                // One controller abort intentionally sends an immediate emergency Q, then a
                // synchronized Q after draining pending replies. Runner exactly-once ownership
                // is asserted separately with a delayed abort callback in MountMotionRunnerTest.
                withTimeout(5000) { while (fake.events.count { it == ":Q#" } < 2) delay(10) }
                assertEquals(2, fake.events.count { it == ":Q#" })
                assertFalse(fake.events.contains(":MS#"))
                assertFalse(fake.events.contains(":CM#"))
            } finally { dispatcher.resume() }
        }
    }
}
