package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.mount.MountMotionState
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_apply
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_backlash
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_backlash_direction
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_bidirectional
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_coarse_step
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_cover_closed_angle
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_cover_hint
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_cover_open_angle
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_cover_working_angle
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_dc_output
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_default_brightness
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_default_format
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_default_gain
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_default_offset
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_default_readout
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_dew_heater
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_device_changed
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_discard
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_failed
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_fine_step
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_focus_zero
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_focus_zero_confirm
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_invalid
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_keep
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_max_step
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_motor_hold
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_off
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_on
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_overscan
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_partial_applied
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_partial_no_readback
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_read_only
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_readback_unavailable
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_readback_unconfirmed
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_reverse
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_reverse_direction
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_save_leave
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_saved
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_saving
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_slot_count
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_slot_n
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_steps_per_degree
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_title
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_unavailable
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_unsaved_message
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_unsaved_title
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_usb_master
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_usb_output
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_use_current_device
import com.indigo.mobileobservatory.remote.shared.resources.equipment_settings_valid_range
import com.indigo.mobileobservatory.remote.shared.resources.observatory_cancel
import com.indigo.mobileobservatory.remote.shared.resources.observatory_device_cover
import com.indigo.mobileobservatory.remote.shared.resources.observatory_device_filter_wheel
import com.indigo.mobileobservatory.remote.shared.resources.observatory_device_focuser
import com.indigo.mobileobservatory.remote.shared.resources.observatory_device_main_camera
import com.indigo.mobileobservatory.remote.shared.resources.observatory_device_power_box
import com.indigo.mobileobservatory.remote.shared.resources.observatory_device_rotator
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import org.jetbrains.compose.resources.stringResource

enum class ObservatoryEquipmentSettingsKind {
    CAMERA,
    FOCUSER,
    COVER,
    FILTER_WHEEL,
    ROTATOR,
    POWER_BOX
}

data class ObservatoryEquipmentSettingsChoice(
    val key: String,
    val label: String
)

data class ObservatoryEquipmentSettingsRange(
    val label: String,
    val unit: String? = null,
    val min: Float,
    val max: Float
)

data class ObservatoryEquipmentCameraSettings(
    val nativeReadoutModes: List<ObservatoryEquipmentSettingsChoice> = emptyList(),
    val readoutModes: List<ObservatoryEquipmentSettingsChoice> = emptyList(),
    val gain: ObservatoryEquipmentSettingsRange? = null,
    val pixelFormats: List<ObservatoryEquipmentSettingsChoice> = emptyList(),
    val offset: ObservatoryEquipmentSettingsRange? = null,
    val supportsOverscan: Boolean = false
)

data class ObservatoryEquipmentCoverSettings(
    val maxBrightness: Int,
    val showAngleHint: Boolean = true
)

enum class ObservatoryEquipmentPowerTargetKind {
    DC,
    USB_MASTER,
    USB,
    DEW
}

data class ObservatoryEquipmentPowerTarget(
    val key: String,
    val kind: ObservatoryEquipmentPowerTargetKind,
    val number: Int = 1
)

data class ObservatoryEquipmentSettingsSnapshot(
    val deviceKey: String,
    val kind: ObservatoryEquipmentSettingsKind,
    val title: String,
    val connected: Boolean,
    val values: Map<String, String>,
    val camera: ObservatoryEquipmentCameraSettings? = null,
    val cover: ObservatoryEquipmentCoverSettings? = null,
    val powerTargets: List<ObservatoryEquipmentPowerTarget> = emptyList(),
    val rotatorSupportsHold: Boolean = true,
    val busy: Boolean = false
)

enum class ObservatoryEquipmentSettingsFailureKind {
    FAILED,
    DEVICE_CHANGED,
    READ_ONLY,
    PARTIAL,
    READBACK
}

