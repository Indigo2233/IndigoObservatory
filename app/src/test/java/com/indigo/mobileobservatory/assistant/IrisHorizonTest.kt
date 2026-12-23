package com.indigo.mobileobservatory.assistant

import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.iris.capability.IrisApplicationFeatureIds
import com.indigo.mobileobservatory.astro.CoordinateTransform
import com.indigo.mobileobservatory.astro.EquatorialCoordinates
import com.indigo.mobileobservatory.astro.ObserverSite
import com.indigo.mobileobservatory.catalog.DemoCatalog
import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonSource
import com.indigo.mobileobservatory.sequence.toJson
import com.indigo.mobileobservatory.ui.navigation.ObservatoryDestination
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IrisHorizonTest {

    private val instant = Instant.parse("2026-12-10T14:00:00Z") // 22:00 Asia/Shanghai
    private val clock = Clock.fixed(instant, ZoneId.of("Asia/Shanghai"))
    private val site = ObserverSite(32.0, 118.75)

    private fun newStore() = object : IrisDraftStore {
        val saved = mutableMapOf<String, IrisDraft>()
        override fun migrateLegacyDraft() = Unit
        override fun save(topicId: String, draft: IrisDraft) {
            saved[topicId] = draft
        }
    }

    private fun tools(
        site: ObserverSite? = this.site,
        horizon: HorizonProfile? = null,
        store: IrisDraftStore = newStore(),
        sequence: Boolean = true
    ) = IrisTools(
        catalog = DemoCatalog,
        store = store,
        site = { site },
        string = { "label-$it" },
        clock = clock,
        sequencerEnabled = sequence,
        activeHorizonProvider = { horizon }
    )

    private fun angularDistanceDeg(a: Double, b: Double): Double {
        val raw = abs((a - b) % 360.0)
        return if (raw > 180.0) 360.0 - raw else raw
    }

    private fun wallAroundAzimuth(name: String, blockedAzimuthDeg: Double, wallAltDeg: Double = 85.0): HorizonProfile {
        val points = (0 until 72).map { idx ->
            val az = idx * 5.0
            val alt = if (angularDistanceDeg(az, blockedAzimuthDeg) <= 22.0) wallAltDeg else 5.0
            HorizonPoint(az, alt)
        }
        return HorizonProfile(
            id = "wall-profile",
            name = name,
            points = points,
            source = HorizonSource.AR_SCAN,
            latitudeDeg = site.latitudeDeg,
            longitudeDeg = site.longitudeDeg,
            northCalibrated = true
        )
    }

    @Test
    fun recommendTargetsRespectsActiveHorizonAndEmitsClearanceAndWindowMetadata() = runBlocking {
        val baseline = DemoCatalog.suggest(site, instant, 3)
        assertTrue("Expected at least two visible DemoCatalog targets", baseline.size >= 2)
        val blockedTarget = baseline.first()
        val blockedHorizontal = CoordinateTransform.j2000ToTopocentric(
            EquatorialCoordinates(blockedTarget.raHours * 15.0, blockedTarget.decDeg),
            instant,
            site,
            null
        )
        val profile = wallAroundAzimuth("Balcony Wall", blockedHorizontal.azimuthDeg)

        val result = tools(horizon = profile).call("recommend_targets", JSONObject(), "horizon-rec")
        assertFalse(result.output.toString(), result.output.has("error"))
        assertEquals("above_site_horizon_at_requested_time", result.output.getString("basis"))
        assertEquals("Balcony Wall", result.output.getString("horizon_profile_name"))

        val rows = result.output.getJSONArray("targets")
        assertTrue(rows.length() >= 1)
        val topRow = rows.getJSONObject(0)
        // The formerly #1 target is now behind an 85° wall, so a clear target must rank first.
        assertFalse(topRow.getString("id") == blockedTarget.id)
        assertTrue(topRow.has("altitude_degrees"))
        assertTrue(topRow.has("azimuth_degrees"))
        assertTrue(topRow.has("horizon_altitude_degrees"))
        assertTrue(topRow.has("clearance_degrees"))
        assertTrue(topRow.getInt("clearance_degrees") >= 0)
        assertTrue(topRow.getLong("total_visible_minutes") > 0L)
        assertTrue(topRow.has("clear_window_start_utc"))
        assertTrue(topRow.has("clear_window_end_utc"))
        val startUtc = Instant.parse(topRow.getString("clear_window_start_utc"))
        val endUtc = Instant.parse(topRow.getString("clear_window_end_utc"))
        assertTrue(endUtc.isAfter(startUtc))

        // Without an active horizon, legacy fields and basis stay intact.
        val plain = tools(horizon = null).call("recommend_targets", JSONObject(), "plain-rec")
        assertEquals("above_15_degrees_at_requested_time", plain.output.getString("basis"))
        assertFalse(plain.output.has("horizon_profile_name"))
        val plainRow = plain.output.getJSONArray("targets").getJSONObject(0)
        assertFalse(plainRow.has("horizon_altitude_degrees"))
        assertFalse(plainRow.has("clearance_degrees"))
    }

    @Test
    fun checkHorizonWindowReportsSiteSummaryTargetWindowsAndMissingProfileFallback() = runBlocking {
        // 1. No active profile -> helpful note + open HORIZON_PROFILE action.
        val empty = tools(horizon = null).call("check_horizon_window", JSONObject(), "no-horizon")
        assertFalse(empty.output.getBoolean("has_active_horizon"))
        val openAction = empty.actions.single() as IrisAction.OpenFeature
        assertEquals(ObservatoryDestination.HORIZON_PROFILE, openAction.destination)

        // 2. Active profile with high southern wall, low north -> summary reports north as clearest.
        val quadrantProfile = HorizonProfile(
            id = "quad-profile",
            name = "Rooftop",
            points = listOf(
                HorizonPoint(0.0, 4.0),
                HorizonPoint(90.0, 14.0),
                HorizonPoint(180.0, 48.0),
                HorizonPoint(270.0, 22.0)
            ),
            source = HorizonSource.AR_SCAN,
            northCalibrated = true
        )
        val summaryResult = tools(horizon = quadrantProfile).call("check_horizon_window", JSONObject(), "summary")
        assertTrue(summaryResult.output.getBoolean("has_active_horizon"))
        assertEquals("Rooftop", summaryResult.output.getString("horizon_profile_name"))
        assertTrue(summaryResult.output.getBoolean("north_calibrated"))
        val summary = summaryResult.output.getJSONObject("summary")
        assertEquals("north", summary.getString("clearest_direction"))
        val quadrants = summary.getJSONObject("quadrants")
        assertTrue(quadrants.getDouble("south_degrees") > quadrants.getDouble("north_degrees"))
        assertEquals(
            ObservatoryDestination.HORIZON_PROFILE,
            (summaryResult.actions.single() as IrisAction.OpenFeature).destination
        )

        // 3. Specific target clear vs obstructed check.
        val visibleTarget = DemoCatalog.suggest(site, instant, 3).first()
        val clearProfile = HorizonProfile(
            id = "flat-5",
            name = "Open Field",
            points = listOf(
                HorizonPoint(0.0, 5.0),
                HorizonPoint(90.0, 5.0),
                HorizonPoint(180.0, 5.0),
                HorizonPoint(270.0, 5.0)
            ),
            source = HorizonSource.MANUAL
        )
        val clearQuery = tools(horizon = clearProfile).call(
            "check_horizon_window",
            JSONObject().put("target", visibleTarget.id).put("duration_hours", 6),
            "target-clear"
        )
        assertFalse(clearQuery.output.toString(), clearQuery.output.has("error"))
        val clearVis = clearQuery.output.getJSONObject("target_visibility")
        assertEquals(visibleTarget.id, clearVis.getString("id"))
        assertTrue(clearVis.getBoolean("is_visible_now"))
        assertFalse(clearVis.getBoolean("is_obstructed_now"))
        assertTrue(clearVis.getInt("clearance_degrees") > 0)
        assertTrue(clearVis.getLong("total_visible_minutes") > 0L)
        assertTrue(clearVis.getJSONArray("windows").length() >= 1)
        assertEquals(visibleTarget, (clearQuery.actions.single() as IrisAction.PushTarget).target)

        // Obstruct that exact target's current azimuth with an 85° wall.
        val targetAz = CoordinateTransform.j2000ToTopocentric(
            EquatorialCoordinates(visibleTarget.raHours * 15.0, visibleTarget.decDeg),
            instant,
            site,
            null
        ).azimuthDeg
        val blockedQuery = tools(horizon = wallAroundAzimuth("Blocked", targetAz)).call(
            "check_horizon_window",
            JSONObject().put("target", visibleTarget.id),
            "target-blocked"
        )
        val blockedVis = blockedQuery.output.getJSONObject("target_visibility")
        assertFalse(blockedVis.getBoolean("is_visible_now"))
        assertTrue(blockedVis.getBoolean("is_obstructed_now"))
        assertTrue(blockedVis.getInt("clearance_degrees") < 0)

        // Validation errors.
        val unknownTarget = tools(horizon = clearProfile).call(
            "check_horizon_window",
            JSONObject().put("target", "NO_SUCH_NGC"),
            "bad-target"
        )
        assertTrue(unknownTarget.output.has("error"))
        val badDuration = tools(horizon = clearProfile).call(
            "check_horizon_window",
            JSONObject().put("duration_hours", 48),
            "bad-duration"
        )
        assertTrue(badDuration.output.has("error"))
    }

    @Test
    fun writeDraftDefaultsRespectSiteHorizonWhenActiveAndHonorsExplicitOverrides() = runBlocking {
        val activeProfile = HorizonProfile(
            id = "balcony",
            name = "Balcony",
            points = listOf(HorizonPoint(0.0, 10.0), HorizonPoint(180.0, 25.0)),
            source = HorizonSource.AR_SCAN
        )
        val store = newStore()
        val withHorizonTools = tools(horizon = activeProfile, store = store)

        // New draft with active horizon defaults respect_site_horizon to true.
        val created = withHorizonTools.call(
            "write_draft",
            JSONObject().put("target", "M42").put("count", 20).put("exposure_seconds", 30),
            "topic-auto"
        )
        assertFalse(created.output.toString(), created.output.has("error"))
        val autoDraft = checkNotNull(created.savedDraft)
        assertTrue(autoDraft.respectSiteHorizon)
        assertTrue(created.output.getJSONObject("saved_draft").getBoolean("respect_site_horizon"))
        assertTrue(autoDraft.sequence().toJson().contains("AboveHorizonCondition"))

        // Explicit false disables AboveHorizonCondition.
        val disabled = withHorizonTools.call(
            "write_draft",
            JSONObject().put("target", "M42").put("count", 20).put("exposure_seconds", 30)
                .put("respect_site_horizon", false),
            "topic-explicit-false"
        )
        val disabledDraft = checkNotNull(disabled.savedDraft)
        assertFalse(disabledDraft.respectSiteHorizon)
        assertFalse(disabledDraft.sequence().toJson().contains("AboveHorizonCondition"))

        // Subsequent edit without specifying respect_site_horizon preserves explicit false.
        val editedCount = withHorizonTools.call(
            "write_draft",
            JSONObject().put("count", 35),
            "topic-explicit-false",
            previousDraft = disabledDraft
        )
        val preservedDraft = checkNotNull(editedCount.savedDraft)
        assertEquals(35, preservedDraft.count)
        assertFalse(preservedDraft.respectSiteHorizon)

        // Explicit toggle back to true on an existing draft updates it cleanly.
        val reenabled = withHorizonTools.call(
            "write_draft",
            JSONObject().put("respect_site_horizon", true),
            "topic-explicit-false",
            previousDraft = preservedDraft
        )
        assertTrue(checkNotNull(reenabled.savedDraft).respectSiteHorizon)

        // Without active horizon, new draft defaults respect_site_horizon to false.
        val noHorizon = tools(horizon = null).call(
            "write_draft",
            JSONObject().put("target", "M31").put("count", 10).put("exposure_seconds", 60),
            "topic-no-horizon"
        )
        assertFalse(checkNotNull(noHorizon.savedDraft).respectSiteHorizon)
    }

    @Test
    fun horizonProfileFeatureAndToolDefinitionsAreExposedAndRestorable() = runBlocking {
        val iris = tools()
        val definitions = iris.definitions()
        assertTrue(definitions.any { it.name == "check_horizon_window" })

        val findFeature = iris.call(
            "find_feature",
            JSONObject().put("feature", IrisApplicationFeatureIds.HORIZON_PROFILE.value),
            "feature-check"
        )
        assertFalse(findFeature.output.toString(), findFeature.output.has("error"))
        val action = findFeature.actions.single() as IrisAction.OpenFeature
        assertEquals(ObservatoryDestination.HORIZON_PROFILE, action.destination)
        assertEquals("label-${R.string.horizon_profiles_title}", action.label)
        assertEquals(
            "label-${R.string.cockpit_tab_tools} → label-${R.string.horizon_profiles_title}",
            findFeature.output.getString("path")
        )

        val ref = action.topicReference()
        assertNotNull(ref)
        assertEquals(action, iris.restoreAction(ref!!))
    }

    @Test
    fun topicPersistenceRoundTripPreservesRespectSiteHorizon() {
        val draft = IrisDraft(
            targetId = "M 31",
            count = 15,
            exposureSeconds = 90.0,
            raHours = 0.712,
            decDeg = 41.269,
            respectSiteHorizon = true
        )
        val topic = IrisTopic(
            id = "horizon-restore",
            turns = listOf(
                IrisTurn(IrisMessage("user", "Plan M31")),
                IrisTurn(IrisMessage("assistant", "Saved plan"), draft = draft)
            ),
            earlierDraft = draft
        )
        val encoded = encodeTopics(IrisTopics(listOf(topic), topic.id), apiKey = "")
        val restored = decodeTopics(encoded) { null }
        val restoredTopic = restored.items.single()
        val restoredReplyDraft = checkNotNull(restoredTopic.turns.last().draft)
        assertTrue(restoredReplyDraft.respectSiteHorizon)
        assertTrue(checkNotNull(restoredTopic.earlierDraft).respectSiteHorizon)
        assertTrue(restoredReplyDraft.sequence().toJson().contains("AboveHorizonCondition"))
    }
}
