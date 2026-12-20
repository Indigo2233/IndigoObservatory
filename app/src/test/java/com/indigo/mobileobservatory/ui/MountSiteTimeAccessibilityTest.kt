package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the shared mount site/time flow against Compose Web's stale AX owner
 * after closing a Dialog layer.
 */
class MountSiteTimeAccessibilityTest {
    private fun read(path: String): String = File(path).readText()

    @Test
    fun siteTimeControlsStayInCompositionAndCloseWithoutDialogLayer() {
        val screen = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/SharedMountControlScreen.kt"
        )

        // Compose Web 1.9.3 loses the main semantics owner when a Dialog layer is
        // removed. The site/time flow must stay in the main composition.
        assertFalse(screen.contains("AlertDialog("))
        assertFalse(screen.contains("MountSiteTimeDialog("))
        assertTrue(screen.contains("private fun MountSiteTimePanel("))
        assertTrue(screen.contains("MountSiteTimePanel(mount, actions, onDismiss = { showSiteTime = false })"))
        assertTrue(screen.contains(".testTag(\"mount-site-time-panel\")"))
        assertTrue(screen.contains("ObservatoryPopupBackHandler(enabled = !syncing, onBack = onDismiss)"))

        // Every read/write action keeps its existing behavior and closes the panel.
        assertTrue(screen.contains("actions.readMountSite(); onDismiss()"))
        assertTrue(screen.contains("actions.readMountTime(); onDismiss()"))
        assertTrue(screen.contains("actions.syncMountTime(); onDismiss()"))
        assertTrue(screen.contains("actions.syncPhoneSite()"))
        assertTrue(screen.contains("actions.setMountSite(latitude, longitude)"))
        assertTrue(screen.contains("Res.string.wf_mount_site_time"))
        assertTrue(screen.contains("Res.string.mount_to_app"))
        assertTrue(screen.contains("Res.string.mount_time_to_app"))
        assertTrue(screen.contains("Res.string.phone_to_mount"))
        assertTrue(screen.contains("Res.string.phone_time_to_mount"))
        assertTrue(screen.contains("Res.string.mount_write_site"))
        assertTrue(screen.contains("Res.string.sync_site_hint"))
    }
}
