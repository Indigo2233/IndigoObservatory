package com.indigo.mobileobservatory.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.screens.RemoteLiveBroadcastCallbacks
import com.indigo.mobileobservatory.ui.screens.RemoteLiveBroadcastDraft
import com.indigo.mobileobservatory.ui.screens.RemoteLiveBroadcastSettingsPanel
import com.indigo.mobileobservatory.ui.screens.RemoteLiveBroadcastSourceMode
import com.indigo.mobileobservatory.ui.screens.RemoteLiveBroadcastUiStatus
import com.indigo.mobileobservatory.ui.screens.RemoteLiveBroadcastUiState
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RemoteLiveBroadcastSettingsPanelInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun stoppedPanelEditsAndStartsNormalizedDraft() {
        var state by mutableStateOf(RemoteLiveBroadcastUiState())
        var started: RemoteLiveBroadcastDraft? = null
        val callbacks = RemoteLiveBroadcastCallbacks(
            onDraftChange = { state = state.copy(draft = it) },
            onStart = { started = it }
        )
        compose.setContent {
            MobileObservatoryTheme {
                Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    RemoteLiveBroadcastSettingsPanel(state, callbacks)
                }
            }
        }

        compose.onNodeWithTag("remote-live-source-stack")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-show-viewers")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-allow-save")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-title")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performTextReplacement("  M42  ")
        compose.onNodeWithTag("remote-live-qr-placeholder")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("remote-live-start")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        compose.runOnIdle {
            assertEquals(RemoteLiveBroadcastSourceMode.STACK, state.draft.sourceMode)
            assertTrue(state.draft.showViewerCount)
            assertFalse(state.draft.showStackStats)
            assertTrue(state.draft.allowSavePreview)
            assertEquals("  M42  ", state.draft.title)
            val submitted = checkNotNull(started)
            assertEquals(RemoteLiveBroadcastSourceMode.STACK, submitted.sourceMode)
            assertEquals("M42", submitted.title)
            assertTrue(submitted.showViewerCount)
            assertFalse(submitted.showStackStats)
            assertTrue(submitted.allowSavePreview)
        }
    }

    @Test
    fun livePanelShowsPublicStatsAndInvokesLifecycleActions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val watchUrl = "http://192.168.1.2:8080/live?code=abc"
        val actions = mutableListOf<String>()
        var copied: String? = null
        val state = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.LIVE,
            draft = RemoteLiveBroadcastDraft(
                showViewerCount = true,
                showStackStats = true
            ),
            watchUrl = watchUrl,
            viewerCount = 3,
            stackCount = 12,
            totalExposureSeconds = 360.0
        )
        val callbacks = RemoteLiveBroadcastCallbacks(
            onPause = { actions += "pause" },
            onStop = { actions += "stop" },
            onRotateWatchCode = { actions += "rotate" },
            onWatchLinkCopied = { copied = it }
        )
        compose.setContent {
            MobileObservatoryTheme {
                Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    RemoteLiveBroadcastSettingsPanel(state, callbacks)
                }
            }
        }

        compose.onNodeWithTag("remote-live-title")
            .performScrollTo()
            .assertIsNotEnabled()
        compose.onNodeWithTag("remote-live-pause")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-stop")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-rotate-code")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-stats")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.remote_live_broadcast_viewers, 3))
            .assertExists()
        compose.onNodeWithText(context.getString(R.string.remote_live_broadcast_stack_count, 12))
            .assertExists()
        compose.onNodeWithText(context.getString(R.string.remote_live_broadcast_exposure, "360.0"))
            .assertExists()
        compose.onNodeWithContentDescription(
            context.getString(R.string.remote_live_broadcast_qr_description)
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("remote-live-watch-url")
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("remote-live-copy-link")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        compose.runOnIdle {
            assertEquals(listOf("pause", "stop", "rotate"), actions)
            assertEquals(watchUrl, copied)
        }
    }

    @Test
    fun permissionDeniedDisablesPanelAndOffersSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var openedSettings = false
        var dismissed = false
        val state = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.STOPPED,
            permissionDenied = true,
            errorMessage = "Broadcast permission denied"
        )
        val callbacks = RemoteLiveBroadcastCallbacks(
            onDismissError = { dismissed = true },
            onOpenPermissionSettings = { openedSettings = true }
        )
        compose.setContent {
            MobileObservatoryTheme {
                Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    RemoteLiveBroadcastSettingsPanel(state, callbacks)
                }
            }
        }

        compose.onNodeWithText(context.getString(R.string.remote_live_broadcast_permission))
            .assertIsDisplayed()
        compose.onNodeWithTag("remote-live-open-settings")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-dismiss-error")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        compose.onNodeWithTag("remote-live-title")
            .performScrollTo()
            .assertIsNotEnabled()
        compose.onNodeWithTag("remote-live-start")
            .performScrollTo()
            .assertIsNotEnabled()

        compose.runOnIdle {
            assertTrue(openedSettings)
            assertTrue(dismissed)
        }
    }

    @Test
    fun pausedPanelOffersResumeOnly() {
        var resumed = false
        val state = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.PAUSED,
            watchUrl = "http://192.168.1.2:8080/live?code=abc",
            draft = RemoteLiveBroadcastDraft(
                showViewerCount = true,
                showStackStats = true
            )
        )
        val callbacks = RemoteLiveBroadcastCallbacks(onResume = { resumed = true })
        compose.setContent {
            MobileObservatoryTheme {
                Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    RemoteLiveBroadcastSettingsPanel(state, callbacks)
                }
            }
        }

        compose.onNodeWithTag("remote-live-pause").assertDoesNotExist()
        compose.onNodeWithTag("remote-live-resume")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        compose.runOnIdle { assertTrue(resumed) }
    }
}
