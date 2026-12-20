package com.indigo.mobileobservatory.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.ReadoutMode
import com.indigo.mobileobservatory.settings.CameraDefaults
import com.indigo.mobileobservatory.settings.CoverDefaults
import com.indigo.mobileobservatory.settings.FocuserDefaults
import com.indigo.mobileobservatory.accessories.power.PowerInterfaceNames
import com.indigo.mobileobservatory.ui.components.SettingsExitConfirmation
import com.indigo.mobileobservatory.ui.components.SettingsExitState
import com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard
import com.indigo.mobileobservatory.ui.components.rememberSettingsExitState
import com.indigo.mobileobservatory.ui.devices.DeviceControlDestination
import com.indigo.mobileobservatory.ui.settings.SettingsDraft
import com.indigo.mobileobservatory.ui.settings.SettingsDraftViewModel
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel

internal data class SettingsField(
    val key: String,
    val label: String,
    val valid: (String) -> Boolean = { true },
    val range: String? = null,
    val choices: List<Pair<String, String>> = emptyList(),
    val toggle: Boolean = false,
    val numeric: Boolean = true
)

/** Kept separate from mutable device telemetry: the initialized draft owns its original identity. */
internal data class DeviceSettingsPresentation(
    val deviceKey: String,
    val title: String,
    val connected: Boolean,
    val values: Map<String, String>,
    val fields: List<SettingsField>,
    val hint: String? = null
)

@Composable
fun DeviceSettingsScreen(
    cameraViewModel: CameraViewModel,
    deviceKey: String,
    onBack: () -> Unit,
    exitState: SettingsExitState = rememberSettingsExitState()
) {
    val equipmentKey = remember(deviceKey) { sharedEquipmentKey(deviceKey) }
    val mountMotion by cameraViewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val stop = stringResource(R.string.stop_mount)
    val host = rememberAndroidEquipmentSettingsHost(cameraViewModel)
    val bridge = remember(equipmentKey, exitState) {
        ObservatoryEquipmentSettingsExitBridge().apply {
            onSync = { dirty, canSave, saving, saveError, _, _ ->
                exitState.dirty = dirty
                exitState.canSave = canSave
                exitState.saving = saving
                exitState.saveError = saveError
            }
        }
    }
    val requestExit: () -> Unit = remember(exitState, equipmentKey) { { exitState.request("back") } }
    val saveExit: () -> Unit = remember(bridge, exitState) { { bridge.save() } }
    val clearExit: () -> Unit = remember(bridge, exitState) { { bridge.clearDraft() } }
    val safetyAction = remember(mountMotion.showsGlobalStop, stop) {
        if (mountMotion.showsGlobalStop) stop to cameraViewModel::stopMountMotion else null
    }
    RegisterSettingsExitGuard(exitState)
    SideEffect {
        exitState.register("back", onBack)
        exitState.safetyAction = safetyAction
        exitState.save = saveExit
        exitState.clearDraft = clearExit
    }
    SettingsExitConfirmation(exitState)
    ObservatoryEquipmentSettingsPage(
        deviceKey = equipmentKey,
        canControl = true,
        mountMotion = mountMotion,
        onStopMount = cameraViewModel::stopMountMotion,
        host = host,
        onBack = onBack,
        externalExit = bridge,
        requestExternalExit = requestExit,
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
    )
}

internal fun sharedEquipmentKey(deviceKey: String): String =
    if (deviceKey in SHARED_EQUIPMENT_KEYS) {
        deviceKey
    } else {
        when (DeviceControlDestination.fromKey(deviceKey)) {
            null, DeviceControlDestination.CAMERA, DeviceControlDestination.COOLER -> "main_camera"
            DeviceControlDestination.FILTER -> "filter_wheel"
            DeviceControlDestination.POWER -> "power_box"
            DeviceControlDestination.FOCUSER, DeviceControlDestination.COVER, DeviceControlDestination.ROTATOR -> deviceKey
            else -> deviceKey
        }
    }

