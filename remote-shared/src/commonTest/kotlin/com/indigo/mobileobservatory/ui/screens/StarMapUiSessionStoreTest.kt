package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetSelectionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StarMapUiSessionStoreTest {
    @Test
    fun uiContextSurvivesLeavingTheStarMapWithoutPersistingSequenceJson() {
        val key = "test-session"
        StarMapUiSessionStore.clear(key)
        val target = ObservatoryTargetUi(
            id = "sky:NGC7000",
            name = "NGC7000",
            raHours = 20.97,
            decDegrees = 44.33,
            frame = "JNOW"
        )
        val interaction = StarMapInteractionState().selectTarget()
        StarMapUiSessionStore.selectTarget(key, target, interaction)
        val view = ObservatoryMapViewState(1.5, -12.25, 3.5, "JNOW")
        StarMapUiSessionStore.updateView(key, view)
        StarMapUiSessionStore.save(
            key,
            StarMapRestoredState(
                selectedTarget = target,
                selectedByUi = true,
                interaction = interaction,
                searchQuery = "M31",
                skyStyle = ObservatorySkyStyle(equatorialGrid = true),
                atmosphereVisible = true,
                landscapeVisible = true,
                overlaysLocked = true
            )
        )

        val restored = StarMapUiSessionStore.load(key)
        assertEquals(target, restored.selectedTarget)
        assertTrue(restored.selectedByUi)
        assertEquals(interaction, restored.interaction)
        assertEquals("M31", restored.searchQuery)
        assertTrue(restored.skyStyle.equatorialGrid)
        assertTrue(restored.atmosphereVisible)
        assertEquals(view, restored.view)
        assertFalse(StarMapUiSessionStore.load("other-session").selectedByUi)
    }

    @Test
    fun viewPayloadParsesOnlyValidStellariumValues() {
        val parsed = parseObservatoryMapView(
            """{"raHours":23.5,"decDegrees":-12.25,"fovDegrees":3.5}"""
        )
        assertEquals(ObservatoryMapViewState(23.5, -12.25, 3.5, "JNOW"), parsed)
        assertEquals(null, parseObservatoryMapView("""{"raHours":1,"decDegrees":95,"fovDegrees":2}"""))
        assertEquals(null, parseObservatoryMapView("""{"raHours":1,"decDegrees":0,"fovDegrees":0}"""))
    }

    @Test
    fun selectedStarMapTargetUsesCatalogJ2000CoordinatesWhenNamesDifferInSpacing() {
        val session = ObservatorySessionUi(
            baseUrl = "http://scope.local",
            role = ObservatoryRole.CONTROL,
            mount = ObservatoryMountUi(sessionId = 7)
        )
        val key = observatoryUiSessionKey(session)
        val selected = ObservatoryTargetUi(
            id = "sky:M 31",
            name = "M 31",
            raHours = 0.72,
            decDegrees = 41.26,
            frame = "JNOW"
        )
        StarMapUiSessionStore.selectTarget(key, selected, StarMapInteractionState().selectTarget())
        val target = sequenceSkyTargetForUi(session)
        assertEquals("M 31", target?.name)
        assertEquals(0.712, target?.raHours)
        assertEquals(41.269, target?.decDeg)
    }

    @Test
    fun differentLiveTargetWinsOverAStoredUiSelection() {
        val catalog = com.indigo.mobileobservatory.ui.model.defaultObservatoryTargets()
        val m42 = catalog.first { it.id == "M42" }
        val base = ObservatorySessionUi(
            baseUrl = "http://scope.local",
            role = ObservatoryRole.CONTROL,
            mount = ObservatoryMountUi(sessionId = 7)
        )
        val key = observatoryUiSessionKey(base)
        val picked = ObservatoryTargetUi(
            id = "sky:M 31",
            name = "M 31",
            raHours = 0.72,
            decDegrees = 41.26,
            frame = "JNOW"
        )
        StarMapUiSessionStore.selectTarget(
            key,
            picked,
            StarMapInteractionState().selectTarget()
        )
        val differentLiveTarget = base.copy(
            targets = ObservatoryTargetSelectionUi(selected = m42, catalog = catalog)
        )
        val liveTarget = sequenceSkyTargetForUi(differentLiveTarget)
        assertEquals(m42.name, liveTarget?.name)
        assertEquals(m42.raHours, liveTarget?.raHours)
    }
}
