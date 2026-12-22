package com.indigo.mobileobservatory.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.horizon.HorizonPoint
import com.indigo.mobileobservatory.horizon.HorizonProfile
import com.indigo.mobileobservatory.horizon.HorizonProfileRepository
import com.indigo.mobileobservatory.ui.components.LocalSettingsExitRegistry
import com.indigo.mobileobservatory.ui.components.SettingsExitRegistry
import com.indigo.mobileobservatory.ui.screens.HorizonProfileScreen
import com.indigo.mobileobservatory.ui.screens.SkyWorkspaceScreen
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HorizonProfileInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()

    @Test
    fun targetLibraryShowsAndHidesActivePanoramaWithoutStellarium() {
        val activity = compose.activity
        val vm = compose.runOnUiThread {
            ViewModelProvider(activity)[CameraViewModel::class.java]
        }
        val prefs = activity.getSharedPreferences("mobile_observatory", Context.MODE_PRIVATE)
        val visibleKey = "star_map_custom_horizon_visible"
        val oldVisible = prefs.getBoolean(visibleKey, true).takeIf { prefs.contains(visibleKey) }
        val repo = vm.horizonRepository
        val previous = repo.activeProfileId()
        val id = UUID.randomUUID().toString()
        try {
            prefs.edit().putBoolean(visibleKey, true).apply()
            repo.saveProfile(HorizonProfile(id, "Test ridge", List(180) {
                HorizonPoint(it * 2.0, if (it < 90) -8.0 else 12.0)
            }))
            compose.setContent {
                MaterialTheme {
                    SkyWorkspaceScreen(
                        viewModel = vm, selectedTarget = null, redNightMode = false, useWebMap = false,
                        setWebMap = {}, onTargets = {}, onPreparation = {}, onPushTo = {},
                        onOpenPushTo = {}, onTargetSelected = {}, onBack = {}, onReturnToCameraPreview = {}
                    )
                }
            }
            fun toggle() {
                compose.onNodeWithTag("sky-library-options").performClick()
                compose.onNodeWithTag("sky-native-horizon-toggle").performClick()
            }
            val chart = compose.onNodeWithTag("sky-native-horizon")
            chart.assertIsDisplayed()
            toggle()
            chart.assertDoesNotExist()
            assertFalse(prefs.getBoolean(visibleKey, true))
            toggle()
            chart.assertIsDisplayed()
            repo.setActiveProfile(null)
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("sky-native-horizon").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("sky-library-options").performClick()
            compose.onNodeWithTag("sky-native-horizon-toggle").assertDoesNotExist()
        } finally {
            repo.setActiveProfile(previous)
            repo.deleteProfile(id)
            prefs.edit().apply {
                if (oldVisible == null) remove(visibleKey) else putBoolean(visibleKey, oldVisible)
            }.apply()
        }
    }

    @Test
    fun createDrawBelowZeroKeepEditingAndSaveBeforeLeaving() {
        val activity = compose.activity
        val id = "test-horizon-" + UUID.randomUUID()
        val dir = File(activity.cacheDir, id)
        val repo = HorizonProfileRepository(dir, activity.getSharedPreferences(id, Context.MODE_PRIVATE))
        val registry = SettingsExitRegistry()
        var left = false
        fun label(res: Int) = compose.onNodeWithText(activity.getString(res))
        try {
            compose.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalSettingsExitRegistry provides registry) {
                        HorizonProfileScreen(onBack = { left = true }, repository = repo)
                    }
                }
            }
            compose.onNodeWithTag("horizon-create-manual").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(activity.getString(R.string.horizon_edit_ridge_hint))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val profile = checkNotNull(repo.activeProfile.value)
            assertEquals(180, profile.points.size)
            label(R.string.horizon_save_edits).assertIsEnabled()
            val canvas = compose.onNodeWithTag("horizon-ridge-canvas")
            canvas.performScrollTo().performTouchInput {
                click(Offset(width * 0.5f, height * 0.95f))
            }
            compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            label(R.string.wf_edit_keep).performClick()
            assertFalse(left)
            canvas.performTouchInput {
                swipe(Offset(width * 0.2f, height * 0.94f), Offset(width * 0.35f, height * 0.94f), 350)
            }
            compose.runOnIdle { registry.request("other-workspace") { left = true } }
            label(R.string.wf_edit_save_leave).performClick()
            compose.waitUntil(10_000) { left }
            val saved = checkNotNull(repo.activeProfile.value)
            assertEquals(profile.id, saved.id)
            assertTrue(saved.points[90].altitudeDeg in -15.0..-5.0)
            assertTrue(saved.points.count { it.altitudeDeg < 0.0 } > 5)
            assertEquals(10.0, saved.points[0].altitudeDeg, 0.01)
        } finally {
            activity.deleteSharedPreferences(id)
            dir.deleteRecursively()
        }
    }
}