private val SHARED_EQUIPMENT_KEYS = setOf("main_camera", "filter_wheel", "power_box")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDraftEditor(
    presentation: DeviceSettingsPresentation,
    model: SettingsDraftViewModel,
    exit: SettingsExitState,
    onBack: () -> Unit,
    showToolbar: Boolean = true,
    extraControls: @Composable (Boolean) -> Unit = {},
    onSave: (SettingsDraft, (Map<String, String>) -> Unit, (String) -> Unit) -> Unit
) {
    val draft by model.draft.collectAsStateWithPageLifecycle()
    val saving by model.saving.collectAsStateWithPageLifecycle()
    val error by model.error.collectAsStateWithPageLifecycle()
    val saved by model.saved.collectAsStateWithPageLifecycle()
    com.indigo.mobileobservatory.ui.components.RegisterSettingsExitGuard(exit)
    DisposableEffect(model) {
        model.attachEditor()
        onDispose { model.detachEditor() }
    }
    LaunchedEffect(draft == null, presentation.deviceKey) {
        if (draft == null) model.initialize(presentation.deviceKey, presentation.values + ("_title" to presentation.title))
    }
    val active = draft
    val sameDevice = presentation.connected && active?.deviceKey == presentation.deviceKey
    val fields = presentation.fields.toMutableList()
    if (active?.fields?.containsKey("count") == true) {
        val count = active.fields["count"]?.toIntOrNull()?.takeIf { it in 1..16 } ?: 0
        repeat(count) { i -> if (fields.none { it.key == "name$i" }) fields += SettingsField("name$i", stringResource(R.string.slot_n, i + 1), numeric = false) }
    }
    val invalid = active?.let { d -> fields.filterNot { it.valid(d.fields[it.key].orEmpty()) }.map { it.key }.toSet() }.orEmpty()
    val saveFailed = stringResource(R.string.wf_edit_failed)
    val save: () -> Unit = {
        if (sameDevice && invalid.isEmpty()) {
            model.beginSave()?.let { snapshot ->
                onSave(snapshot, { applied -> model.completeSave(snapshot, applied) }, { detail ->
                    model.failSave(if (detail == "device_changed") detail else detail.ifBlank { saveFailed })
                })
            }
        }
    }
    SideEffect {
        exit.dirty = active?.dirty == true
        exit.canSave = sameDevice && invalid.isEmpty() && !saving
        exit.saving = saving
        exit.saveError = error
        exit.save = save
        exit.clearDraft = model::leaveEditor
        exit.register("back", onBack)
    }
    BackHandler { exit.request("back") }
    SettingsExitConfirmation(exit)
    Scaffold(topBar = { if (showToolbar) {
        TopAppBar(title = { Text(stringResource(R.string.wf_device_settings)) }, navigationIcon = {
            IconButton(onClick = { exit.request("back") }) { Icon(Icons.Default.ArrowBack, stringResource(R.string.back)) }
        })
    } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(active?.original?.get("_title") ?: presentation.title, style = MaterialTheme.typography.titleMedium)
            if (!sameDevice && active != null) {
                Text(stringResource(R.string.wf_edit_device_changed), color = MaterialTheme.colorScheme.error)
                if (presentation.connected) TextButton(onClick = {
                    model.useForDevice(presentation.deviceKey, presentation.values + ("_title" to presentation.title))
                }, enabled = !saving) { Text(stringResource(R.string.wf_edit_use_current_device, presentation.title)) }
            }
            if (active != null) {
                fields.forEach { field ->
                    val value = active.fields[field.key].orEmpty()
                    when {
                        field.toggle -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(field.label, Modifier.weight(1f))
                            Switch(value == "1", { model.edit(field.key, if (it) "1" else "0") }, enabled = !saving,
                                modifier = Modifier.testTag("device-setting-${field.key}"))
                        }
                        field.choices.isNotEmpty() -> {
                            Text(field.label, style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                field.choices.forEach { (key, label) -> FilterChip(selected = value == key,
                                    onClick = { model.edit(field.key, key) }, label = { Text(label) }, enabled = !saving) }
                            }
                        }
                        else -> OutlinedTextField(value = value, onValueChange = { model.edit(field.key, it) },
                            label = { Text(field.label) }, enabled = !saving, singleLine = true,
                            isError = field.key in invalid,
                            supportingText = { field.range?.let { range -> Text(stringResource(R.string.wf_edit_valid_range, range)) } },
                            keyboardOptions = KeyboardOptions(keyboardType = if (field.numeric) KeyboardType.Decimal else KeyboardType.Text),
                            modifier = Modifier.fillMaxWidth().testTag("device-setting-${field.key}"))
                    }
                }
                presentation.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (invalid.isNotEmpty()) Text(stringResource(R.string.wf_edit_invalid), color = MaterialTheme.colorScheme.error)
                if (error != null) Text(if (error == "device_changed") stringResource(R.string.wf_edit_device_changed) else error.orEmpty(), color = MaterialTheme.colorScheme.error)
                if (saved) Text(stringResource(R.string.wf_edit_saved), color = MaterialTheme.colorScheme.primary)
                Button(onClick = save, enabled = sameDevice && invalid.isEmpty() && !saving && active.dirty,
                    modifier = Modifier.fillMaxWidth().testTag("device-settings-save")) {
                    Text(stringResource(if (saving) R.string.wf_edit_saving else R.string.device_settings_apply))
                }
                extraControls(sameDevice && !saving)
            } else CircularProgressIndicator()
        }
    }
}

