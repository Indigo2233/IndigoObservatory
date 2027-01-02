package com.indigo.mobileobservatory.remote.hostguard

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostGuardAndBypassChargingTest {

    private class FakeSysfsAndShellRunner(
        var tier: HostPrivilegeTier = HostPrivilegeTier.ROOT
    ) : PrivilegedShellRunner {
        val files = linkedMapOf<String, String>()
        val executedCommands = mutableListOf<String>()
        var currentNowRaw: String = "0"
        var batteryStatus: String = "Not charging"
        var dataRoleRaw: String = "[host] device"
        var powerRoleRaw: String = "source [sink]"
        var powerKeeperEnabled: Boolean = true
        var displayPoweredOn: Boolean = true

        override suspend fun probePrivilegeTier(): HostPrivilegeTier = tier

        override suspend fun setPhysicalDisplayPower(poweredOn: Boolean): Boolean {
            if (tier == HostPrivilegeTier.NONE) return false
            displayPoweredOn = poweredOn
            return true
        }

        override suspend fun runShell(command: String, requireRoot: Boolean): ShellCommandResult {
            executedCommands.add(command)
            if (tier == HostPrivilegeTier.NONE) {
                return ShellCommandResult(126, stderr = "No privilege")
            }
            if (requireRoot && tier != HostPrivilegeTier.ROOT) {
                return ShellCommandResult(126, stderr = "Root required")
            }

            // Telemetry read
            if (command.contains("echo CUR:")) {
                val out = buildString {
                    appendLine("CUR:$currentNowRaw")
                    appendLine("STA:$batteryStatus")
                    appendLine("DR:$dataRoleRaw")
                    append("PR:$powerRoleRaw")
                }
                return ShellCommandResult(0, stdout = out)
            }

            // Node existence & original value probe
            val probeRegex = Regex("""if \[ -e '([^']+)' \]""")
            probeRegex.find(command)?.let { match ->
                val path = match.groupValues[1]
                val content = files[path]
                return if (content == null) {
                    ShellCommandResult(0, stdout = "__MISSING__")
                } else {
                    ShellCommandResult(0, stdout = content)
                }
            }

            // Sysfs write: echo 'VAL' > 'PATH'
            val writeRegex = Regex("""echo '([^']*)' > '([^']+)'""")
            writeRegex.find(command)?.let { match ->
                val value = match.groupValues[1]
                val path = match.groupValues[2]
                files[path] = value
                return ShellCommandResult(0)
            }

            if (command.contains("pm list packages -e com.miui.powerkeeper")) {
                val out = if (powerKeeperEnabled) "package:com.miui.powerkeeper" else ""
                return ShellCommandResult(0, stdout = out)
            }
            if (command.contains("pm disable-user --user 0 com.miui.powerkeeper")) {
                powerKeeperEnabled = false
                return ShellCommandResult(0)
            }
            if (command.contains("pm enable com.miui.powerkeeper")) {
                powerKeeperEnabled = true
                return ShellCommandResult(0)
            }

            return ShellCommandResult(0)
        }
    }

    @Test
    fun parsesTypeCBracketedRolesAndMicroampBatteryCurrents() {
        assertEquals("host", BypassChargingController.parseBracketedRole("[host] device"))
        assertEquals("sink", BypassChargingController.parseBracketedRole("source [sink]"))
        assertEquals("host", BypassChargingController.parseBracketedRole("host"))
        assertNull(BypassChargingController.parseBracketedRole("   "))

        assertEquals(-450, BypassChargingController.parseCurrentToMilliamps("-450000"))
        assertEquals(12, BypassChargingController.parseCurrentToMilliamps("12400"))
        assertEquals(-8, BypassChargingController.parseCurrentToMilliamps("-8"))
        assertEquals(0, BypassChargingController.parseCurrentToMilliamps("0"))
    }

    @Test
    fun trueHardwareBypassEngagesAtThresholdVerifiesZeroCurrentAndRestoresOnUnplug() = runTest {
        val journal = InMemoryUndoJournal()
        val runner = FakeSysfsAndShellRunner(tier = HostPrivilegeTier.ROOT).apply {
            files["/sys/class/qcom-battery/bypass_charging_enable"] = "0"
            currentNowRaw = "1800000" // +1800 mA charging initially
            batteryStatus = "Charging"
        }
        val controller = BypassChargingController(journal)
        val cfg = HostGuardConfig(
            bypassChargingEnabled = true,
            bypassStartPercent = 60,
            bypassResumePercent = 45
        )

        // 1. Below 60% threshold -> keeps charging normally
        val below = controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 52, runner = runner)
        assertEquals(BypassChargingPhase.CHARGING_TO_THRESHOLD, below.phase)
        assertEquals("0", runner.files["/sys/class/qcom-battery/bypass_charging_enable"])
        assertTrue(below.typeCPort.isConcurrentHostAndSink)

        // 2. Reaches 65% -> engages qcom_bypass_enable and records undo journal BEFORE writing
        val probing = controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 65, runner = runner)
        assertEquals(BypassChargingPhase.PROBING, probing.phase)
        assertEquals("1", runner.files["/sys/class/qcom-battery/bypass_charging_enable"])
        assertEquals(1, journal.pendingEntries().size)

        // 3. PMIC settles to ~6 mA idle current -> 2 polls confirm ACTIVE_VERIFIED
        runner.currentNowRaw = "-6000" // -6 mA
        runner.batteryStatus = "Not charging"
        controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 65, runner = runner)
        val verified = controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 65, runner = runner)
        assertEquals(BypassChargingPhase.ACTIVE_VERIFIED, verified.phase)
        assertEquals(-6, verified.batteryCurrentMa)

        // 4. External power cable kicked loose -> immediately restores normal charging & clears journal
        val unplugged = controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = false, batteryPercent = 65, runner = runner)
        assertEquals(BypassChargingPhase.WAITING_EXTERNAL_POWER, unplugged.phase)
        assertEquals("0", runner.files["/sys/class/qcom-battery/bypass_charging_enable"])
        assertTrue(journal.pendingEntries().isEmpty())
    }

    @Test
    fun fakeInputSuspendCausingBatteryDrainAutomaticallyRollsBackToNormalCharging() = runTest {
        val journal = InMemoryUndoJournal()
        val runner = FakeSysfsAndShellRunner(tier = HostPrivilegeTier.ROOT).apply {
            // Only generic input_suspend exists on this device, and setting it to 1 drains battery!
            files["/sys/class/power_supply/battery/input_suspend"] = "0"
            currentNowRaw = "-580000" // -580 mA heavy battery drain!
            batteryStatus = "Discharging"
        }
        val controller = BypassChargingController(journal)
        val cfg = HostGuardConfig(bypassChargingEnabled = true, bypassStartPercent = 60, bypassResumePercent = 45)

        // Poll 1: writes input_suspend = 1
        val step1 = controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 75, runner = runner)
        assertEquals(BypassChargingPhase.PROBING, step1.phase)
        assertEquals("1", runner.files["/sys/class/power_supply/battery/input_suspend"])

        // Poll 2 & Poll 3: closed-loop watchdog observes -580 mA Discharging twice -> ROLLS BACK!
        controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 75, runner = runner)
        val rolledBack = controller.evaluate(cfg, HostPrivilegeTier.ROOT, externalPower = true, batteryPercent = 75, runner = runner)

        assertEquals(BypassChargingPhase.FALLBACK_DRAIN_DETECTED, rolledBack.phase)
        assertEquals(
            "Expected input_suspend to be restored to 0 so battery does not drain overnight",
            "0",
            runner.files["/sys/class/power_supply/battery/input_suspend"]
        )
        assertTrue(journal.pendingEntries().isEmpty())
    }

    @Test
    fun bypassClearlyReportsRootRequirementUnderShizukuShellWithoutTouchingSysfs() = runTest {
        val journal = InMemoryUndoJournal()
        val runner = FakeSysfsAndShellRunner(tier = HostPrivilegeTier.SHIZUKU_SHELL).apply {
            files["/sys/class/qcom-battery/bypass_charging_enable"] = "0"
        }
        val controller = BypassChargingController(journal)
        val cfg = HostGuardConfig(bypassChargingEnabled = true)

        val result = controller.evaluate(cfg, HostPrivilegeTier.SHIZUKU_SHELL, externalPower = true, batteryPercent = 85, runner = runner)
        assertEquals(BypassChargingPhase.NEED_ROOT, result.phase)
        assertEquals("0", runner.files["/sys/class/qcom-battery/bypass_charging_enable"])
        assertTrue(journal.pendingEntries().isEmpty())
    }

    @Test
    fun keepAliveEnhancerAppliesShizukuAndRootProtectionsAndRevertsViaUndoJournal() = runTest {
        val journal = InMemoryUndoJournal()
        val runner = FakeSysfsAndShellRunner(tier = HostPrivilegeTier.ROOT)
        val enhancer = HostKeepAliveEnhancer("com.indigo.mobileobservatory", journal)
        val cfg = HostGuardConfig(
            privilegedKeepAlive = true,
            disableMiuiPowerKeeper = true
        )

        val applied = enhancer.applyForSession(cfg, HostPrivilegeTier.ROOT, appPid = 4321, runner = runner)
        assertTrue(applied.shellWhitelisted)
        assertTrue(applied.oomProtected)
        assertTrue(applied.usbAutosuspendDisabled)
        assertTrue(applied.miuiPowerKeeperFrozen)
        assertFalse(runner.powerKeeperEnabled)
        assertEquals("-900", runner.files["/proc/4321/oom_score_adj"])

        // Reverting via journal restores PowerKeeper and clears journal entries
        enhancer.revertAllPending(runner)
        assertTrue(runner.powerKeeperEnabled)
        assertTrue(journal.pendingEntries().isEmpty())
    }
}
