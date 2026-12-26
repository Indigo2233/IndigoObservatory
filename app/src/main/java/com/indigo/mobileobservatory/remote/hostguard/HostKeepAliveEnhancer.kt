package com.indigo.mobileobservatory.remote.hostguard

/**
 * Applies and cleanly reverts Shizuku (`UID 2000`) and Root (`UID 0`) background survival
 * & USB OTG stability protections for an overnight telescope-side Host phone.
 */
internal class HostKeepAliveEnhancer(
    private val packageName: String,
    private val undoJournal: HostUndoJournal
) {
    data class ApplySummary(
        val shellWhitelisted: Boolean,
        val oomProtected: Boolean,
        val usbAutosuspendDisabled: Boolean,
        val miuiPowerKeeperFrozen: Boolean
    )

    suspend fun applyForSession(
        config: HostGuardConfig,
        tier: HostPrivilegeTier,
        appPid: Int,
        runner: PrivilegedShellRunner
    ): ApplySummary {
        if (!config.privilegedKeepAlive || tier == HostPrivilegeTier.NONE) {
            return ApplySummary(
                shellWhitelisted = false,
                oomProtected = false,
                usbAutosuspendDisabled = false,
                miuiPowerKeeperFrozen = false
            )
        }

        // 1. Shizuku (UID 2000) + Root (UID 0) common protections:
        // - Doze whitelist
        // - AppOps background + wake_lock exemptions
        // - Active standby bucket
        // - Android 12+ Phantom Process Killer disable (protects child astap_cli plate solves)
        // - Keep Wi-Fi awake during sleep
        val shellScript = buildKeeperShellCommands(packageName).joinToString("; ")
        val shellRes = runner.runShell(shellScript, requireRoot = false)

        // 2. Optional Xiaomi / HyperOS com.miui.powerkeeper temporary freeze (journaled!)
        var powerKeeperFrozen = false
        if (config.disableMiuiPowerKeeper) {
            val check = runner.runShell(
                "pm list packages -e com.miui.powerkeeper",
                requireRoot = false
            )
            if (check.isSuccess && check.stdout.contains("package:com.miui.powerkeeper")) {
                undoJournal.recordUndo(
                    key = KEY_POWERKEEPER,
                    restoreShellCommand = "pm enable com.miui.powerkeeper >/dev/null 2>&1 || true",
                    requiresRoot = false
                )
                val freeze = runner.runShell(
                    "pm disable-user --user 0 com.miui.powerkeeper",
                    requireRoot = false
                )
                if (freeze.isSuccess) {
                    powerKeeperFrozen = true
                } else {
                    undoJournal.removeUndo(KEY_POWERKEEPER)
                }
            }
        }

        // 3. Root-exclusive kernel protections: OOM immunity (-900) + disable USB autosuspend
        var oomProtected = false
        var usbLockedOn = false
        if (tier == HostPrivilegeTier.ROOT && appPid > 0) {
            val oomPath = "/proc/$appPid/oom_score_adj"
            undoJournal.recordUndo(
                key = KEY_OOM,
                restoreShellCommand = "if [ -w '$oomPath' ]; then echo '0' > '$oomPath'; fi",
                requiresRoot = true
            )
            val oomRes = runner.runShell("echo '-900' > '$oomPath'", requireRoot = true)
            oomProtected = oomRes.isSuccess
            if (!oomProtected) undoJournal.removeUndo(KEY_OOM)

            val usbRes = runner.runShell(
                "for f in /sys/bus/usb/devices/*/power/control; do [ -w \"\$f\" ] && echo on > \"\$f\"; done",
                requireRoot = true
            )
            usbLockedOn = usbRes.isSuccess
        }

        return ApplySummary(
            shellWhitelisted = shellRes.isSuccess,
            oomProtected = oomProtected,
            usbAutosuspendDisabled = usbLockedOn,
            miuiPowerKeeperFrozen = powerKeeperFrozen
        )
    }

    suspend fun revertAllPending(runner: PrivilegedShellRunner) {
        val entries = undoJournal.pendingEntries()
        for (entry in entries) {
            val res = runner.runShell(entry.restoreCommand, requireRoot = entry.requiresRoot)
            if (res.isSuccess || !entry.requiresRoot) {
                undoJournal.removeUndo(entry.key)
            }
        }
    }

    companion object {
        private const val KEY_POWERKEEPER = "pkg:com.miui.powerkeeper"
        private const val KEY_OOM = "proc:oom_score_adj"

        internal fun buildKeeperShellCommands(packageName: String): List<String> = listOf(
            "dumpsys deviceidle whitelist +$packageName >/dev/null 2>&1 || cmd deviceidle whitelist +$packageName >/dev/null 2>&1 || true",
            "cmd appops set $packageName RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true",
            "cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true",
            "cmd appops set $packageName WAKE_LOCK allow >/dev/null 2>&1 || true",
            "am set-standby-bucket $packageName active >/dev/null 2>&1 || true",
            "device_config put activity_manager max_phantom_processes 2147483647 >/dev/null 2>&1 || true",
            "settings put global settings_enable_monitor_phantom_procs false >/dev/null 2>&1 || true",
            "settings put global wifi_sleep_policy 2 >/dev/null 2>&1 || true"
        )
    }
}