private fun focuserFields(d: FocuserDefaults) = mapOf("fine" to d.fineStep.toString(), "coarse" to d.coarseStep.toString(),
    "max" to d.maxStep?.toString().orEmpty(), "direction" to d.direction.toString(), "backlash" to d.backlashSteps.toString(), "backlashDirection" to d.backlashDirection.toString())
private fun coverFields(d: CoverDefaults) = mapOf("open" to d.openAngle.toString(), "closed" to d.closedAngle.toString(), "working" to d.workingAngle.toString(), "brightness" to d.brightness?.toString().orEmpty())

/** An anonymous replacement must not inherit the draft of a camera at the same USB address. */
private fun cameraSettingsDeviceKey(vm: CameraViewModel) = "camera:${vm.primaryReferenceCameraId() ?: "disconnected"}"

private fun saveDeviceDraft(vm: CameraViewModel, destination: DeviceControlDestination, draft: SettingsDraft,
    success: (Map<String, String>) -> Unit, failure: (String) -> Unit) {
    val currentKey = when (destination) {
        DeviceControlDestination.CAMERA, DeviceControlDestination.COOLER -> cameraSettingsDeviceKey(vm)
        DeviceControlDestination.FOCUSER -> "focuser:${vm.activeFocuserDeviceId.value}:${vm.eafInfo.value?.name}"
        DeviceControlDestination.COVER -> "cover:${vm.activeCoverDeviceId.value}:${vm.coverDeviceInfo.value}"
        DeviceControlDestination.FILTER -> "filter:${vm.activeFilterWheelDeviceId.value}:${vm.filterWheelInfo.value?.name}"
        DeviceControlDestination.ROTATOR -> "rotator:${vm.activeRotatorDeviceId.value}:${vm.rotatorDeviceInfo.value}"
        DeviceControlDestination.POWER -> "power:${vm.activePowerBoxDeviceId.value}:${vm.powerBoxCapabilities.value?.identity}"
        else -> destination.key
    }
    if (currentKey != draft.deviceKey) { failure("device_changed"); return }
    val f = draft.fields
    val onFailure: (Throwable) -> Unit = { failure(it.message.orEmpty()) }
    try {
        when (destination) {
            DeviceControlDestination.CAMERA, DeviceControlDestination.COOLER -> vm.saveCameraDefaults(CameraDefaults(
                readoutMode = ReadoutMode.entries.firstOrNull { it.name == f["readout"] },
                nativeReadoutModeId = f["native"]?.ifBlank { null }, pixelFormat = PixelFormat.entries.firstOrNull { it.name == f["format"] },
                gain = f["gain"]?.toFloatOrNull(), offset = f["offset"]?.toFloatOrNull(),
                includeOverscan = f["overscan"]?.let { it == "1" } ?: (vm.cameraDefaults()?.includeOverscan == true)),
                onSaved = { applied -> success(f + mapOf("gain" to applied.gain?.toString().orEmpty(), "offset" to applied.offset?.toString().orEmpty(),
                    "format" to applied.pixelFormat?.name.orEmpty(), "readout" to applied.readoutMode?.name.orEmpty(), "native" to applied.nativeReadoutModeId.orEmpty())) }, onFailure = onFailure)
            DeviceControlDestination.FOCUSER -> {
                val d = FocuserDefaults(f.getValue("fine").toInt(), f.getValue("coarse").toInt(), f["max"]?.toIntOrNull(),
                    f.getValue("direction").toInt(), f.getValue("backlash").toInt(), f.getValue("backlashDirection").toInt())
                vm.saveFocuserDefaults(d, onSaved = { success(f + focuserFields(d)) }, onFailure = onFailure)
            }
            DeviceControlDestination.COVER -> {
                val d = CoverDefaults(f.getValue("open").toInt(), f.getValue("closed").toInt(), f.getValue("working").toInt(), f["brightness"]?.toIntOrNull())
                vm.saveCoverDefaults(d, onSaved = { success(f + coverFields(d)) }, onFailure = onFailure)
            }
            DeviceControlDestination.FILTER -> {
                val count = f.getValue("count").toInt()
                val names = (0 until count).map { it to f["name$it"].orEmpty().ifBlank { "${it + 1}" } }
                vm.applyFilterWheelConfiguration(count, names.map { it.second }, f["bidirectional"] == "1")
                success(f + names.associate { "name${it.first}" to it.second })
            }
            DeviceControlDestination.ROTATOR -> {
                vm.setRotatorStepsPerDegree(f.getValue("scale").toInt())
                vm.setRotatorReversed(f["reverse"] == "1")
                if (vm.rotatorSupportsHold.value) vm.setRotatorHold(f["hold"] == "1")
                success(f)
            }
            DeviceControlDestination.POWER -> {
                val names = PowerInterfaceNames.normalize(f)
                vm.setPowerBoxInterfaceNames(names)
                success(f.mapValues { (key, value) -> if (key == "_title") value else names[key].orEmpty() })
            }
            else -> failure("device_changed")
        }
    } catch (error: Throwable) { onFailure(error) }
}

