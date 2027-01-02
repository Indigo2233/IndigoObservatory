package com.indigo.mobileobservatory.remote.hostguard

import kotlin.math.abs

/**
 * Root PMIC Bypass Charging (充电分离 / 旁路直供) controller with hardware current closed-loop safety.
 *
 * NOTE: Hardware sysfs control paths are built on top of standard Qualcomm / Xiaomi Surge MCA /
 * generic power_supply conventions (matching VR-25/acc patterns) and include an automatic
 * discharge-rollback guard. Not yet field-verified across physical rooted devices + PD hubs.
 */
internal class BypassChargingController(
    private val undoJournal: HostUndoJournal,
    private val candidates: List<SwitchProfile> = DEFAULT_SWITCH_PROFILES
) {
    data class SwitchProfile(
        val id: String,
        val path: String,
        val enableValue: String,
        val defaultRestoreValue: String,
        val useDynamicOriginalRestore: Boolean = true
    )

    data class SysfsSnapshot(
        val batteryCurrentMa: Int?,
        val batteryStatus: String?,
        val typeCPort: HostTypeCPortStatus
    )

    data class EvaluationResult(
        val phase: BypassChargingPhase,
        val activeNode: String?,
        val batteryCurrentMa: Int?,
        val typeCPort: HostTypeCPortStatus,
        val notice: String?
    )

    private val blacklistedSwitchIds = linkedSetOf<String>()
    private var hadDrainRollback: Boolean = false
    private var activeSwitch: SwitchProfile? = null
    private var activeRestoreCommand: String? = null
    private var phase: BypassChargingPhase = BypassChargingPhase.DISABLED
    private var engagedAtPercent: Int? = null
    private var probePolls: Int = 0
    private var consecutiveDrainPolls: Int = 0
    private var consecutiveIdlePolls: Int = 0
    private var lastNotice: String? = null

    suspend fun evaluate(
        config: HostGuardConfig,
        tier: HostPrivilegeTier,
        externalPower: Boolean,
        batteryPercent: Int?,
        runner: PrivilegedShellRunner
    ): EvaluationResult {
        val normalized = config.normalized()
        val sysfs = readSysfsTelemetry(tier, runner)

        if (!normalized.bypassChargingEnabled) {
            if (activeSwitch != null) {
                disengageActiveSwitch(runner, "已关闭旁路供电，恢复正常充电")
            }
            phase = BypassChargingPhase.DISABLED
            return snapshot(sysfs, null)
        }

        if (tier != HostPrivilegeTier.ROOT) {
            phase = BypassChargingPhase.NEED_ROOT
            return snapshot(sysfs, "旁路供电需要 Root 权限（ADB / Shizuku 受 SELinux 限制无法写充电芯片节点）")
        }

        // Safety Rule 1: If external power disconnects, restore normal charging immediately.
        if (!externalPower) {
            if (activeSwitch != null) {
                disengageActiveSwitch(runner, "检测到外部供电断开，已恢复默认充电通路")
            }
            phase = BypassChargingPhase.WAITING_EXTERNAL_POWER
            return snapshot(sysfs, lastNotice ?: "等待接入外部 PD 电源")
        }

        val percent = batteryPercent ?: 0
        // Safety Rule 2: Hysteresis floor — if battery drops to or below resume floor, charge back up!
        if (activeSwitch != null && batteryPercent != null && percent <= normalized.bypassResumePercent) {
            disengageActiveSwitch(
                runner,
                "电量降至 ${percent}%（低于恢复线 ${normalized.bypassResumePercent}%），已恢复充电回血"
            )
            phase = BypassChargingPhase.CHARGING_TO_THRESHOLD
            return snapshot(sysfs, lastNotice)
        }

        // If not currently engaged, check if we reached the engagement threshold
        if (activeSwitch == null) {
            if (phase == BypassChargingPhase.UNSUPPORTED_KERNEL ||
                phase == BypassChargingPhase.FALLBACK_DRAIN_DETECTED
            ) {
                return snapshot(sysfs, lastNotice)
            }
            if (batteryPercent != null && percent < normalized.bypassStartPercent) {
                phase = BypassChargingPhase.CHARGING_TO_THRESHOLD
                return snapshot(
                    sysfs,
                    "当前电量 ${percent}%，充至 ${normalized.bypassStartPercent}% 后自动切入旁路直供"
                )
            }
            return tryEngageNextCandidate(percent, sysfs, runner)
        }

        // Active switch is currently engaged -> run closed-loop current & SoC discharge watchdog!
        probePolls++
        val dischargingByStatus = sysfs.batteryStatus?.equals("Discharging", ignoreCase = true) == true
        val currentMa = sysfs.batteryCurrentMa
        val heavyDischargeCurrent = currentMa != null && (
            (dischargingByStatus && abs(currentMa) > DRAIN_CURRENT_THRESHOLD_MA) ||
                currentMa < -DRAIN_CURRENT_THRESHOLD_MA
            )
        val socDropped = engagedAtPercent != null && batteryPercent != null &&
            (engagedAtPercent!! - percent) >= 2

        if (heavyDischargeCurrent || socDropped) {
            consecutiveDrainPolls++
            consecutiveIdlePolls = 0
        } else {
            consecutiveDrainPolls = 0
            val nearZeroCurrent = currentMa != null && abs(currentMa) <= IDLE_CURRENT_WINDOW_MA
            val notChargingStable = sysfs.batteryStatus?.equals("Not charging", ignoreCase = true) == true ||
                sysfs.batteryStatus?.equals("Full", ignoreCase = true) == true
            if (nearZeroCurrent || notChargingStable) {
                consecutiveIdlePolls++
            }
        }

        if (consecutiveDrainPolls >= 2 || socDropped) {
            val failed = activeSwitch!!
            blacklistedSwitchIds.add(failed.id)
            hadDrainRollback = true
            val drainReason = "节点 ${failed.id} 开启后手机仍在耗电池电（非真旁路），已自动回退恢复充电"
            disengageActiveSwitch(runner, drainReason)
            // Try the next candidate switch if available; otherwise lock out fake bypass safely
            val remaining = candidates.any { it.id !in blacklistedSwitchIds }
            if (remaining && !socDropped) {
                return tryEngageNextCandidate(percent, sysfs, runner)
            }
            phase = BypassChargingPhase.FALLBACK_DRAIN_DETECTED
            lastNotice = drainReason
            return snapshot(sysfs, lastNotice)
        }

        if (phase == BypassChargingPhase.PROBING && (consecutiveIdlePolls >= 2 || probePolls >= 3)) {
            phase = BypassChargingPhase.ACTIVE_VERIFIED
            val currentLabel = currentMa?.let { "${it} mA" } ?: "稳定"
            lastNotice = "旁路供电已生效（节点 ${activeSwitch?.id} · 电池电流 $currentLabel）"
        }

        return snapshot(sysfs, lastNotice)
    }

    suspend fun resetAndRestore(runner: PrivilegedShellRunner) {
        if (activeSwitch != null) {
            disengageActiveSwitch(runner, null)
        }
        blacklistedSwitchIds.clear()
        hadDrainRollback = false
        phase = BypassChargingPhase.DISABLED
        lastNotice = null
    }

    private suspend fun tryEngageNextCandidate(
        batteryPercent: Int,
        sysfs: SysfsSnapshot,
        runner: PrivilegedShellRunner
    ): EvaluationResult {
        for (candidate in candidates) {
            if (candidate.id in blacklistedSwitchIds) continue
            val probe = runner.runShell(
                "if [ -e '${candidate.path}' ]; then cat '${candidate.path}' 2>/dev/null || echo '__WO__'; else echo '__MISSING__'; fi",
                requireRoot = true
            )
            if (!probe.isSuccess || probe.stdout.contains("__MISSING__")) {
                blacklistedSwitchIds.add(candidate.id)
                continue
            }
            val rawOriginal = probe.stdout.lineSequence().firstOrNull()?.trim().orEmpty()
            val restoreVal = if (
                candidate.useDynamicOriginalRestore &&
                rawOriginal.isNotBlank() &&
                rawOriginal != "__WO__" &&
                rawOriginal != candidate.enableValue &&
                rawOriginal.length <= 32 &&
                rawOriginal.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }
            ) {
                rawOriginal
            } else {
                candidate.defaultRestoreValue
            }
            val journalKey = "sysfs:${candidate.path}"
            val restoreCmd = "echo '$restoreVal' > '${candidate.path}'"
            undoJournal.recordUndo(journalKey, restoreCmd, requiresRoot = true)

            val write = runner.runShell(
                "chmod u+w '${candidate.path}' 2>/dev/null; echo '${candidate.enableValue}' > '${candidate.path}'",
                requireRoot = true
            )
            if (write.isSuccess) {
                activeSwitch = candidate
                activeRestoreCommand = restoreCmd
                engagedAtPercent = batteryPercent.takeIf { it > 0 }
                probePolls = 0
                consecutiveDrainPolls = 0
                consecutiveIdlePolls = 0
                phase = BypassChargingPhase.PROBING
                lastNotice = "已写入旁路节点 ${candidate.id}，正在校验电池电流是否归零…"
                return snapshot(sysfs, lastNotice)
            } else {
                undoJournal.removeUndo(journalKey)
                blacklistedSwitchIds.add(candidate.id)
            }
        }
        if (hadDrainRollback) {
            phase = BypassChargingPhase.FALLBACK_DRAIN_DETECTED
            if (lastNotice.isNullOrBlank()) {
                lastNotice = "检测到旁路节点开启后仍在耗电池电，已自动回退恢复正常充电"
            }
        } else {
            phase = BypassChargingPhase.UNSUPPORTED_KERNEL
            lastNotice = "未在该机型内核找到可用的旁路供电节点（保持正常充电）"
        }
        return snapshot(sysfs, lastNotice)
    }

    private suspend fun disengageActiveSwitch(runner: PrivilegedShellRunner, reason: String?) {
        val sw = activeSwitch ?: return
        val cmd = activeRestoreCommand ?: "echo '${sw.defaultRestoreValue}' > '${sw.path}'"
        val restored = runner.runShell(cmd, requireRoot = true)
        if (restored.isSuccess) {
            undoJournal.removeUndo("sysfs:${sw.path}")
        }
        activeSwitch = null
        activeRestoreCommand = null
        engagedAtPercent = null
        probePolls = 0
        consecutiveDrainPolls = 0
        consecutiveIdlePolls = 0
        if (reason != null) {
            lastNotice = reason
        }
    }

    private suspend fun readSysfsTelemetry(
        tier: HostPrivilegeTier,
        runner: PrivilegedShellRunner
    ): SysfsSnapshot {
        if (tier == HostPrivilegeTier.NONE) {
            return SysfsSnapshot(null, null, HostTypeCPortStatus())
        }
        val script = buildString {
            append("echo CUR:$(cat /sys/class/power_supply/battery/current_now 2>/dev/null);")
            append("echo STA:$(cat /sys/class/power_supply/battery/status 2>/dev/null);")
            append("echo DR:$(cat /sys/class/typec/port0/data_role 2>/dev/null);")
            append("echo PR:$(cat /sys/class/typec/port0/power_role 2>/dev/null)")
        }
        val res = runner.runShell(script, requireRoot = tier == HostPrivilegeTier.ROOT)
        if (!res.isSuccess) return SysfsSnapshot(null, null, HostTypeCPortStatus())
        var rawCur: String? = null
        var status: String? = null
        var dataRole: String? = null
        var powerRole: String? = null
        for (line in res.stdout.lineSequence()) {
            when {
                line.startsWith("CUR:") -> rawCur = line.removePrefix("CUR:").trim()
                line.startsWith("STA:") -> status = line.removePrefix("STA:").trim().takeIf { it.isNotEmpty() }
                line.startsWith("DR:") -> dataRole = parseBracketedRole(line.removePrefix("DR:"))
                line.startsWith("PR:") -> powerRole = parseBracketedRole(line.removePrefix("PR:"))
            }
        }
        return SysfsSnapshot(
            batteryCurrentMa = parseCurrentToMilliamps(rawCur),
            batteryStatus = status,
            typeCPort = HostTypeCPortStatus(dataRole = dataRole, powerRole = powerRole)
        )
    }

    private fun snapshot(sysfs: SysfsSnapshot, notice: String?): EvaluationResult =
        EvaluationResult(
            phase = phase,
            activeNode = activeSwitch?.path,
            batteryCurrentMa = sysfs.batteryCurrentMa,
            typeCPort = sysfs.typeCPort,
            notice = notice
        )

    companion object {
        private const val IDLE_CURRENT_WINDOW_MA = 65
        private const val DRAIN_CURRENT_THRESHOLD_MA = 120

        val DEFAULT_SWITCH_PROFILES = listOf(
            // 1. Xiaomi Surge MCA voter subsystem (HyperOS flagships)
            SwitchProfile(
                id = "xiaomi_mca_bypass",
                path = "/sys/class/xm_power/charger/charge_interface/charge_enable",
                enableValue = "bypass all 0",
                defaultRestoreValue = "bypass all 1",
                useDynamicOriginalRestore = false
            ),
            // 2. Explicit Qualcomm qcom-battery bypass node
            SwitchProfile(
                id = "qcom_bypass_enable",
                path = "/sys/class/qcom-battery/bypass_charging_enable",
                enableValue = "1",
                defaultRestoreValue = "0"
            ),
            // 3. Xiaomi smart_night idle node
            SwitchProfile(
                id = "xiaomi_smart_night",
                path = "/sys/class/xm_power/charger/smart_charge/smart_night",
                enableValue = "1",
                defaultRestoreValue = "0"
            ),
            // 4. Qualcomm / AOSP battery_charging_enabled (stops cell charge while keeping buck active)
            SwitchProfile(
                id = "battery_charging_enabled",
                path = "/sys/class/power_supply/battery/battery_charging_enabled",
                enableValue = "0",
                defaultRestoreValue = "1"
            ),
            // 5. Generic MSM input_suspend (verified by closed-loop drain detector!)
            SwitchProfile(
                id = "qcom_input_suspend",
                path = "/sys/class/power_supply/battery/input_suspend",
                enableValue = "1",
                defaultRestoreValue = "0"
            )
        )

        /**
         * Parses kernel `/sys/class/typec/port0/data_role` (`"[host] device"` -> `"host"`)
         * or plain single-token output (`"sink"` -> `"sink"`).
         */
        internal fun parseBracketedRole(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val open = trimmed.indexOf('[')
            val close = trimmed.indexOf(']', startIndex = (open + 1).coerceAtLeast(0))
            if (open >= 0 && close > open + 1) {
                return trimmed.substring(open + 1, close).trim().takeIf { it.isNotEmpty() }
            }
            return trimmed.split(Regex("\\s+")).firstOrNull()?.takeIf { it.isNotEmpty() }
        }

        /**
         * Normalizes Linux power_supply `current_now` to milliamps (`mA`).
         * Most Qualcomm/MTK PMICs report microamps (`µA`, e.g. `-450000` = `-450 mA`),
         * while some fuel gauges report milliamps directly (`-450`).
         */
        internal fun parseCurrentToMilliamps(raw: String?): Int? {
            val value = raw?.trim()?.toLongOrNull() ?: return null
            return if (abs(value) >= 5_000L) {
                (value / 1_000L).toInt()
            } else {
                value.toInt()
            }
        }
    }
}