data class ObservatoryEquipmentSettingsFailure(
    val kind: ObservatoryEquipmentSettingsFailureKind = ObservatoryEquipmentSettingsFailureKind.FAILED,
    val detail: String = "",
    val appliedKeys: List<String> = emptyList(),
    val readback: Map<String, String> = emptyMap()
) {
    companion object {
        fun fromDetail(detail: String): ObservatoryEquipmentSettingsFailure = when (detail) {
            "device_changed" -> ObservatoryEquipmentSettingsFailure(
                ObservatoryEquipmentSettingsFailureKind.DEVICE_CHANGED,
                detail
            )
            "read_only" -> ObservatoryEquipmentSettingsFailure(
                ObservatoryEquipmentSettingsFailureKind.READ_ONLY,
                detail
            )
            else -> ObservatoryEquipmentSettingsFailure(
                ObservatoryEquipmentSettingsFailureKind.FAILED,
                detail
            )
        }
    }
}

private val READBACK_TOGGLE_KEYS = setOf(
    "overscan", "direction", "backlashDirection", "bidirectional", "reverse", "hold"
)

/** Host-side equipment identity and command boundary; platform system permissions never cross it. */
@Stable
interface ObservatoryEquipmentSettingsHost {
    fun isAvailable(deviceKey: String): Boolean = deviceKey != "cooler"

    @Composable
    fun rememberSnapshot(deviceKey: String): ObservatoryEquipmentSettingsSnapshot?

    fun save(
        deviceKey: String,
        kind: ObservatoryEquipmentSettingsKind,
        fields: Map<String, String>,
        onApplied: (Map<String, String>) -> Unit,
        onFailure: (ObservatoryEquipmentSettingsFailure) -> Unit
    )

    fun resetFocuserZero(
        deviceKey: String,
        expectedDeviceKey: String,
        onFailure: (ObservatoryEquipmentSettingsFailure) -> Unit
    ) {}
}

/** Syncs the shared draft and save state into Android's native settings exit guard. */
@Stable
class ObservatoryEquipmentSettingsExitBridge {
    var dirty: Boolean by mutableStateOf(false)
    var canSave: Boolean by mutableStateOf(false)
    var saving: Boolean by mutableStateOf(false)
    var saveError: String? by mutableStateOf(null)
    var save: () -> Unit = {}
    var clearDraft: () -> Unit = {}
    var onSync: (
        dirty: Boolean,
        canSave: Boolean,
        saving: Boolean,
        saveError: String?,
        save: () -> Unit,
        clearDraft: () -> Unit
    ) -> Unit = { _, _, _, _, _, _ -> }
}

/** Wire keys shared with the native power-box name store. */
object ObservatoryPowerInterfaceKeys {
    const val MAX_LENGTH = 40
    fun dc(commandAddress: Int): String = "dc:$commandAddress"
    fun usbMaster(commandAddress: Int): String = "usb-master:$commandAddress"
    fun usb(commandAddress: Int): String = "usb:$commandAddress"
    fun dew(channel: Int): String = "dew:$channel"
}

internal data class ObservatoryEquipmentSettingsDraft(
    val deviceKey: String,
    val original: Map<String, String>,
    val fields: Map<String, String> = original,
    val revision: Int = 0
) {
    val dirty: Boolean get() = fields != original

    fun edit(key: String, value: String): ObservatoryEquipmentSettingsDraft =
        if (fields[key] == value) this else copy(fields = fields + (key to value), revision = revision + 1)

    fun saved(applied: Map<String, String>, savedRevision: Int): ObservatoryEquipmentSettingsDraft =
        copy(original = applied, fields = if (revision == savedRevision) applied else fields)

    fun encode(): List<String> = buildList {
        add(deviceKey)
        add(revision.toString())
        add(original.size.toString())
        original.keys.sorted().forEach { key -> add(key); add(original.getValue(key)) }
        add(fields.size.toString())
        fields.keys.sorted().forEach { key -> add(key); add(fields.getValue(key)) }
    }

    companion object {
        val saver = listSaver<ObservatoryEquipmentSettingsDraft?, String>(
            save = { it?.encode().orEmpty() },
            restore = { values -> decode(values) }
        )

        fun decode(values: List<String>): ObservatoryEquipmentSettingsDraft? = runCatching {
            var index = 0
            require(values.isNotEmpty())
            val key = values[index++]
            val revision = values[index++].toInt()
            fun readFields(): Map<String, String> = buildMap {
                val count = values[index++].toInt()
                require(count in 0..128)
                repeat(count) {
                    require(index + 1 < values.size)
                    put(values[index++], values[index++])
                }
            }
            val original = readFields()
            val fields = readFields()
            require(index == values.size)
            ObservatoryEquipmentSettingsDraft(key, original, fields, revision)
        }.getOrNull()
    }
}

