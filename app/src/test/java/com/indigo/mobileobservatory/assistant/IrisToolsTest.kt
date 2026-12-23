package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.catalog.DemoCatalog
import com.indigo.mobileobservatory.sequence.parseNinaSequence
import com.indigo.mobileobservatory.sequence.plannedFrames
import com.indigo.mobileobservatory.sequence.toJson
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import com.indigo.mobileobservatory.ui.navigation.ObservatoryWorkspace
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.iris.capability.IrisApplicationFeatureIds
import com.indigo.mobileobservatory.iris.capability.IrisObservatoryResourceIds
import com.indigo.mobileobservatory.iris.capability.IrisResolvedComputationResource
import com.indigo.mobileobservatory.iris.capability.IrisValue
import com.indigo.mobileobservatory.ui.navigation.ObservatorySettingsSection
import java.time.Instant
import java.time.ZoneId

class IrisToolsTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-10T06:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val store = object : IrisDraftStore {
        val saved = mutableMapOf<String, IrisDraft>()
        override fun migrateLegacyDraft() = Unit
        override fun save(topicId: String, draft: IrisDraft) { saved[topicId] = draft }
    }

    private fun tools(site: ObserverSite? = null, sequence: Boolean = false) =
        IrisTools(DemoCatalog, store, { site }, { "label-$it" }, clock, sequence)

    @Test fun stateReadsAreLazyScopedAndDoNotChangeDraftsOrOfferDeviceActions() = runBlocking {
        val reads = mutableListOf<IrisStateScope>()
        val tools = IrisTools(DemoCatalog, store, { null }, { "label" }, clock, false) { scope ->
            reads += scope
            if (scope == IrisStateScope.REMOTE) "remote=host_running" else "exposure_ms=30000"
        }
        assertTrue(tools.definitions().any { it.name == "read_state" })
        assertTrue(reads.isEmpty())
        for (args in listOf(JSONObject(), JSONObject().put("scope", "ALL"),
                JSONObject().put("scope", "CAPTURE").put("command", "start"))) {
            assertTrue(tools.call("read_state", args, "topic").output.has("error"))
        }
        assertTrue(reads.isEmpty())
        val result = tools.call("read_state", JSONObject().put("scope", "CAPTURE"), "topic")
        assertEquals(listOf(IrisStateScope.CAPTURE), reads)
        assertEquals("exposure_ms=30000", result.output.getString("state"))
        assertTrue(result.actions.isEmpty())
        assertTrue(store.saved.isEmpty())
        assertEquals("remote=host_running", tools.call("read_state", JSONObject().put("scope", "REMOTE"), "topic").output.getString("state"))
        assertEquals(listOf(IrisStateScope.CAPTURE, IrisStateScope.REMOTE), reads)
        assertTrue(tools.definitions().first { it.name == "read_state" }.parameters
            .getJSONObject("properties").getJSONObject("scope").getJSONArray("enum")
            .let { values -> (0 until values.length()).any { values.getString(it) == "REMOTE" } })
    }

    @Test fun structuredStateReadUsesTypedSnapshotAndRevision() = runBlocking {
        val capture = IrisValue.Record(
            linkedMapOf(
                "cameraStatus" to IrisValue.Text("connected"),
                "connected" to IrisValue.Flag(true),
                "recording" to IrisValue.Flag(false),
                "finalizingRecording" to IrisValue.Flag(false),
                "virtualObservation" to IrisValue.Flag(false),
                "exposureMicroseconds" to IrisValue.Quantity(2_000_000.0, "us"),
            )
        )
        var textReads = 0
        val tools = IrisTools(
            DemoCatalog,
            store,
            { null },
            { "label" },
            clock,
            false,
            liveResources = {
                mapOf(
                    IrisObservatoryResourceIds.CAPTURE_STATE to
                        IrisResolvedComputationResource(capture, revision = 321L)
                )
            },
            readState = {
                textReads += 1
                if (it == IrisStateScope.PAGE) "workspace=CAPTURE page=root" else "legacy"
            },
        )
        val read = tools.call("read_state", JSONObject().put("scope", "CAPTURE"), "topic")
        assertFalse(read.output.has("error"))
        assertTrue(read.output.getString("state").contains("exposureMicroseconds=2000000 us"))
        assertEquals(IrisObservatoryResourceIds.CAPTURE_STATE.value, read.output.getString("resource"))
        assertEquals(321L, read.output.getLong("revision"))
        assertEquals(0, textReads)

        val page = tools.call("read_state", JSONObject().put("scope", "PAGE"), "topic")
        assertEquals("workspace=CAPTURE page=root", page.output.getString("state"))
        assertEquals(1, textReads)
    }

    @Test fun featureSelectionOffersOnlyNativeRoutesAndHonorsBuildFlag() = runBlocking {
        val tools = tools()
        suspend fun select(id: com.indigo.mobileobservatory.iris.capability.IrisFeatureId) =
            tools.call("find_feature", JSONObject().put("feature", id.value), "test")
        val plate = select(IrisApplicationFeatureIds.PLATE_SOLVE)
        assertEquals("label-${R.string.iris_guide_plate_solve}", plate.output.getString("guide"))
        assertEquals(listOf(R.string.star_map, R.string.wf_star_map_preparation, R.string.solve_and_offline_database)
            .joinToString(" → ") { "label-$it" }, plate.output.getString("path"))
        assertEquals(ObservatoryDestination.PLATE_SOLVE, (plate.actions.single() as IrisAction.OpenFeature).destination)
        assertEquals(ObservatoryWorkspace.MEDIA, (select(IrisApplicationFeatureIds.MEDIA).actions.single() as IrisAction.OpenWorkspace).workspace)
        assertEquals("LIVE", (select(IrisApplicationFeatureIds.LIVE_STACK).actions.single() as IrisAction.OpenFeature).argument)
        assertEquals("PLANETARY", (select(IrisApplicationFeatureIds.POST_STACK).actions.single() as IrisAction.OpenFeature).argument)
        assertTrue(select(IrisApplicationFeatureIds.SEQUENCE).actions.isEmpty())
        assertTrue(select(IrisApplicationFeatureIds.SEQUENCE).output.has("error"))
        assertTrue(select(com.indigo.mobileobservatory.iris.capability.IrisFeatureId("GOTO")).actions.isEmpty())
        assertTrue(tools.call("find_feature", JSONObject().put("feature", IrisApplicationFeatureIds.PLATE_SOLVE.value).put("file", "/bad"), "test").actions.isEmpty())
        assertEquals(ObservatoryDestination.SEQUENCE,
            (this@IrisToolsTest.tools(sequence = true).call("find_feature", JSONObject().put("feature", IrisApplicationFeatureIds.SEQUENCE.value), "test").actions.single() as IrisAction.OpenFeature).destination)
        val remote = select(IrisApplicationFeatureIds.SETTINGS_REMOTE)
        assertTrue(remote.output.getString("path").endsWith("label-${R.string.remote_settings}"))
        assertEquals("label-${R.string.iris_guide_settings_remote}", remote.output.getString("guide"))
        val settingsAction = remote.actions.single() as IrisAction.OpenSettings
        assertEquals(ObservatorySettingsSection.REMOTE, settingsAction.section)
        assertEquals(IrisApplicationFeatureIds.SETTINGS_REMOTE.value, settingsAction.reference)
        val broadcast = select(IrisApplicationFeatureIds.LIVE_BROADCAST).actions.single() as IrisAction.OpenSettings
        assertEquals(ObservatorySettingsSection.REMOTE, broadcast.section)
        assertEquals(IrisApplicationFeatureIds.LIVE_BROADCAST.value, broadcast.reference)
        assertNotEquals(settingsAction.topicReference(), broadcast.topicReference())
        val directory = tools.navigationContext("settings")
        assertTrue(directory.contains("label-${R.string.settings} → label-${R.string.remote_settings}"))
        assertTrue(directory.contains("label-${R.string.settings} → label-${R.string.remote_settings} → label-${R.string.remote_live_broadcast_title}"))
        assertTrue(tools.definitions().first { it.name == "find_feature" }.parameters
            .getJSONObject("properties").getJSONObject("feature").getJSONArray("enum")
            .let { values -> (0 until values.length()).any { values.getString(it) == IrisApplicationFeatureIds.SETTINGS_REMOTE.value } })
    }

    @Test fun suggestedTargetsMatchLocalSiteAndRequestedTimeAndCarryCatalogCoordinates() = runBlocking {
        val location = ObserverSite(32.0, 118.75)
        val result = tools(location).call("recommend_targets", JSONObject().put("local_time", "22:00"), "test")
        val expected = DemoCatalog.suggest(location, Instant.parse("2026-12-10T14:00:00Z"), 3)
        assertTrue(expected.isNotEmpty())
        assertEquals("2026-12-10T22:00", result.output.getString("local_time"))
        assertEquals(expected, result.actions.map { (it as IrisAction.PushTarget).target })
        val rows = result.output.getJSONArray("targets")
        assertEquals(expected.size, rows.length())
        assertEquals(expected.first().id, rows.getJSONObject(0).getString("id"))
        assertTrue(rows.getJSONObject(0).getInt("altitude_degrees") >= 15)
        assertFalse(result.output.toString().contains("118.75"))
        val withoutSite = tools().call("recommend_targets", JSONObject(), "test")
        assertEquals("general_picks_no_location", withoutSite.output.getString("basis"))
        assertFalse(withoutSite.output.getJSONArray("targets").getJSONObject(0).has("altitude_degrees"))
        assertTrue(tools().call("recommend_targets", JSONObject().put("local_time", "99:00"), "test").output.has("error"))
    }

    @Test fun draftEditsSurviveASeparateSessionAndExportNinaWithoutMotion() = runBlocking {
        val first = tools()
        val written = first.call("write_draft", JSONObject().put("target", "M31").put("count", 20).put("exposure_seconds", 30), "night")
        assertFalse(written.output.toString(), written.output.has("error"))
        assertFalse(written.output.getBoolean("started"))
        assertFalse(written.output.getBoolean("editor_available"))
        assertEquals("sequence_library", written.output.getString("saved_to"))
        val originalDraft = checkNotNull(written.savedDraft)
        assertEquals(600.0, originalDraft.totalSeconds, 0.0)
        val second = tools(sequence = true)
        val updated = second.call("write_draft", JSONObject().put("count", 40), "night", written.savedDraft)
        assertTrue(updated.output.getBoolean("editor_available"))
        assertEquals(1200.0, updated.output.getJSONObject("saved_draft").getDouble("total_seconds"), 0.0)
        val updatedDraft = checkNotNull(updated.savedDraft)
        val json = updatedDraft.sequence().toJson()
        assertEquals(40, parseNinaSequence(json).plannedFrames())
        assertFalse(json.contains("SlewScopeToRaDec"))
        assertFalse(json.contains("StartGuiding"))
        val fields = second.call("read_draft", JSONObject(), "night", updated.savedDraft).output.getJSONObject("draft")
        assertEquals("M31", fields.getString("target"))
        assertEquals(30.0, fields.getDouble("exposure_seconds"), 0.0)
        assertEquals(DemoCatalog.findById("M31")!!.raHours, updatedDraft.raHours, 0.0)
        assertEquals(20, originalDraft.count)
        assertTrue(second.call("read_draft", JSONObject(), "new chat").output.isNull("draft"))
        val unrelatedEdit = second.call("write_draft", JSONObject().put("count", 50), "new chat")
        assertTrue(unrelatedEdit.output.has("error"))
        assertNull(unrelatedEdit.savedDraft)
        assertEquals(setOf("night"), store.saved.keys)
    }

    @Test fun invalidEditsNeverReplaceTheLastValidDraft() = runBlocking {
        val tools = tools()
        assertTrue(tools.call("write_draft", JSONObject().put("count", 30), "m42").output.has("error"))
        assertNull(store.saved["m42"])
        val original = tools.call("write_draft", JSONObject().put("target", "M42").put("count", 20)
            .put("exposure_seconds", 30), "m42").savedDraft
        assertNotNull(original)
        for (bad in listOf(JSONObject().put("count", 1.5), JSONObject().put("count", -1),
            JSONObject().put("exposure_seconds", 3601), JSONObject().put("target", "unknown object"),
            JSONObject().put("goto", true), JSONObject())) {
            val failure = tools.call("write_draft", bad, "m42", original)
            assertTrue(bad.toString(), failure.output.has("error"))
            assertNull(failure.savedDraft)
            assertEquals(original, store.saved["m42"])
        }
    }
}
