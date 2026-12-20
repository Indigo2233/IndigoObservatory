package com.indigo.mobileobservatory.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the shared star-map slew-rate capability gate and manual jog wiring. */
class StarMapSlewRateGateWiringTest {
    private fun read(path: String): String = File(path).readText()
        .replace("\r\n", "\n")
        .replace("\r", "\n")

    private fun section(source: String, start: String, end: String): String {
        val startIndex = source.indexOf(start)
        assertTrue("Missing section start: $start", startIndex >= 0)
        val endIndex = source.indexOf(end, startIndex)
        assertTrue("Missing section end: $end", endIndex > startIndex)
        return source.substring(startIndex, endIndex)
    }

    @Test
    fun nativeAndRemoteStarMapBindingsSupplyHostSlewRateCapability() {
        val native = read(
            "src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapScreen.kt"
        )
        val remote = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryStarMapScreen.kt"
        )
        val page = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapPage.kt"
        )
        val hud = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapHud.kt"
        )

        assertTrue(page.contains("val canSetSlewRate: Boolean = false"))
        assertTrue(page.contains("internal fun starMapMountRateChangeAvailable(mount: StarMapPageMount): Boolean"))
        assertTrue(page.contains("mount.connected && mount.canManualMove && mount.canSetSlewRate"))
        assertTrue(
            page.contains(
                "canManualMove = mount.canManualMove,\n" +
                    "                        canSetSlewRate = starMapMountRateChangeAvailable(mount),"
            )
        )

        assertTrue(
            native.contains(
                "canManualMove = mountConnected && mountPointingCapabilities.manualMove,\n" +
                    "                canSetSlewRate = mountConnected && mountPointingCapabilities.manualMove,"
            )
        )
        assertTrue(
            remote.contains(
                "canManualMove = mount.canManualMove,\n" +
                    "            canSetSlewRate = mount.canSetSlewRate,"
            )
        )

        assertTrue(hud.contains("    canManualMove: Boolean,\n    canSetSlewRate: Boolean,\n    canHome: Boolean,"))
        assertTrue(
            hud.contains(
                "MountControls(\n" +
                    "                        canManualMove = canManualMove,\n" +
                    "                        canSetSlewRate = canSetSlewRate,"
            )
        )
        assertTrue(
            hud.contains(
                "private fun MountControls(\n" +
                    "    canManualMove: Boolean,\n" +
                    "    canSetSlewRate: Boolean,\n" +
                    "    moveEnabled: Boolean,"
            )
        )
    }

    @Test
    fun unsupportedRateHidesSelectableMenuAndPreservesManualJogStop() {
        val hud = read(
            "../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/StarMapHud.kt"
        )
        val mountControls = section(
            hud,
            "private fun MountControls(",
            "/**\n * Always-on abort chrome"
        )

        assertTrue(mountControls.contains("val rateMenuEnabled = canSetSlewRate && moveEnabled"))
        assertTrue(
            mountControls.contains(
                "if (canSetSlewRate) {\n" +
                    "                        Modifier.clickable(enabled = rateMenuEnabled, role = Role.Button) { expanded = true }\n" +
                    "                    } else {"
            )
        )
        assertTrue(
            Regex(
                """if \(canSetSlewRate\) \{\s*Icon\(Icons\.Default\.ArrowDropDown"""
            ).containsMatchIn(mountControls)
        )
        assertTrue(
            Regex(
                """if \(canSetSlewRate\) \{\s*DropdownMenu\(\s*expanded = expanded && rateMenuEnabled"""
            ).containsMatchIn(mountControls)
        )
        assertFalse(mountControls.contains(".clickable(enabled = moveEnabled"))
        assertFalse(mountControls.contains("expanded = expanded && moveEnabled"))

        assertTrue(mountControls.contains("Text(rate.label"))
        assertTrue(mountControls.contains("if (canManualMove) Direction(\"N\", Res.string.move_north, MountDirection.NORTH)"))
        assertTrue(mountControls.contains("if (canManualMove) Direction(\"W\", Res.string.move_west, MountDirection.WEST)"))
        assertTrue(mountControls.contains("if (canManualMove) Direction(\"E\", Res.string.move_east, MountDirection.EAST)"))
        assertTrue(mountControls.contains("if (canManualMove) Direction(\"S\", Res.string.move_south, MountDirection.SOUTH)"))
        assertTrue(
            mountControls.contains(
                "StarMapMountDirectionButton(\n" +
                    "            label, stringResource(description), direction, moveEnabled, onMoveStart, onMoveStop\n" +
                    "        )"
            )
        )
        assertTrue(hud.contains("return@awaitMountPresses { release(direction) }"))
    }
}