private enum class SettingsValidation {
    TEXT,
    INTEGER,
    DECIMAL,
    OPTIONAL_INTEGER,
    OPTIONAL_DECIMAL,
    LENGTH,
    CHOICE,
    TOGGLE
}

private data class SettingsFieldUi(
    val key: String,
    val label: String,
    val rangeText: String? = null,
    val choices: List<Pair<String, String>> = emptyList(),
    val toggle: Boolean = false,
    val numeric: Boolean = true,
    val validation: SettingsValidation = SettingsValidation.TEXT,
    val minInt: Int = Int.MIN_VALUE,
    val maxInt: Int = Int.MAX_VALUE,
    val minFloat: Float = -Float.MAX_VALUE,
    val maxFloat: Float = Float.MAX_VALUE,
    val maxLength: Int = Int.MAX_VALUE
) {
    fun valid(value: String): Boolean = when (validation) {
        SettingsValidation.TEXT, SettingsValidation.TOGGLE -> true
        SettingsValidation.INTEGER -> value.toIntOrNull()?.let { it in minInt..maxInt } == true
        SettingsValidation.OPTIONAL_INTEGER -> value.isBlank() || value.toIntOrNull()?.let { it in minInt..maxInt } == true
        SettingsValidation.DECIMAL -> value.toFloatOrNull()?.let { it.isFinite() && it in minFloat..maxFloat } == true
        SettingsValidation.OPTIONAL_DECIMAL -> value.isBlank() ||
            value.toFloatOrNull()?.let { it.isFinite() && it in minFloat..maxFloat } == true
        SettingsValidation.LENGTH -> value.length <= maxLength
        SettingsValidation.CHOICE -> choices.any { it.first == value }
    }
}

private fun integerField(
    key: String,
    label: String,
    min: Int,
    max: Int = Int.MAX_VALUE,
    optional: Boolean = false
) = SettingsFieldUi(
    key = key,
    label = label,
    rangeText = if (max == Int.MAX_VALUE) "≥$min" else "$min–$max",
    numeric = true,
    validation = if (optional) SettingsValidation.OPTIONAL_INTEGER else SettingsValidation.INTEGER,
    minInt = min,
    maxInt = max
)

private fun floatField(
    key: String,
    label: String,
    min: Float,
    max: Float,
    optional: Boolean = false
) = SettingsFieldUi(
    key = key,
    label = label,
    rangeText = "$min–$max",
    numeric = true,
    validation = if (optional) SettingsValidation.OPTIONAL_DECIMAL else SettingsValidation.DECIMAL,
    minFloat = min,
    maxFloat = max
)

private fun choiceField(key: String, label: String, choices: List<ObservatoryEquipmentSettingsChoice>) =
    SettingsFieldUi(
        key = key,
        label = label,
        choices = choices.map { it.key to it.label },
        numeric = false,
        validation = SettingsValidation.CHOICE
    )

private fun toggleField(key: String, label: String) =
    SettingsFieldUi(key = key, label = label, toggle = true, numeric = false, validation = SettingsValidation.TOGGLE)

