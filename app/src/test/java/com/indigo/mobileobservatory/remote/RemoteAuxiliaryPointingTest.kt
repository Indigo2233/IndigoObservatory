package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astro.PushSolarBody
import com.indigo.mobileobservatory.remote.shared.AUXILIARY_POINTING
import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteAuxiliaryPointingTest {
    private val ready = RemoteCommand.StartAuxiliaryCenter(
        "rev", "M42", 5.5, -5.0, "J2000", null, false, null, true)

    @Test fun androidAndBrowserUseNewTypesAndPreserveRequestedAxisGoalAndConsent() {
        assertEquals(RemoteCapability.AUXILIARY_POINTING.wireName, AUXILIARY_POINTING)
        val cases = listOf(
            ready,
            ready.copy(frame = "JNOW", secondaryOnly = true, toleranceArcmin = 1.5, handoff = false),
            RemoteCommand.PushAuxiliary("r2", 2.0, -32.0, "J2000", PushSolarBody.Moon, false),
            RemoteCommand.SolveAuxiliary("r3")
        )
        for (request in cases) {
            val wire = RemoteCommandCodec.encode(request)
            assertFalse(wire.has("sync"))
            assertNotEquals("mount.precisionGoto.start", wire.getString("type"))
            assertEquals(request, RemoteCommandCodec.parseEnvelope(
                wire.put("commandId", "test-aux-0001").toString()).command)
        }
        assertEquals(ready, RemoteCommandCodec.parse(
            RemoteCommands.startAuxiliaryCenter("rev", "M42", 5.5, -5.0, "J2000",
                null, false, null, true).toString()))
        val old = RemoteCommands.startPrecisionGoto("M42", 5.5, -5.0).toString()
        assertTrue(RemoteCommandCodec.parse(old) is RemoteCommand.StartPrecisionGoto)
        rejected(JSONObject(old).put("source", "secondary"))
    }

    @Test fun mainCenterSettingsRoundTripAndUnexpectedOptionsAreRejected() {
        val settings = com.indigo.mobileobservatory.ui.screens.MainCenterSettings(
            2_000_000f, 30f, null, 500f, true
        )
        val command = RemoteCommand.StartPrecisionGoto("M42", 5.5, -5.0, "J2000", 2.0, settings)
        val wire = RemoteCommandCodec.encode(command)
        assertEquals(command, RemoteCommandCodec.parse(wire.toString()))
        rejected(RemoteCommandCodec.encode(command.copy(settings = null)).put("confirmed", true))
        rejected(RemoteCommandCodec.encode(command).put("settings", JSONObject.NULL))
        for ((key, value) in mapOf("focal" to -1, "gain" to 100_000, "blindFallback" to "false",
            "searchRadius" to 181, "exposureUs" to 0, "sync" to true)) {
            rejected(RemoteCommandCodec.encode(command).apply { getJSONObject("settings").put(key, value) })
        }
    }

    @Test fun solveTelemetryRequiresTheActiveOwnerEvenWhenAllSessionsSeeTheSameEpoch() = kotlinx.coroutines.runBlocking {
        val authority = RemoteControlAuthority(clock = { 0L })
        val control = RemoteSessionRole.CONTROL
        fun request(id: String, role: RemoteSessionRole, credential: String? = null) = RemoteRequestContext(
            id, role, RemoteClientKind.WEB, authority.observe(id, role, credential),
            checkControl = { authority.isActive(id, credential) }
        )
        val grant = authority.claim("first", control, "tab")
        val owner = request("first", control, grant.credential)
        val viewer = request("viewer", RemoteSessionRole.VIEW)
        val passive = request("first", control) // Same cookie, no control header.
        val slot = RemotePlateSolveSlot<String>(this)
        slot.start(owner, "RUNNING", false, solve = { "private.fits" }, onFailure = { "FAILED" })
        fun assertPrivate(expected: String) {
            assertEquals(expected, slot.state(owner))
            for (other in listOf(viewer, passive, owner.copy(role = RemoteSessionRole.VIEW))) {
                assertEquals(owner.control.epoch, other.control.epoch)
                assertNull(slot.state(other))
            }
        }
        assertPrivate("RUNNING")
        kotlinx.coroutines.yield()
        assertPrivate("private.fits")

        val next = authority.claim("second", control, "next", takeover = true)
        assertTrue(next.granted)
        // The old entry can still exist until the Host processes its lease-lost callback.
        assertNull(slot.state(owner))
        assertNull(slot.state(request("second", control, next.credential)))
    }

    @Test fun takeoverCancelsCaptureAndSuppressesLateResultsEvenBeforeLossNotification() = kotlinx.coroutines.runBlocking {
        val slot = RemotePlateSolveSlot<String>(this)
        val published = mutableListOf<String>()
        var epoch = 10L
        fun grant(id: Long) = RemoteRequestContext(
            "controller", RemoteSessionRole.CONTROL, RemoteClientKind.WEB,
            RemoteControlState(isController = true, epoch = id), checkControl = { id == epoch }
        )
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val cancelled = kotlinx.coroutines.CompletableDeferred<Unit>()
        slot.start(grant(10), "first", false, solve = {
            entered.complete(Unit)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }, onFailure = { "failed" }, onAccepted = { published += it })
        entered.await()
        epoch++
        assertNull(slot.state(grant(epoch)))
        slot.release(10)
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        slot.start(grant(epoch), "second", false, solve = {
            assertTrue(cancelled.isCompleted)
            epoch++ // Old callback has not been delivered yet.
            done.complete(Unit)
            "late"
        }, onFailure = { "failed" }, onAccepted = { published += it })
        done.await()
        slot.start(grant(epoch), "third", false, solve = { "accepted" },
            onFailure = { "failed" }, onAccepted = { published += it })
        slot.release(11)
        kotlinx.coroutines.yield()
        assertEquals(listOf("accepted"), published)
        assertEquals("accepted", slot.state(grant(epoch)))
    }

    @Test fun multipleTakeoversCannotBypassTheFirstCameraCleanup() = kotlinx.coroutines.runBlocking {
        val slot = RemotePlateSolveSlot<String>(this)
        var epoch = 1L
        fun grant(id: Long) = RemoteRequestContext(
            "controller", RemoteSessionRole.CONTROL, RemoteClientKind.WEB,
            RemoteControlState(isController = true, epoch = id), checkControl = { epoch == id })
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val acquired = kotlinx.coroutines.CompletableDeferred<Unit>()
        slot.start(grant(epoch), "a", false, solve = {
            entered.complete(Unit)
            try { kotlinx.coroutines.awaitCancellation() }
            finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { release.await() } }
        }, onFailure = { "failed" })
        entered.await()
        // Cancel B before its body can start, while A is still unwinding.
        slot.start(grant(++epoch), "b", false, solve = { error("obsolete") }, onFailure = { "failed" })
        slot.start(grant(++epoch), "c", false, solve = { acquired.complete(Unit); "ok" }, onFailure = { "failed" })
        try {
            repeat(3) { kotlinx.coroutines.yield() }
            assertFalse(acquired.isCompleted)
        } finally { release.complete(Unit) }
        kotlinx.coroutines.withTimeout(2_000) { acquired.await() }
        assertEquals("ok", slot.state(grant(epoch)))
    }

    @Test fun lostCaptureIsDiscardedBeforeTransientRegistration() = kotlinx.coroutines.runBlocking {
        val files = RemoteFileRepository(null, null)
        val temporary = org.junit.rules.TemporaryFolder()
        temporary.create()
        try {
            var active = true
            val request = RemoteRequestContext(
                "controller", RemoteSessionRole.CONTROL, RemoteClientKind.ANDROID,
                RemoteControlState(isController = true, epoch = 10), checkControl = { active }
            )
            val first = temporary.newFile("ready.fits")
            val accepted = files.registerSolveCapture(request, first)
            assertEquals(first.canonicalFile, files.find(accepted.id)?.file)
            val stale = temporary.newFile("stale.fits")
            active = false
            val error = runCatching { files.registerSolveCapture(request, stale) }.exceptionOrNull()
            assertEquals("control authority changed", error?.message)
            assertFalse(stale.exists())
            assertTrue(first.exists())
        } finally {
            temporary.delete()
        }
    }

    @Test fun malformedOrUnconfirmedSourcesNeverFallBackToPrimary() {
        fun request() = RemoteCommandCodec.encode(ready)
        for (field in listOf("revision", "axis", "confirmed", "frame", "goal", "handoff")) {
            rejected(request().apply { remove(field) })
        }
        rejected(request().put("axis", "secondary"))
        rejected(request().put("axis", "unknown"))
        rejected(request().put("goal", "UNKNOWN"))
        rejected(request().put("goal", "PRECISION"))
        rejected(request().put("confirmed", false))
        rejected(request().put("handoff", "true"))
        rejected(request().put("revision", ""))
        rejected(request().put("frame", "B1950"))
        rejected(request().put("solarBody", "Sun"))
        rejected(request().put("sync", true))
        rejected(request().put("trustedEvidence", JSONObject()))
        rejected(JSONObject(RemoteCommands.solveAuxiliary("x").toString()).put("raHours", 0))
    }

    private fun rejected(body: JSONObject) {
        assertThrows(IllegalArgumentException::class.java) { RemoteCommandCodec.parse(body.toString()) }
    }

    @Test fun opaqueRevisionIsStableOnlyForUnchangedInputsInTheSameGrant() {
        val tokens = RemotePointingRevision<Pair<Long, String>>()
        val token = tokens.revision(1L to "guide")
        assertEquals(token, tokens.revision(1L to "guide"))
        assertNotEquals(token, tokens.revision(1L to "replacement"))
        assertNotEquals(token, tokens.revision(1L to "guide"))
        val changed = tokens.revision(2L to "guide")
        assertNotEquals(token, changed)
        tokens.clear()
        assertNotEquals(changed, tokens.revision(2L to "guide"))
    }

    @Test fun nativeClientNegotiatesSourceAndMirrorsProgressOnlyForConnectedController() {
        fun snapshot(controller: Boolean, capability: String = AUXILIARY_POINTING) =
            RemoteClientHttpSession.parseState("""{
                "role":"control","control":{"held":true,"isController":$controller,"epoch":2},
                "protocol":{"capabilities":["$capability","plate.solve"]},
                "mount":{"state":"Connected","auxiliary":{"camera":"guide","revision":"r",
                    "primary":{"eyepiece":true,"handoff":false}},
                    "precisionGoto":{"phase":"SOLVING","auxiliary":{"id":"attempt-3",
                    "name":"Moon","raHours":8.0,"decDegrees":-13.0,"frame":"J2000",
                    "solarBody":"Moon","secondaryOnly":false,"eyepiece":true,"handoff":false,
                    "uncertaintyArcmin":1.2}}},
                "host":{"plateSolve":{"sequence":2,"auxiliaryCamera":"guide",
                    "hints":{"focalLengthMm":450.0},"auxiliaryHints":{"focalLengthMm":120.0},"primaryEstimate":{
                    "raDeg":120.0,"decDeg":-13.2,"uncertaintyDeg":0.02,"utcMs":7}}}
            }""").toClientState("localhost")

        val state = snapshot(true)
        val progress = com.indigo.mobileobservatory.ui.viewmodel.remotePrecisionGotoProgress(state)
        assertEquals("r", state.mount.auxiliary?.revision)
        assertEquals(PushSolarBody.Moon, progress.auxiliary?.solarBody)
        assertEquals("attempt-3", progress.auxiliary?.id)
        assertEquals(1.2, progress.uncertaintyArcmin)
        assertEquals(120.0, state.host.plateSolve.primaryEstimate?.raDeg)
        assertEquals(120.0, state.host.plateSolve.hints.focalLengthMm)
        for (blocked in listOf(snapshot(false), snapshot(true, "plate.solve"))) {
            assertNull(blocked.mount.auxiliary)
            assertNull(blocked.mount.auxiliaryProgress)
            assertNull(blocked.host.plateSolve.primaryEstimate)
        }
        val offline = state.copy(phase = RemoteClientPhase.RECONNECTING)
        assertNull(com.indigo.mobileobservatory.ui.viewmodel.remotePrecisionGotoProgress(offline).auxiliary)
    }

    @Test fun viewAndRevokedControlSeeNoAuxiliaryData() {
        val body = """{"ok":true,"mount":{"auxiliary":{"revision":"private-setup"},
            "precisionGoto":{"auxiliary":{"id":"private-task"}}},
            "host":{"plateSolve":{"auxiliaryCamera":"private-camera","pushSample":{"altDeg":9}}}}"""
        for (role in RemoteSessionRole.entries) {
            val context = RemoteRequestContext("s", role, RemoteClientKind.WEB, RemoteControlState())
            val public = projectRemoteStatus(body, context, false)
            assertFalse(public.contains("private-"))
            assertFalse(public.contains("auxiliary"))
            assertFalse(public.contains("pushSample"))
        }
    }
}
