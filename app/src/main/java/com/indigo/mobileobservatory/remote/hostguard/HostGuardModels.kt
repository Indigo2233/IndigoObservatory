package com.indigo.mobileobservatory.remote.hostguard

import android.content.SharedPreferences
import org.json.JSONObject

enum class HostPrivilegeTier {
    NONE,
    SHIZUKU_SHELL,
    ROOT
}

enum class HostBlackoutMode {
    /** Original behavior: clear FLAG_KEEP_SCREEN_ON and let the OS lock/sleep the display. */
    ALLOW_SYSTEM_SLEEP,

    /**
     * Zero-permission trick: keep FLAG_KEEP_SCREEN_ON active so OEM ROMs never enter
     * screen-off throttling, while covering the window with #000000 pixels at minimum brightness.
     */
    OLED_BLACKOUT,

    /**
     * Shizuku / Root scrcpy-style mode: keep Android logically awake while cutting physical
     * display panel power via SurfaceControl.setDisplayPowerMode(POWER_MODE_OFF).
     */
    HARDWARE_PANEL_OFF
}

data class HostGuardConfig(
    val antiFreezeAudio: Boolean = true,
    val privilegedKeepAlive: Boolean = true,
    val disableMiuiPowerKeeper: Boolean = false,
    val blackoutMode: HostBlackoutMode = HostBlackoutMode.OLED_BLACKOUT,
    val bypassChargingEnabled: Boolean = false,
    val bypassStartPercent: Int = 60,
    val bypassResumePercent: Int = 45
) {
    fun normalized(): HostGuardConfig {
        val start = bypassStartPercent.coerceIn(30, 95)
        val resume = bypassResumePercent.coerceIn(20, (start - 5).coerceAtLeast(20))
        return copy(
            bypassStartPercent = start,
            bypassResumePercent = resume
        )
    }
}

enum class BypassChargingPhase {
    DISABLED,
    NEED_ROOT,
    WAITING_EXTERNAL_POWER,
    CHARGING_TO_THRESHOLD,
    PROBING,
    ACTIVE_VERIFIED,
    FALLBACK_DRAIN_DETECTED,
    UNSUPPORTED_KERNEL
}

data class HostTypeCPortStatus(
    val dataRole: String? = null,
    val powerRole: String? = null
) {
    val isConcurrentHostAndSink: Boolean
        get() = dataRole.equals("host", ignoreCase = true) &&
            powerRole.equals("sink", ignoreCase = true)
}

data class HostGuardRuntimeStatus(
    val privilegeTier: HostPrivilegeTier = HostPrivilegeTier.NONE,
    val shizukuRunning: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val wifiLowLatencyLocked: Boolean = false,
    val antiFreezeAudioActive: Boolean = false,
    val privilegedKeepAliveApplied: Boolean = false,
    val oomProtected: Boolean = false,
    val usbAutosuspendDisabled: Boolean = false,
    val blackoutCurtainActive: Boolean = false,
    val physicalPanelPoweredOff: Boolean = false,
    val bypassPhase: BypassChargingPhase = BypassChargingPhase.DISABLED,
    val activeBypassNode: String? = null,
    val batteryCurrentMa: Int? = null,
    val typeCPort: HostTypeCPortStatus = HostTypeCPortStatus(),
    val lastNotice: String? = null
)

data class ShellCommandResult(
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = ""
) {
    val isSuccess: Boolean get() = exitCode == 0
}

internal interface PrivilegedShellRunner {
    suspend fun probePrivilegeTier(): HostPrivilegeTier
    suspend fun runShell(command: String, requireRoot: Boolean = false): ShellCommandResult
    suspend fun setPhysicalDisplayPower(poweredOn: Boolean): Boolean
}

/**
 * Crash-safe undo journal so any kernel sysfs write, package disable, or OOM adjustment
 * is deterministically reverted on service stop OR on the next app launch after a crash.
 */
internal interface HostUndoJournal {
    fun recordUndo(key: String, restoreShellCommand: String, requiresRoot: Boolean)
    fun removeUndo(key: String)
    fun pendingEntries(): List<UndoEntry>
    fun clear()

    data class UndoEntry(
        val key: String,
        val restoreCommand: String,
        val requiresRoot: Boolean
    )
}

internal class InMemoryUndoJournal : HostUndoJournal {
    private val map = linkedMapOf<String, HostUndoJournal.UndoEntry>()

    override fun recordUndo(key: String, restoreShellCommand: String, requiresRoot: Boolean) {
        if (!map.containsKey(key)) {
            map[key] = HostUndoJournal.UndoEntry(key, restoreShellCommand, requiresRoot)
        }
    }

    override fun removeUndo(key: String) {
        map.remove(key)
    }

    override fun pendingEntries(): List<HostUndoJournal.UndoEntry> =
        map.values.toList().asReversed()

    override fun clear() {
        map.clear()
    }
}

internal class SharedPreferencesUndoJournal(
    private val prefs: SharedPreferences
) : HostUndoJournal {
    override fun recordUndo(key: String, restoreShellCommand: String, requiresRoot: Boolean) {
        val current = loadMap()
        // Keep the original baseline undo value if the same key is written multiple times.
        if (current.containsKey(key)) return
        current[key] = HostUndoJournal.UndoEntry(key, restoreShellCommand, requiresRoot)
        saveMap(current)
    }

    override fun removeUndo(key: String) {
        val current = loadMap()
        if (current.remove(key) != null) {
            saveMap(current)
        }
    }

    override fun pendingEntries(): List<HostUndoJournal.UndoEntry> =
        loadMap().values.toList().asReversed()

    override fun clear() {
        prefs.edit().remove(KEY_ENTRIES).commit()
    }

    private fun loadMap(): LinkedHashMap<String, HostUndoJournal.UndoEntry> {
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return linkedMapOf()
        val out = linkedMapOf<String, HostUndoJournal.UndoEntry>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val item = obj.optJSONObject(k) ?: continue
                val cmd = item.optString("cmd", "")
                if (cmd.isNotBlank()) {
                    out[k] = HostUndoJournal.UndoEntry(
                        key = k,
                        restoreCommand = cmd,
                        requiresRoot = item.optBoolean("root", false)
                    )
                }
            }
        }
        return out
    }

    private fun saveMap(entries: Map<String, HostUndoJournal.UndoEntry>) {
        val root = JSONObject()
        for ((k, v) in entries) {
            root.put(
                k,
                JSONObject()
                    .put("cmd", v.restoreCommand)
                    .put("root", v.requiresRoot)
            )
        }
        // Use synchronous commit() so the journal hits flash storage before we touch kernel sysfs.
        prefs.edit().putString(KEY_ENTRIES, root.toString()).commit()
    }

    private companion object {
        const val KEY_ENTRIES = "pending_undo_entries_v1"
    }
}