@Composable
private fun equipmentSettingsTitle(kind: ObservatoryEquipmentSettingsKind): String = stringResource(
    when (kind) {
        ObservatoryEquipmentSettingsKind.CAMERA -> Res.string.observatory_device_main_camera
        ObservatoryEquipmentSettingsKind.FOCUSER -> Res.string.observatory_device_focuser
        ObservatoryEquipmentSettingsKind.COVER -> Res.string.observatory_device_cover
        ObservatoryEquipmentSettingsKind.FILTER_WHEEL -> Res.string.observatory_device_filter_wheel
        ObservatoryEquipmentSettingsKind.ROTATOR -> Res.string.observatory_device_rotator
        ObservatoryEquipmentSettingsKind.POWER_BOX -> Res.string.observatory_device_power_box
    }
)

@Composable
private fun equipmentSettingsFields(
    snapshot: ObservatoryEquipmentSettingsSnapshot,
    draft: ObservatoryEquipmentSettingsDraft?
): List<SettingsFieldUi> {
    val fields = mutableListOf<SettingsFieldUi>()
    when (snapshot.kind) {
        ObservatoryEquipmentSettingsKind.CAMERA -> {
            val camera = snapshot.camera ?: return emptyList()
            if (camera.nativeReadoutModes.isNotEmpty()) {
                fields += choiceField("native", stringResource(Res.string.equipment_settings_default_readout), camera.nativeReadoutModes)
            } else if (camera.readoutModes.isNotEmpty()) {
                fields += choiceField("readout", stringResource(Res.string.equipment_settings_default_readout), camera.readoutModes)
            }
            camera.gain?.let { range ->
                val label = range.label.ifBlank { stringResource(Res.string.equipment_settings_default_gain) } +
                    range.unit?.takeIf(String::isNotBlank)?.let { " ($it)" }.orEmpty()
                fields += floatField("gain", label, range.min, range.max, optional = true)
            }
            if (camera.pixelFormats.isNotEmpty()) {
                fields += choiceField("format", stringResource(Res.string.equipment_settings_default_format), camera.pixelFormats)
            }
            camera.offset?.let { range ->
                val label = range.label.ifBlank { stringResource(Res.string.equipment_settings_default_offset) }
                fields += floatField("offset", label, range.min, range.max, optional = true)
            }
            if (camera.supportsOverscan) {
                fields += toggleField("overscan", stringResource(Res.string.equipment_settings_overscan))
            }
        }
        ObservatoryEquipmentSettingsKind.FOCUSER -> {
            fields += integerField("fine", stringResource(Res.string.equipment_settings_fine_step), 1)
            fields += integerField("coarse", stringResource(Res.string.equipment_settings_coarse_step), 1)
            fields += integerField("max", stringResource(Res.string.equipment_settings_max_step), 1, optional = true)
            fields += integerField("backlash", stringResource(Res.string.equipment_settings_backlash), 0)
            fields += toggleField("direction", stringResource(Res.string.equipment_settings_reverse_direction))
            fields += toggleField("backlashDirection", stringResource(Res.string.equipment_settings_backlash_direction))
        }
        ObservatoryEquipmentSettingsKind.COVER -> {
            fields += integerField("open", stringResource(Res.string.equipment_settings_cover_open_angle), 0, 360)
            fields += integerField("closed", stringResource(Res.string.equipment_settings_cover_closed_angle), 0, 360)
            fields += integerField("working", stringResource(Res.string.equipment_settings_cover_working_angle), 0, 360)
            fields += integerField(
                "brightness",
                stringResource(Res.string.equipment_settings_default_brightness),
                0,
                (snapshot.cover?.maxBrightness ?: 0).coerceAtLeast(0),
                optional = true
            )
        }
        ObservatoryEquipmentSettingsKind.FILTER_WHEEL -> {
            fields += integerField("count", stringResource(Res.string.equipment_settings_slot_count), 1, 16)
            fields += toggleField("bidirectional", stringResource(Res.string.equipment_settings_bidirectional))
            val count = (draft?.fields?.get("count") ?: snapshot.values["count"])
                ?.toIntOrNull()?.takeIf { it in 1..16 } ?: 1
            repeat(count) { index ->
                fields += SettingsFieldUi(
                    key = "name$index",
                    label = stringResource(Res.string.equipment_settings_slot_n, index + 1),
                    numeric = false,
                    validation = SettingsValidation.LENGTH,
                    maxLength = 64
                )
            }
        }
        ObservatoryEquipmentSettingsKind.ROTATOR -> {
            fields += integerField("scale", stringResource(Res.string.equipment_settings_steps_per_degree), 1)
            fields += toggleField("reverse", stringResource(Res.string.equipment_settings_reverse))
            if (snapshot.rotatorSupportsHold) {
                fields += toggleField("hold", stringResource(Res.string.equipment_settings_motor_hold))
            }
        }
        ObservatoryEquipmentSettingsKind.POWER_BOX -> {
            snapshot.powerTargets.forEach { target ->
                val label = when (target.kind) {
                    ObservatoryEquipmentPowerTargetKind.DC ->
                        stringResource(Res.string.equipment_settings_dc_output, target.number)
                    ObservatoryEquipmentPowerTargetKind.USB_MASTER ->
                        stringResource(Res.string.equipment_settings_usb_master)
                    ObservatoryEquipmentPowerTargetKind.USB ->
                        stringResource(Res.string.equipment_settings_usb_output, target.number)
                    ObservatoryEquipmentPowerTargetKind.DEW ->
                        stringResource(Res.string.equipment_settings_dew_heater, target.number)
                }
                fields += SettingsFieldUi(
                    key = target.key,
                    label = label,
                    numeric = false,
                    validation = SettingsValidation.LENGTH,
                    maxLength = ObservatoryPowerInterfaceKeys.MAX_LENGTH
                )
            }
        }
    }
    return fields
}

