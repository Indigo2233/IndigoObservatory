package com.indigo.mobileobservatory.ui.screens

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLiveBroadcastUiStateTest {
    @Test
    fun sourceModesMatchHostContract() {
        assertEquals("main", RemoteLiveBroadcastSourceMode.MAIN.defaultSource)
        assertEquals(listOf("main"), RemoteLiveBroadcastSourceMode.MAIN.publicSources)
        assertEquals("stack", RemoteLiveBroadcastSourceMode.STACK.defaultSource)
        assertEquals(listOf("stack"), RemoteLiveBroadcastSourceMode.STACK.publicSources)
        assertEquals("main", RemoteLiveBroadcastSourceMode.COMPARE.defaultSource)
        assertEquals(listOf("main", "stack"), RemoteLiveBroadcastSourceMode.COMPARE.publicSources)
    }

    @Test
    fun draftBoundsAndNormalizesPlainTextFields() {
        val draft = RemoteLiveBroadcastDraft(
            title = "  " + "T".repeat(140) + "\u0007",
            objectType = "Nebula\nType",
            distance = "1,350 ly" + "\u0001".repeat(80),
            description = "line1\r\nline2\r" + "D".repeat(2100),
            showViewerCount = false,
            showStackStats = false,
            allowSavePreview = true
        )
        val bounded = draft.bounded()
        assertEquals(REMOTE_LIVE_TITLE_MAX, bounded.title.length)
        assertEquals("NebulaType", bounded.objectType)
        assertEquals("1,350 ly", bounded.distance)
        assertEquals(8, bounded.distance.length)
        assertFalse(bounded.distance.any { it.isISOControl() })
        assertTrue(bounded.description.startsWith("line1\nline2\n"))
        // The 2,000-character cut runs before CRLF normalization, which shortens by one.
        assertEquals(REMOTE_LIVE_DESCRIPTION_MAX - 1, bounded.description.length)
        assertTrue(bounded.normalized().title.startsWith("TT"))
        assertFalse(bounded.normalized().title.startsWith(" "))
        assertFalse(draft.validation().valid)
        assertTrue(bounded.validation().valid)
    }

    @Test
    fun printableDistanceIsTruncatedToHostLimit() {
        val printable = "1234567890".repeat(7)
        val draft = RemoteLiveBroadcastDraft(distance = printable)
        assertFalse(draft.validation().valid)
        val bounded = draft.bounded()
        assertEquals(REMOTE_LIVE_DISTANCE_MAX, bounded.distance.length)
        assertEquals(printable.take(REMOTE_LIVE_DISTANCE_MAX), bounded.distance)
        assertTrue(bounded.validation().valid)
    }

    @Test
    fun controlsFollowStatusBusyAndPermissionState() {
        val stopped = RemoteLiveBroadcastUiState()
        assertTrue(stopped.configEditable)
        assertTrue(stopped.canStart)
        assertFalse(stopped.canPause)
        assertFalse(stopped.canStop)
        assertFalse(stopped.canRotateCode)

        val starting = stopped.copy(status = RemoteLiveBroadcastUiStatus.STARTING)
        assertTrue(starting.busy)
        assertFalse(starting.configEditable)
        assertFalse(starting.canStart)
        assertFalse(starting.canStop)
        assertFalse(starting.canRotateCode)

        val live = stopped.copy(status = RemoteLiveBroadcastUiStatus.LIVE)
        assertTrue(live.active)
        assertFalse(live.configEditable)
        assertFalse(live.canStart)
        assertTrue(live.canPause)
        assertTrue(live.canStop)
        assertTrue(live.canRotateCode)

        val paused = live.copy(status = RemoteLiveBroadcastUiStatus.PAUSED)
        assertFalse(paused.configEditable)
        assertFalse(paused.canPause)
        assertTrue(paused.canResume)
        assertTrue(paused.canStop)
        assertTrue(paused.canRotateCode)

        val stopping = live.copy(status = RemoteLiveBroadcastUiStatus.STOPPING)
        assertTrue(stopping.busy)
        assertFalse(stopping.configEditable)
        assertFalse(stopping.canStop)
        assertFalse(stopping.canRotateCode)

        val rotating = live.copy(status = RemoteLiveBroadcastUiStatus.ROTATING_CODE)
        assertTrue(rotating.busy)
        assertFalse(rotating.configEditable)
        assertFalse(rotating.canPause)
        assertFalse(rotating.canStop)
        assertFalse(rotating.canRotateCode)

        val error = stopped.copy(
            status = RemoteLiveBroadcastUiStatus.ERROR,
            errorMessage = "Host failed"
        )
        assertTrue(error.configEditable)
        assertTrue(error.canStart)

        val denied = stopped.copy(permissionDenied = true)
        assertFalse(denied.configEditable)
        assertFalse(denied.canStart)
        assertEquals(denied.draft, denied.withDraft { it.copy(title = "blocked") }.draft)

        val deniedLive = live.copy(permissionDenied = true)
        assertFalse(deniedLive.configEditable)
        assertFalse(deniedLive.canPause)
        assertFalse(deniedLive.canStop)
        assertFalse(deniedLive.canRotateCode)
    }

    @Test
    fun statsAndWatchLinkVisibilityFollowPublicToggles() {
        val privateByDefault = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.LIVE
        )
        assertFalse(privateByDefault.draft.showViewerCount)
        assertFalse(privateByDefault.draft.showStackStats)
        assertFalse(privateByDefault.draft.allowSavePreview)
        assertFalse(privateByDefault.showsViewerCount)
        assertFalse(privateByDefault.showsStackStats)

        val base = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.LIVE,
            draft = RemoteLiveBroadcastDraft(
                showViewerCount = true,
                showStackStats = true
            ),
            watchUrl = "http://host/live?code=abc",
            viewerCount = 3,
            stackCount = 12,
            totalExposureSeconds = 360.0
        )
        assertTrue(base.hasWatchLink)
        assertTrue(base.showsViewerCount)
        assertTrue(base.showsStackStats)

        val hidden = base.copy(
            draft = base.draft.copy(showViewerCount = false, showStackStats = false)
        )
        assertFalse(hidden.showsViewerCount)
        assertFalse(hidden.showsStackStats)

        val stopped = hidden.copy(status = RemoteLiveBroadcastUiStatus.STOPPED)
        assertFalse(stopped.showsViewerCount)
        assertFalse(stopped.showsStackStats)
    }

    @Test
    fun watchLinkIsHiddenWhenNotActivelyBroadcasting() {
        val base = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.LIVE,
            watchUrl = "http://host/live?code=abc"
        )
        assertEquals(base.watchUrl, base.visibleWatchUrl)
        assertTrue(base.hasWatchLink)
        assertEquals(base.watchUrl, base.copy(status = RemoteLiveBroadcastUiStatus.PAUSED).visibleWatchUrl)
        assertNull(base.copy(watchUrl = "   ").visibleWatchUrl)
        val denied = base.copy(permissionDenied = true)
        assertNull(denied.visibleWatchUrl)
        assertFalse(denied.showsViewerCount)
        assertFalse(denied.showsStackStats)
        listOf(
            RemoteLiveBroadcastUiStatus.STOPPED,
            RemoteLiveBroadcastUiStatus.STARTING,
            RemoteLiveBroadcastUiStatus.STOPPING,
            RemoteLiveBroadcastUiStatus.ROTATING_CODE,
            RemoteLiveBroadcastUiStatus.ERROR
        ).forEach { status ->
            val state = base.copy(status = status)
            assertNull("$status must not show a stale watch link", state.visibleWatchUrl)
            assertFalse(state.hasWatchLink)
        }
    }

    @Test
    fun draftEditingIsBoundedOnlyWhenConfigIsEditable() {
        val failed = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.ERROR,
            errorMessage = "Failed"
        )
        val edited = failed.withDraft {
            it.copy(title = "  " + "A".repeat(130) + "\nB")
        }
        assertEquals(REMOTE_LIVE_TITLE_MAX, edited.draft.title.length)
        assertFalse(edited.draft.title.contains('\n'))
        assertNull(edited.errorMessage)

        val live = RemoteLiveBroadcastUiState(
            status = RemoteLiveBroadcastUiStatus.LIVE,
            errorMessage = "Keep"
        )
        assertEquals(live, live.withDraft { it.copy(title = "ignored") })
    }

    @Test
    fun panelUsesCallbacksOnlyAndBothLocalesDefineTheSameKeys() {
        val panelSource = File("src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteLiveBroadcastSettingsPanel.kt").readText()
        val stateSource = File("src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteLiveBroadcastUiState.kt").readText()
        listOf(
            "RemoteObservatoryController",
            "RemoteObservatoryState",
            "RemoteHttpServer",
            "RemoteHostPort",
            "com.indigo.mobileobservatory.remote",
            "RemoteLiveBroadcastState",
            "RemoteLiveBroadcastConfig",
            "RemoteLiveSourceMode",
            "RemoteLiveController",
            "RemoteLiveApi"
        ).forEach {
            assertFalse("panel must not depend on $it", panelSource.contains(it))
            assertFalse("state must not depend on $it", stateSource.contains(it))
        }
        assertTrue(panelSource.contains("RemoteLiveBroadcastCallbacks"))
        assertTrue(panelSource.contains("onStart"))
        assertTrue(panelSource.contains("onPause"))
        assertTrue(panelSource.contains("onResume"))
        assertTrue(panelSource.contains("onStop"))
        assertTrue(panelSource.contains("onRotateWatchCode"))

        val english = stringsFrom(File("src/main/res/values/remote_live_broadcast.xml"))
        val chinese = stringsFrom(File("src/main/res/values-zh-rCN/remote_live_broadcast.xml"))
        assertTrue("English resources should not be empty", english.isNotEmpty())
        assertEquals(english.keys, chinese.keys)

        val referenced = Regex("R\\.string\\.(remote_live_broadcast_[a-z0-9_]+)")
            .findAll(panelSource)
            .map { it.groupValues[1] }
            .toSet()
        assertEquals("Every panel string must exist and be used", referenced, english.keys)

        val supportedPlaceholder = Regex("%[1-9][0-9]*\\$[ds]")
        listOf("values" to english, "values-zh-rCN" to chinese).forEach { (locale, strings) ->
            strings.forEach { (key, value) ->
                assertTrue("$locale/$key must not be blank", value.isNotBlank())
                listOf("Rust", "Wasm", "HTTP", "Host").forEach { term ->
                    assertFalse(
                        "$locale/$key must not mention $term",
                        value.contains(term, ignoreCase = true)
                    )
                }
                var index = value.indexOf('%')
                while (index >= 0) {
                    val tail = value.substring(index)
                    assertTrue(
                        "$locale/$key uses an unsupported format placeholder: $tail",
                        supportedPlaceholder.find(tail)?.range?.first == 0
                    )
                    index = value.indexOf('%', index + 1)
                }
            }
        }
    }

    private fun stringsFrom(file: File): Map<String, String> {
        assertTrue("Missing resource file: ${file.absolutePath}", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            repeat(nodes.length) { index ->
                val node = nodes.item(index)
                val key = node.attributes.getNamedItem("name").nodeValue
                assertFalse("Duplicate resource key: $key", containsKey(key))
                put(key, node.textContent)
            }
        }
    }
}