@Composable
internal fun rememberAndroidEquipmentSettingsHost(
    viewModel: CameraViewModel
): ObservatoryEquipmentSettingsHost = remember(viewModel) {
    AndroidEquipmentSettingsHost(viewModel)
}

/**
 * Binds the shared equipment-settings page to Android's local device store.
 * Only local hardware settings cross this boundary; remote hosts use their own bridge.
 */
private class AndroidEquipmentSettingsHost(
    private val viewModel: CameraViewModel
) : ObservatoryEquipmentSettingsHost {
    private var revision by mutableStateOf(0)

    override fun isAvailable(deviceKey: String): Boolean = destinationFor(deviceKey) != null

    @Composable
    override fun rememberSnapshot(deviceKey: String): ObservatoryEquipmentSettingsSnapshot? =
        androidEquipmentSettingsSnapshot(viewModel, deviceKey, revision)

    override fun save(
        deviceKey: String,
        kind: ObservatoryEquipmentSettingsKind,
        fields: Map<String, String>,
        onApplied: (Map<String, String>) -> Unit,
        onFailure: (ObservatoryEquipmentSettingsFailure) -> Unit
    ) {
        val destination = destinationForKey(kind)
        if (destination == null) {
            onFailure(ObservatoryEquipmentSettingsFailure.fromDetail("device_changed"))
            return
        }
        val draft = SettingsDraft(deviceKey, fields, fields)
        saveDeviceDraft(
            vm = viewModel,
            destination = destination,
            draft = draft,
            success = { applied ->
                revision++
                onApplied(applied)
            },
            failure = { detail ->
                revision++
                onFailure(ObservatoryEquipmentSettingsFailure.fromDetail(detail))
            }
        )
    }

    override fun resetFocuserZero(
        deviceKey: String,
        expectedDeviceKey: String,
        onFailure: (ObservatoryEquipmentSettingsFailure) -> Unit
    ) {
        val focuser = viewModel.eafInfo.value
        val currentKey = "focuser:${viewModel.activeFocuserDeviceId.value}:${focuser?.name}"
        if (deviceKey == "focuser" && viewModel.eafConnected.value && focuser != null &&
            currentKey == expectedDeviceKey
        ) {
            viewModel.eafSetZero()
        } else {
            onFailure(ObservatoryEquipmentSettingsFailure.fromDetail("device_changed"))
        }
    }

    private fun destinationFor(deviceKey: String): DeviceControlDestination? = when (deviceKey) {
        "main_camera" -> DeviceControlDestination.CAMERA
        "focuser" -> DeviceControlDestination.FOCUSER
        "cover" -> DeviceControlDestination.COVER
        "filter_wheel" -> DeviceControlDestination.FILTER
        "rotator" -> DeviceControlDestination.ROTATOR
        "power_box" -> DeviceControlDestination.POWER
        else -> null
    }

    private fun destinationForKey(kind: ObservatoryEquipmentSettingsKind): DeviceControlDestination? = when (kind) {
        ObservatoryEquipmentSettingsKind.CAMERA -> DeviceControlDestination.CAMERA
        ObservatoryEquipmentSettingsKind.FOCUSER -> DeviceControlDestination.FOCUSER
        ObservatoryEquipmentSettingsKind.COVER -> DeviceControlDestination.COVER
        ObservatoryEquipmentSettingsKind.FILTER_WHEEL -> DeviceControlDestination.FILTER
        ObservatoryEquipmentSettingsKind.ROTATOR -> DeviceControlDestination.ROTATOR
        ObservatoryEquipmentSettingsKind.POWER_BOX -> DeviceControlDestination.POWER
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
private fun androidEquipmentSettingsSnapshot(
    vm: CameraViewModel,
    deviceKey: String,
    refresh: Int
): ObservatoryEquipmentSettingsSnapshot? = when (deviceKey) {
    "main_camera" -> {
        val connection by vm.connectionState.collectAsStateWithPageLifecycle()
        val formats by vm.supportedPixelFormats.collectAsStateWithPageLifecycle()
        val modes by vm.supportedReadoutModes.collectAsStateWithPageLifecycle()
        val nativeModes by vm.nativeReadoutModes.collectAsStateWithPageLifecycle()
        val nativeCurrent by vm.nativeReadoutModeId.collectAsStateWithPageLifecycle()
        val currentMode by vm.readoutMode.collectAsStateWithPageLifecycle()
        val currentFormat by vm.pixelFormat.collectAsStateWithPageLifecycle()
        val gain by vm.gain.collectAsStateWithPageLifecycle()
        val gainCapability by vm.gainCapability.collectAsStateWithPageLifecycle()
        val offset by vm.offset.collectAsStateWithPageLifecycle()
        val offsetRange by vm.offsetRange.collectAsStateWithPageLifecycle()
        val offsetLabel by vm.offsetLabel.collectAsStateWithPageLifecycle()
        val supportsOverscan by vm.supportsCameraOverscan.collectAsStateWithPageLifecycle()
        val info = (connection as? ConnectionState.Connected)?.info
        val defaults = vm.cameraDefaults()
        ObservatoryEquipmentSettingsSnapshot(
            deviceKey = cameraSettingsDeviceKey(vm),
            kind = ObservatoryEquipmentSettingsKind.CAMERA,
            title = info?.name.orEmpty(),
            connected = info != null,
            values = mapOf(
                "readout" to (defaults?.readoutMode ?: currentMode).name,
                "native" to (defaults?.nativeReadoutModeId ?: nativeCurrent).orEmpty(),
                "format" to (defaults?.pixelFormat ?: currentFormat).name,
                "gain" to (defaults?.gain ?: gain).toString(),
                "offset" to (defaults?.offset ?: offset)?.toString().orEmpty(),
                "overscan" to if (defaults?.includeOverscan == true) "1" else "0"
            ),
            camera = ObservatoryEquipmentCameraSettings(
                nativeReadoutModes = nativeModes.map {
                    ObservatoryEquipmentSettingsChoice(it.id, it.displayName)
                },
                readoutModes = modes.map {
                    ObservatoryEquipmentSettingsChoice(it.name, it.displayName)
                },
                gain = gainCapability?.let {
                    ObservatoryEquipmentSettingsRange(it.label, it.unit, it.min, it.max)
                },
                pixelFormats = formats.map {
                    ObservatoryEquipmentSettingsChoice(it.name, it.displayName)
                },
                offset = offsetRange?.let {
                    ObservatoryEquipmentSettingsRange(offsetLabel, null, it.min, it.max)
                },
                supportsOverscan = supportsOverscan
            )
        )
    }
    "focuser" -> {
        val info by vm.eafInfo.collectAsStateWithPageLifecycle()
        val connected by vm.eafConnected.collectAsStateWithPageLifecycle()
        val id by vm.activeFocuserDeviceId.collectAsStateWithPageLifecycle()
        val moving by vm.eafMoving.collectAsStateWithPageLifecycle()
        val defaults = vm.focuserDefaults()
        ObservatoryEquipmentSettingsSnapshot(
            deviceKey = "focuser:$id:${info?.name}",
            kind = ObservatoryEquipmentSettingsKind.FOCUSER,
            title = info?.name.orEmpty(),
            connected = connected && info != null,
            values = focuserFields(defaults),
            busy = moving
        )
    }
    "cover" -> {
        val info by vm.coverDeviceInfo.collectAsStateWithPageLifecycle()
        val connected by vm.coverConnected.collectAsStateWithPageLifecycle()
        val id by vm.activeCoverDeviceId.collectAsStateWithPageLifecycle()
        val maximum by vm.calibratorMaxBrightness.collectAsStateWithPageLifecycle()
        val defaults = vm.coverDefaults()
        ObservatoryEquipmentSettingsSnapshot(
            deviceKey = "cover:$id:$info",
            kind = ObservatoryEquipmentSettingsKind.COVER,
            title = info.orEmpty(),
            connected = connected,
            values = coverFields(defaults),
            cover = ObservatoryEquipmentCoverSettings(maximum)
        )
    }
    "filter_wheel" -> {
        val info by vm.filterWheelInfo.collectAsStateWithPageLifecycle()
        val connected by vm.filterWheelConnected.collectAsStateWithPageLifecycle()
        val id by vm.activeFilterWheelDeviceId.collectAsStateWithPageLifecycle()
        val names by vm.filterWheelSlotNames.collectAsStateWithPageLifecycle()
        val bidirectional by vm.filterWheelBidirectional.collectAsStateWithPageLifecycle()
        val values = buildMap {
            put("count", (info?.slotCount ?: names.size).toString())
            put("bidirectional", if (bidirectional) "1" else "0")
            names.forEachIndexed { index, name -> put("name$index", name) }
        }
        ObservatoryEquipmentSettingsSnapshot(
            deviceKey = "filter:$id:${info?.name}",
            kind = ObservatoryEquipmentSettingsKind.FILTER_WHEEL,
            title = info?.name.orEmpty(),
            connected = connected,
            values = values
        )
    }
    "rotator" -> {
        val info by vm.rotatorDeviceInfo.collectAsStateWithPageLifecycle()
        val connected by vm.rotatorConnected.collectAsStateWithPageLifecycle()
        val id by vm.activeRotatorDeviceId.collectAsStateWithPageLifecycle()
        val scale by vm.rotatorStepsPerDegree.collectAsStateWithPageLifecycle()
        val reversed by vm.rotatorReversed.collectAsStateWithPageLifecycle()
        val hold by vm.rotatorHold.collectAsStateWithPageLifecycle()
        val supportsHold by vm.rotatorSupportsHold.collectAsStateWithPageLifecycle()
        ObservatoryEquipmentSettingsSnapshot(
            deviceKey = "rotator:$id:$info",
            kind = ObservatoryEquipmentSettingsKind.ROTATOR,
            title = info.orEmpty(),
            connected = connected,
            values = mapOf(
                "scale" to scale.toString(),
                "reverse" to if (reversed) "1" else "0",
                "hold" to if (hold) "1" else "0"
            ),
            rotatorSupportsHold = supportsHold
        )
    }
    "power_box" -> {
        val connected by vm.powerBoxConnected.collectAsStateWithPageLifecycle()
        val info by vm.powerBoxCapabilities.collectAsStateWithPageLifecycle()
        val names by vm.powerBoxInterfaceNames.collectAsStateWithPageLifecycle()
        val id by vm.activePowerBoxDeviceId.collectAsStateWithPageLifecycle()
        val targets = buildList {
            info?.dcOutputs?.forEach {
                add(ObservatoryEquipmentPowerTarget(
                    key = PowerInterfaceNames.dc(it.commandAddress),
                    kind = ObservatoryEquipmentPowerTargetKind.DC,
                    number = it.commandAddress
                ))
            }
            info?.usbMasterOutput?.let {
                add(ObservatoryEquipmentPowerTarget(
                    key = PowerInterfaceNames.usbMaster(it.commandAddress),
                    kind = ObservatoryEquipmentPowerTargetKind.USB_MASTER
                ))
            }
            info?.usbOutputs?.forEach {
                add(ObservatoryEquipmentPowerTarget(
                    key = PowerInterfaceNames.usb(it.commandAddress),
                    kind = ObservatoryEquipmentPowerTargetKind.USB,
                    number = it.index + 1
                ))
            }
            info?.dewHeaters?.forEach {
                add(ObservatoryEquipmentPowerTarget(
                    key = PowerInterfaceNames.dew(it.index + 1),
                    kind = ObservatoryEquipmentPowerTargetKind.DEW,
                    number = it.index + 1
                ))
            }
        }
        ObservatoryEquipmentSettingsSnapshot(
            deviceKey = "power:$id:${info?.identity}",
            kind = ObservatoryEquipmentSettingsKind.POWER_BOX,
            title = info?.identity.orEmpty(),
            connected = connected && info != null,
            values = targets.associate { it.key to names[it.key].orEmpty() },
            powerTargets = targets
        )
    }
    else -> null
}