@Composable
fun ObservatoryEquipmentSettingsPage(
    deviceKey: String,
    canControl: Boolean,
    mountMotion: MountMotionState,
    onStopMount: () -> Unit,
    host: ObservatoryEquipmentSettingsHost,
    onBack: () -> Unit,
    externalExit: ObservatoryEquipmentSettingsExitBridge? = null,
    requestExternalExit: (() -> Unit)? = null,
    showBackground: Boolean = true,
    modifier: Modifier = Modifier
) {
    val snapshot = host.rememberSnapshot(deviceKey)
    var draft by rememberSaveable(deviceKey, stateSaver = ObservatoryEquipmentSettingsDraft.saver) {
        mutableStateOf<ObservatoryEquipmentSettingsDraft?>(null)
    }
    var saving by rememberSaveable(deviceKey) { mutableStateOf(false) }
    var failureKind by rememberSaveable(deviceKey) { mutableStateOf("") }
    var failureDetail by rememberSaveable(deviceKey) { mutableStateOf("") }
    var failureApplied by remember(deviceKey) { mutableStateOf<List<String>>(emptyList()) }
    var failureReadback by remember(deviceKey) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var saved by rememberSaveable(deviceKey) { mutableStateOf(false) }
    var pendingExit by rememberSaveable(deviceKey) { mutableStateOf(false) }
    var awaitingSave by rememberSaveable(deviceKey) { mutableStateOf(false) }
    var saveSequence by rememberSaveable(deviceKey) { mutableStateOf(0) }
    val usesExternalExit = externalExit != null && requestExternalExit != null

    val clearFailure: () -> Unit = {
        failureKind = ""
        failureDetail = ""
        failureApplied = emptyList()
        failureReadback = emptyMap()
    }
    val clearDraftState: () -> Unit = {
        draft = null
        saving = false
        clearFailure()
        saved = false
        pendingExit = false
        awaitingSave = false
    }
    fun recordFailure(failure: ObservatoryEquipmentSettingsFailure) {
        failureKind = failure.kind.name
        failureDetail = failure.detail
        failureApplied = failure.appliedKeys
        failureReadback = failure.readback
    }

    fun leave() {
        clearDraftState()
        onBack()
    }

    fun requestExit() {
        if (usesExternalExit) {
            requestExternalExit?.invoke()
            return
        }
        if (saving) {
            pendingExit = true
            awaitingSave = true
        } else if (draft?.dirty == true) {
            pendingExit = true
            awaitingSave = false
        } else {
            leave()
        }
    }

    LaunchedEffect(canControl) {
        if (!canControl) {
            draft = null
            pendingExit = false
            awaitingSave = false
            saving = false
            clearFailure()
            saved = false
        }
    }

    if (!canControl) {
        ObservatoryPopupBackHandler(enabled = true) {
            if (usesExternalExit) requestExternalExit?.invoke() else onBack()
        }
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ObservatorySubpageHeader(title = stringResource(Res.string.equipment_settings_title), onBack = onBack)
            ObservatoryNotice(
                title = stringResource(Res.string.equipment_settings_read_only),
                body = stringResource(Res.string.equipment_settings_read_only),
                tone = NoticeTone.WARNING
            )
        }
        return
    }

    val active = draft
    val fields = if (snapshot != null) equipmentSettingsFields(snapshot, active) else emptyList()
    val fallbackTitle = if (snapshot != null) equipmentSettingsTitle(snapshot.kind) else ""
    val invalid = active?.let { current ->
        fields.filterNot { field ->
            current.fields[field.key]?.let(field::valid) ?: field.valid("")
        }.map { it.key }.toSet()
    }.orEmpty()
    val sameDevice = snapshot?.connected == true && active?.deviceKey == snapshot.deviceKey
    val saveFailed = stringResource(Res.string.equipment_settings_failed)
    val saveFailureForDeviceChanged = stringResource(Res.string.equipment_settings_device_changed)
    val saveFailureForReadOnly = stringResource(Res.string.equipment_settings_read_only)
    val canSave = sameDevice && invalid.isEmpty() && !saving
    val readbackOn = stringResource(Res.string.equipment_settings_on)
    val readbackOff = stringResource(Res.string.equipment_settings_off)
    val readbackText = failureReadback.entries.joinToString(" · ") { (key, raw) ->
        val field = fields.firstOrNull { it.key == key }
        val shown = if (field?.toggle == true || key in READBACK_TOGGLE_KEYS) {
                if (raw == "1") readbackOn else readbackOff
            } else raw
        "${field?.label ?: key} $shown"
    }
    val appliedText = failureApplied.distinct().map { key ->
        fields.firstOrNull { it.key == key }?.label ?: key
    }.joinToString(" · ")
    val failureMessage: String? = when (failureKind) {
        "" -> null
        ObservatoryEquipmentSettingsFailureKind.DEVICE_CHANGED.name -> saveFailureForDeviceChanged
        ObservatoryEquipmentSettingsFailureKind.READ_ONLY.name -> saveFailureForReadOnly
        ObservatoryEquipmentSettingsFailureKind.PARTIAL.name -> when {
            appliedText.isNotBlank() && readbackText.isNotBlank() ->
                stringResource(Res.string.equipment_settings_partial_applied, appliedText, readbackText)
            appliedText.isNotBlank() -> stringResource(Res.string.equipment_settings_partial_no_readback, appliedText)
            readbackText.isNotBlank() -> stringResource(Res.string.equipment_settings_readback_unconfirmed, readbackText)
            else -> saveFailed
        }
        ObservatoryEquipmentSettingsFailureKind.READBACK.name -> if (readbackText.isNotBlank()) {
            stringResource(Res.string.equipment_settings_readback_unconfirmed, readbackText)
        } else {
            stringResource(Res.string.equipment_settings_readback_unavailable)
        }
        else -> failureDetail.ifBlank { saveFailed }
    }

    LaunchedEffect(snapshot?.deviceKey, snapshot?.title, active == null) {
        if (draft == null && snapshot != null) {
            draft = ObservatoryEquipmentSettingsDraft(
                deviceKey = snapshot.deviceKey,
                original = snapshot.values + ("_title" to snapshot.title)
            )
        }
    }

    LaunchedEffect(saving, awaitingSave, draft?.dirty, failureKind) {
        if (!usesExternalExit && awaitingSave && !saving) {
            when {
                draft?.dirty != true -> leave()
                failureKind.isNotEmpty() -> {
                    awaitingSave = false
                    pendingExit = false
                }
            }
        }
    }

    val save: () -> Unit = {
        val current = draft
        if (current != null && snapshot != null && canSave) {
            val sequence = ++saveSequence
            val savedRevision = current.revision
            val savedDevice = current.deviceKey
            saving = true
            clearFailure()
            saved = false
            host.save(savedDevice, snapshot.kind, current.fields, { applied ->
                if (sequence == saveSequence) {
                    val latest = draft
                    if (latest != null && latest.deviceKey == savedDevice) {
                        draft = latest.saved(
                            applied + ("_title" to snapshot.title),
                            savedRevision
                        )
                        saved = true
                    }
                    saving = false
                }
            }, { failure ->
                if (sequence == saveSequence) {
                    recordFailure(failure)
                    saving = false
                }
            })
        }
    }

    if (externalExit != null) {
        SideEffect {
            val dirty = draft?.dirty == true
            val failureForExit = failureKind.takeIf(String::isNotEmpty)
            externalExit.dirty = dirty
            externalExit.canSave = canSave
            externalExit.saving = saving
            externalExit.saveError = failureForExit
            externalExit.save = save
            externalExit.clearDraft = clearDraftState
            externalExit.onSync(dirty, canSave, saving, failureForExit, save, clearDraftState)
        }
    }

    ObservatoryPopupBackHandler(enabled = true) { requestExit() }

    if (!usesExternalExit && pendingExit && !awaitingSave) {
        AlertDialog(
            onDismissRequest = { pendingExit = false },
            title = { Text(stringResource(Res.string.equipment_settings_unsaved_title)) },
            text = { Text(stringResource(Res.string.equipment_settings_unsaved_message)) },
            confirmButton = {
                TextButton(onClick = { awaitingSave = true; save() }, enabled = canSave && !saving) {
                    Text(stringResource(Res.string.equipment_settings_save_leave))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingExit = false }) {
                        Text(stringResource(Res.string.equipment_settings_keep))
                    }
                    TextButton(onClick = { leave() }) {
                        Text(stringResource(Res.string.equipment_settings_discard))
                    }
                }
            }
        )
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ObservatorySubpageHeader(
            title = stringResource(Res.string.equipment_settings_title),
            onBack = { requestExit() }
        )
        when {
            snapshot == null -> Text(
                stringResource(Res.string.equipment_settings_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            active == null -> CircularProgressIndicator()
            else -> {
                Text(
                    active.original["_title"]?.ifBlank { null } ?: snapshot.title.ifBlank { fallbackTitle },
                    style = MaterialTheme.typography.titleMedium
                )
                if (!sameDevice) {
                    Text(
                        stringResource(Res.string.equipment_settings_device_changed),
                        color = MaterialTheme.colorScheme.error
                    )
                    if (snapshot.connected) {
                        TextButton(onClick = {
                            draft = active.copy(
                                deviceKey = snapshot.deviceKey,
                                original = snapshot.values + ("_title" to snapshot.title),
                                fields = active.fields + ("_title" to snapshot.title),
                                revision = active.revision + 1
                            )
                            clearFailure()
                            saved = false
                        }, enabled = !saving) {
                            Text(stringResource(Res.string.equipment_settings_use_current_device, snapshot.title))
                        }
                    }
                }
                fields.forEach { field ->
                    val value = active.fields[field.key].orEmpty()
                    when {
                        field.toggle -> Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(field.label, Modifier.weight(1f))
                            Switch(
                                checked = value == "1",
                                onCheckedChange = { checked ->
                                    if (!saving) {
                                        draft = active.edit(field.key, if (checked) "1" else "0")
                                        saved = false
                                        clearFailure()
                                    }
                                },
                                enabled = !saving,
                                modifier = Modifier.testTag("device-setting-${field.key}")
                            )
                        }
                        field.choices.isNotEmpty() -> {
                            Text(field.label, style = MaterialTheme.typography.titleSmall)
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                field.choices.forEach { (key, label) ->
                                    FilterChip(
                                        selected = value == key,
                                        onClick = {
                                            if (!saving) {
                                                draft = active.edit(field.key, key)
                                                saved = false
                                                clearFailure()
                                            }
                                        },
                                        label = { Text(label) },
                                        enabled = !saving,
                                        shape = MaterialTheme.shapes.small
                                    )
                                }
                            }
                        }
                        else -> OutlinedTextField(
                            value = value,
                            onValueChange = { next ->
                                if (!saving) {
                                    draft = active.edit(field.key, next)
                                    saved = false
                                    clearFailure()
                                }
                            },
                            label = { Text(field.label) },
                            enabled = !saving,
                            singleLine = true,
                            isError = field.key in invalid,
                            supportingText = field.rangeText?.let { range ->
                                {
                                    Text(
                                        stringResource(Res.string.equipment_settings_valid_range, range)
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (field.numeric) KeyboardType.Decimal else KeyboardType.Text
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("device-setting-${field.key}")
                        )
                    }
                }
                if (snapshot.kind == ObservatoryEquipmentSettingsKind.COVER &&
                    snapshot.cover?.showAngleHint != false
                ) {
                    Text(
                        stringResource(Res.string.equipment_settings_cover_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (invalid.isNotEmpty()) {
                    Text(stringResource(Res.string.equipment_settings_invalid), color = MaterialTheme.colorScheme.error)
                }
                failureMessage?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (saved) {
                    Text(stringResource(Res.string.equipment_settings_saved), color = MaterialTheme.colorScheme.primary)
                }
                ObservatoryPrimaryButton(
                    onClick = save,
                    enabled = canSave && active.dirty,
                    modifier = Modifier.fillMaxWidth().testTag("device-settings-save")
                ) {
                    Text(
                        stringResource(
                            if (saving) Res.string.equipment_settings_saving
                            else Res.string.equipment_settings_apply
                        )
                    )
                }
                if (snapshot.kind == ObservatoryEquipmentSettingsKind.FOCUSER) {
                    FocuserZeroControl(
                        usable = sameDevice && !saving,
                        moving = snapshot.busy,
                        mountMotion = mountMotion,
                        onStopMount = onStopMount,
                        onResetZero = {
                            clearFailure()
                            saved = false
                            host.resetFocuserZero(deviceKey, snapshot.deviceKey) { failure ->
                                recordFailure(failure)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FocuserZeroControl(
    usable: Boolean,
    moving: Boolean,
    mountMotion: MountMotionState,
    onStopMount: () -> Unit,
    onResetZero: () -> Unit
) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    TextButton(
        onClick = { confirm = true },
        enabled = usable && !moving
    ) {
        Text(stringResource(Res.string.equipment_settings_focus_zero))
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(Res.string.equipment_settings_focus_zero)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.equipment_settings_focus_zero_confirm))
                    MountMotionStopBanner(mountMotion, onStopMount)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onResetZero()
                        confirm = false
                    },
                    enabled = usable && !moving
                ) {
                    Text(stringResource(Res.string.equipment_settings_focus_zero))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) {
                    Text(stringResource(Res.string.observatory_cancel))
                }
            }
        )
    }
}
