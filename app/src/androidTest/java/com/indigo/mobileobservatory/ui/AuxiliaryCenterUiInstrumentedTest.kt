package com.indigo.mobileobservatory.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import com.indigo.mobileobservatory.ui.screens.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercise the shared controls with explicit Host states. No USB or physical mount is needed. */
class AuxiliaryCenterUiInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<WorkflowTestActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val starts = mutableListOf<Double?>()
    private val repairs = mutableListOf<CenteringIssue>()
    private val offer = AuxiliaryCenterUi(
        revision = "guide-a/paired-1", target = "M42", coordinates = "J2000", camera = "Guide A",
        eyepiece = true, fieldDiameterDeg = 1.0, residualArcmin = 2.0, handoff = false,
        temporaryExposureUs = null, issue = null, toleranceArcmin = null,
        onStart = { starts.add(it) }, onResolve = { repairs.add(it) }
    )

    @Test fun targetCardKeepsGotoAndPushDuringPairingAndRequiresExplicitConfirmationAfterReturn() {
        val issue = mutableStateOf<CenteringIssue?>(CenteringIssue.CALIBRATION)
        var ordinary = 0
        var push = 0
        compose.setContent {
            MaterialTheme {
                val entry = rememberCenteringEntry(false, offer.copy(issue = issue.value), false, true)
                StarMapTargetCard(ObservatoryTargetUi("M42", "M42"), mountConnected = true,
                    canGoto = true, canSync = false, showDetails = false, onToggleDetails = {},
                    onDismiss = {}, onGoto = { ordinary++ }, onSync = { error("No sync") },
                    onPrecisionGoto = { error("No main camera") }, onPushTo = { push++ }, centering = entry)
            }
        }
        compose.onNodeWithText(context.getString(R.string.goto_label)).performClick()
        compose.onNodeWithText(context.getString(R.string.push_to_title)).performClick()
        compose.onNodeWithTag("center-fix-CALIBRATION").performScrollTo().performClick()
        compose.onNodeWithTag("center-confirm").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, ordinary)
            assertEquals(1, push)
            assertEquals(listOf(CenteringIssue.CALIBRATION), repairs)
            issue.value = null
        }
        compose.onNodeWithTag("center-request").performScrollTo().performClick()
        compose.onNodeWithText("Guide A").assertExists()
        compose.onNodeWithTag("precision-focal").assertDoesNotExist()
        compose.onNodeWithTag("center-goal-eye").assertIsSelected()
        compose.runOnIdle { assertTrue(starts.isEmpty()) }
        compose.onNodeWithTag("center-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf<Double?>(null), starts) }
    }

    @Test fun libraryOffersBothCamerasAndInvalidatesAConfirmedSetupAfterSwap() {
        val revision = mutableStateOf("guide-a")
        var mainRequests = 0
        compose.setContent {
            MaterialTheme {
                val entry = rememberCenteringEntry(true, offer.copy(revision = revision.value, eyepiece = false,
                    fieldDiameterDeg = null, toleranceArcmin = 2.0), false, true)
                LibraryMountActions(entry, true, true, false, {}, { mainRequests++ }, {})
            }
        }
        compose.onNodeWithTag("center-request").performScrollTo().performClick()
        compose.onNodeWithTag("center-source-guide").performScrollTo().performClick()
        compose.onNodeWithTag("center-request").performScrollTo().performClick()
        compose.onNodeWithTag("center-tolerance").assertTextContains("2")
        compose.runOnIdle { assertEquals(1, mainRequests); revision.value = "guide-b" }
        compose.onNodeWithTag("center-withdrawn").assertExists()
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.runOnIdle { revision.value = "guide-a" }
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(starts.isEmpty()) }
    }

    @Test fun mountBlockersRemainActionableWithoutPermissionToSlew() {
        val issue = mutableStateOf(CenteringIssue.MOUNT_DISCONNECTED)
        compose.setContent {
            MaterialTheme {
                val entry = rememberCenteringEntry(false, offer.copy(issue = issue.value), true, true)
                StarMapTargetCard(ObservatoryTargetUi("M42", "M42"),
                    mountConnected = issue.value != CenteringIssue.MOUNT_DISCONNECTED,
                    canGoto = false, canSync = false, showDetails = false, onToggleDetails = {},
                    onDismiss = {}, onGoto = { error("No GoTo") }, onSync = { error("No sync") },
                    onPrecisionGoto = { error("No main camera") }, centering = entry)
            }
        }
        val blockers = listOf(CenteringIssue.MOUNT_DISCONNECTED, CenteringIssue.MOUNT_READ_ONLY, CenteringIssue.MOUNT)
        val labels = blockers.map { reason ->
            compose.runOnIdle { issue.value = reason }
            val button = compose.onNodeWithTag("center-fix-${reason.name}")
            button.performScrollTo().assertIsEnabled().performClick()
            button.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        }
        compose.onNodeWithTag("center-confirm").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(3, labels.distinct().size)
            assertEquals(blockers, repairs)
            assertTrue(starts.isEmpty())
        }
    }

    @Test fun failedMainCanRepairGuidePrerequisitesBeforeNewConfirmation() {
        val issue = mutableStateOf<CenteringIssue?>(CenteringIssue.CALIBRATION)
        compose.setContent {
            MaterialTheme { AuxiliaryFallbackButton(rememberCenteringEntry(true, offer.copy(issue = issue.value), true, true)) }
        }
        compose.onNodeWithTag("center-fallback").performClick()
        compose.onNodeWithTag("center-confirm").assertDoesNotExist()
        compose.runOnIdle { issue.value = CenteringIssue.PREVIEW }
        compose.onNodeWithTag("center-fallback").performClick()
        compose.runOnIdle {
            assertEquals(listOf(CenteringIssue.CALIBRATION, CenteringIssue.PREVIEW), repairs)
            issue.value = null
        }
        compose.onNodeWithTag("center-fallback").performClick()
        compose.onNodeWithTag("center-confirm").assertIsEnabled()
        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
        compose.runOnIdle { assertTrue(starts.isEmpty()) }
    }

    @Test fun guideHandoffAndPrecisionBothRequireValidInput() {
        compose.setContent {
            MaterialTheme {
                val entry = rememberCenteringEntry(false,
                    offer.copy(handoff = true, temporaryExposureUs = 1_000_000f), true, true)
                PointAndCenterButton(entry, true, { error("No main camera") })
            }
        }
        compose.onNodeWithTag("center-request").performClick()
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("center-goal-precision").performScrollTo().performClick()
        compose.onNodeWithTag("center-tolerance").performTextReplacement("31")
        compose.onNodeWithTag("center-handoff").performScrollTo().performClick()
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("center-tolerance").performTextReplacement("6.5")
        compose.onNodeWithTag("center-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(6.5), starts) }
    }

    @Test fun unpairedFinderRequiresExplicitAxisAndCannotReportTelescopeArrival() {
        compose.setContent {
            MaterialTheme {
                val entry = rememberCenteringEntry(false, offer.copy(issue = CenteringIssue.CALIBRATION), true, true,
                    secondary = offer.copy(eyepiece = false, fieldDiameterDeg = null, residualArcmin = null,
                        secondaryOnly = true, toleranceArcmin = 8.0))
                PointAndCenterButton(entry, true, { error("No main camera") })
            }
        }
        compose.onNodeWithTag("center-fix-CALIBRATION").assertExists()
        compose.onNodeWithTag("center-axis-secondary").performClick()
        compose.onNodeWithTag("center-request").performClick()
        compose.onNodeWithTag("center-goal-eye").assertDoesNotExist()
        compose.onNodeWithTag("center-tolerance").assertTextContains("8")
        compose.runOnIdle { assertTrue(starts.isEmpty()) }
        compose.onNodeWithTag("center-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(8.0), starts) }
    }

    @Test fun failedMainOffersASeparateChoiceWithoutReusingAuthorization() {
        compose.setContent {
            MaterialTheme {
                AuxiliaryFallbackButton(rememberCenteringEntry(true, offer, false, true))
            }
        }
        compose.onNodeWithTag("center-fallback").performClick()
        compose.onNodeWithTag("center-confirm").assertIsEnabled()
        compose.runOnIdle { assertTrue(starts.isEmpty()) }
        compose.onNodeWithTag("center-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf<Double?>(null), starts) }
    }

    @Test fun plainGotoWithoutCamerasAndManualRepairWithoutMountStayIndependent() {
        val manual = mutableStateOf(false)
        var slews = 0
        compose.setContent {
            MaterialTheme {
                val entry = rememberCenteringEntry(false, null, false, true,
                    onManualRepair = { repairs.add(it) })
                if (manual.value) {
                    AuxiliaryGuideActions(entry, CenteringIssue.PREVIEW, false, enabled = true, onDetails = null)
                } else {
                    LibraryMountActions(entry, true, true, false, { slews++ }, { error("No camera") }, {})
                }
            }
        }
        compose.onNodeWithTag("center-request").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.goto_label)).performClick()
        compose.runOnIdle { manual.value = true }
        compose.onNodeWithTag("push-fix-PREVIEW").performClick()
        compose.onNodeWithTag("center-request").assertDoesNotExist()
        compose.onNodeWithTag("center-confirm").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, slews)
            assertEquals(listOf(CenteringIssue.PREVIEW), repairs)
        }
    }

    @Test fun mainCameraRetainsItsOwnExposureGainRadiusAndFocusSettings() {
        val initial = MainCenterSettings(1_500_000f, 25f, 2f, 480f, true)
        var submitted: MainCenterSettings? = null
        compose.setContent {
            MaterialTheme {
                MainCenterConfirmation("M42", "J2000", 1.0, initial, sync = true, enabled = true,
                    onConfirm = { submitted = it }, onDismiss = {})
            }
        }
        compose.onNodeWithTag("center-goal-eye").assertDoesNotExist()
        compose.onNodeWithTag("precision-focal").performTextReplacement("")
        compose.onNodeWithTag("center-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("precision-focal").performTextReplacement("500")
        compose.onNodeWithTag("center-confirm").performClick()
        compose.runOnIdle { assertEquals(initial.copy(focal = 500f), submitted) }
    }

    @Test fun mainConfirmationExpiresOnAuthorityTargetOrMotionChange() {
        val target = mutableStateOf("M42")
        val epoch = mutableStateOf(1)
        val busy = mutableStateOf(false)
        lateinit var current: MainCenterRequest<String>
        lateinit var stale: MainCenterRequest<String>
        var starts = 0
        compose.setContent {
            current = rememberMainCenterRequest(epoch.value, target.value, true, true, true, true, false, busy.value)
        }
        compose.runOnIdle {
            stale = current
            stale.open(target.value)
            assertEquals(target.value, stale.target)
            epoch.value++
        }
        compose.runOnIdle {
            stale.consume(target.value) { starts++ }
            assertEquals(null, current.target)
            current.open(target.value)
            target.value = "M31"
        }
        compose.runOnIdle {
            assertEquals(null, current.target)
            current.open(target.value)
            busy.value = true
        }
        compose.runOnIdle {
            current.open(target.value)
            assertEquals(null, current.target)
            busy.value = false
        }
        compose.runOnIdle {
            assertEquals(null, current.target)
            current.open(target.value)
            repeat(2) { current.consume(target.value) { starts++ } }
            assertEquals(1, starts)
        }
    }

    @Test fun progressDismissalSurvivesUpdatesAndCannotCrossControlGrants() {
        val phase = mutableStateOf("SLEWING")
        val grant = mutableStateOf(1)
        lateinit var details: CenterDetails
        compose.setContent {
            details = rememberCenterDetails(grant.value, phase.value,
                phase.value == "SLEWING" || phase.value == "SOLVING", null, includeMain = true)
        }
        compose.runOnIdle {
            assertTrue(details.visible)
            details.close()
            phase.value = "SOLVING"
        }
        compose.runOnIdle {
            assertTrue(details.available && !details.visible)
            phase.value = "FAILED"
        }
        compose.runOnIdle {
            assertTrue(details.available && !details.visible)
            details.open()
        }
        compose.runOnIdle {
            assertTrue(details.visible)
            grant.value++
        }
        compose.runOnIdle {
            assertTrue(details.available && !details.visible)
            phase.value = "IDLE"
        }
        compose.runOnIdle { assertTrue(!details.available && !details.visible) }
    }

    @Test fun auxiliarySettingsExposeOnlyIdleWritesOrTheGuideRoute() {
        val local = mutableStateOf(true)
        val tracking = mutableStateOf(false)
        var exposure = 0f
        var visits = 0
        compose.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    AuxiliaryPushSettings(500_000f, tracking.value, true, { tracking.value = it },
                        onIdleExposure = if (local.value) ({ value -> exposure = value }) else null,
                        onGuide = { visits++ })
                }
            }
        }
        compose.onNodeWithTag("aux-open-guide").assertDoesNotExist()
        compose.onNodeWithTag("aux-exposure-2.0").performClick()
        compose.onNodeWithTag("aux-tracking").performClick()
        compose.runOnIdle {
            assertEquals(2_000_000f, exposure, 0f)
            assertTrue(tracking.value)
            local.value = false
        }
        compose.onNodeWithTag("aux-exposure-2.0").assertDoesNotExist()
        compose.onNodeWithTag("aux-open-guide").performClick()
        compose.runOnIdle { assertEquals(1, visits) }
    }

    @Test fun redNightStopIsReachableInBothOrientationsAtDoubleFont() {
        var stops = 0
        val compact = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MobileObservatoryTheme(redNightMode = true) {
                    CenteringProgressDialog(
                        "M42", true, "Measuring", false,
                        onStop = { stops++ }, onDismiss = { error("Dismissed instead of stopping") },
                        compact = compact.value
                    ) {}
                }
            }
        }
        val orientations = listOf(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT
        )
        for ((request, expected) in orientations) {
            compose.runOnIdle { compose.activity.requestedOrientation = request }
            compose.waitUntil(5_000) { compose.activity.resources.configuration.orientation == expected }
            for (useCompact in listOf(false, true)) {
                val before = compose.runOnIdle { compact.value = useCompact; stops }
                // Gesture injection also verifies the real hit area in the dialog window.
                compose.onNodeWithTag("precision-goto-stop").assertIsDisplayed().performTouchInput { click() }
                compose.runOnIdle { assertEquals(before + 1, stops) }
            }
        }
    }

    @Test fun progressCanBeHiddenReopenedAndStoppedSeparately() {
        val visible = mutableStateOf(true)
        val active = mutableStateOf(true)
        var stops = 0
        var missed = 0
        compose.setContent {
            MaterialTheme {
                CenteringDetailsButton { visible.value = true }
                if (visible.value) CenteringProgressDialog("M42", active.value, "Measure", false,
                    onStop = { stops++; active.value = false }, onDismiss = { visible.value = false }) {
                    AuxiliaryCenterResult(true, active.value, null, null, null,
                        onAlign = {}, onPush = {}, onMissed = { missed++ }, onGuide = null)
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.close)).performClick()
        compose.onNodeWithTag("precision-goto-stop").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, stops) }
        compose.onNodeWithTag("precision-goto-details").performClick()
        compose.onNodeWithTag("precision-goto-target").assertTextEquals("M42")
        compose.onNodeWithTag("precision-goto-stop").performClick()
        compose.onNodeWithTag("precision-goto-stop").assertDoesNotExist()
        compose.onNodeWithTag("center-missed").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, stops); assertEquals(1, missed) }
    }
}
