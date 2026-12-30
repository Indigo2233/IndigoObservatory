package com.indigo.mobileobservatory.sequence

import com.indigo.mobileobservatory.sequence.catalog.FieldKind
import com.indigo.mobileobservatory.sequence.catalog.FieldSpec
import com.indigo.mobileobservatory.sequence.catalog.SequenceCatalog
import com.indigo.mobileobservatory.sequence.catalog.SequenceDevice
import com.indigo.mobileobservatory.sequence.catalog.SupportLevel
import com.indigo.mobileobservatory.sequence.catalog.binningMode
import com.indigo.mobileobservatory.sequence.catalog.catalogAreaContainer
import com.indigo.mobileobservatory.sequence.catalog.catalogCollection
import com.indigo.mobileobservatory.sequence.catalog.catalogInstruction
import com.indigo.mobileobservatory.sequence.catalog.catalogRootContainer
import com.indigo.mobileobservatory.sequence.catalog.slotElementType
import com.indigo.mobileobservatory.remote.shared.remoteEpochMillis
import com.indigo.mobileobservatory.ui.components.formatDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlin.math.abs
import kotlin.math.roundToLong

/** Matches NINA `SequenceEntityStatus.DISABLED`. Persisted so a template keeps the toggle. */
const val SEQUENCE_STATUS_DISABLED = 5

enum class SequenceSlot { Item, Condition, Trigger }

data class SequenceCatalogEntry(
    val id: String,
    val slot: SequenceSlot,
    val groupZh: String,
    val groupEn: String,
    val titleZh: String,
    val titleEn: String,
    val supportLevel: SupportLevel = SupportLevel.Execute,
    val hiddenByDefault: Boolean = false
)

data class SequenceEditField(
    val path: String,
    val labelZh: String,
    val labelEn: String
)

/** Coarse equipment/task categories used by the instruction picker. */
enum class SequenceInstructionCategory {
    Camera,
    Mount,
    FilterWheel,
    Focuser,
    Guider,
    Rotator,
    Workflow,
    Other
}

fun sequenceInstructionCategory(entry: SequenceCatalogEntry): SequenceInstructionCategory {
    val spec = SequenceCatalog.spec(entry.id)
    val device = spec?.device
    val deviceCategory = when (device) {
        SequenceDevice.Camera,
        SequenceDevice.CameraCooling,
        SequenceDevice.CameraUsbBandwidth,
        SequenceDevice.DewHeater -> SequenceInstructionCategory.Camera
        SequenceDevice.Mount -> SequenceInstructionCategory.Mount
        SequenceDevice.FilterWheel -> SequenceInstructionCategory.FilterWheel
        SequenceDevice.Focuser,
        SequenceDevice.FocuserTemperature -> SequenceInstructionCategory.Focuser
        SequenceDevice.Guider -> SequenceInstructionCategory.Guider
        SequenceDevice.Rotator -> SequenceInstructionCategory.Rotator
        SequenceDevice.Cover,
        SequenceDevice.FlatPanel,
        SequenceDevice.Dome,
        SequenceDevice.SafetyMonitor,
        SequenceDevice.Switch -> SequenceInstructionCategory.Other
        null -> null
    }
    if (entry.id == "SwitchFilter") return SequenceInstructionCategory.FilterWheel
    if (entry.id in setOf("TakeExposure", "TakeSubframeExposure", "SmartExposure", "TakeManyExposures")) {
        return SequenceInstructionCategory.Camera
    }
    if (entry.id == "MoveRotatorMechanical") return SequenceInstructionCategory.Rotator
    if (entry.slot == SequenceSlot.Condition || entry.groupZh == "循环条件") {
        return SequenceInstructionCategory.Workflow
    }
    if (entry.groupZh == "工具" || entry.id.endsWith("Container")) {
        return SequenceInstructionCategory.Workflow
    }
    if (deviceCategory != null) return deviceCategory
    return when (entry.groupZh) {
        "相机" -> SequenceInstructionCategory.Camera
        "滤镜轮" -> SequenceInstructionCategory.FilterWheel
        "电调" -> SequenceInstructionCategory.Focuser
        "导星" -> SequenceInstructionCategory.Guider
        "望远镜" -> SequenceInstructionCategory.Mount
        "旋转器" -> SequenceInstructionCategory.Rotator
        "平场设备", "圆顶", "安全监视器", "开关" -> SequenceInstructionCategory.Other
        else -> SequenceInstructionCategory.Workflow
    }
}

private val sequenceIds = MutableStateFlow(remoteEpochMillis())

fun nextSequenceEditId(): String = "e${sequenceIds.updateAndGet { it + 1 }}"

fun sequenceCatalog(includeHidden: Boolean = false): List<SequenceCatalogEntry> =
    SequenceCatalog.types
        .filter { it.listed }
        .filter { includeHidden || !it.hiddenByDefault }
        .map { it.toCatalogEntry() }

fun catalogEntry(id: String): SequenceCatalogEntry? =
    SequenceCatalog.spec(id)?.toCatalogEntry()

private fun com.indigo.mobileobservatory.sequence.catalog.SequenceTypeSpec.toCatalogEntry() = SequenceCatalogEntry(
    id = id,
    slot = slot,
    groupZh = groupZh,
    groupEn = groupEn,
    titleZh = titleZh,
    titleEn = titleEn,
    supportLevel = level,
    hiddenByDefault = hiddenByDefault
)

fun emptyAdvancedSequence(name: String): NinaNode {
    val root = catalogRootContainer("NINA.Sequencer.Container.SequenceRootContainer, NINA.Sequencer", name)
    val start = catalogAreaContainer("NINA.Sequencer.Container.StartAreaContainer, NINA.Sequencer", "开始")
    val targets = catalogAreaContainer("NINA.Sequencer.Container.TargetAreaContainer, NINA.Sequencer", "目标")
    val end = catalogAreaContainer("NINA.Sequencer.Container.EndAreaContainer, NINA.Sequencer", "结束")
    val rootId = checkNotNull(root.id)
    listOf(start, targets, end).forEach { area -> area.fields["Parent"] = NinaValue.Ref(rootId) }
    val items = root.fields.getValue("Items") as NinaValue.Collection
    root.fields["Items"] = items.copy(values = listOf(start, targets, end).map { NinaValue.Obj(it) })
    return root
}

fun sequenceNodeTitle(node: NinaNode, chinese: Boolean): String {
    val catalog = SequenceCatalog.specByClass(node.className)
    val base = if (catalog == null) {
        node.className
    } else if (chinese) {
        catalog.titleZh
    } else {
        catalog.titleEn
    }
    val name = node.textField("Name") ?: node.textField("ComboBoxText")
    return if (name.isNullOrBlank() || name == base) base else "$base · $name"
}

fun sequenceNodeDisabled(node: NinaNode): Boolean = node.intField("Status") == SEQUENCE_STATUS_DISABLED

fun sequenceStructural(node: NinaNode): Boolean = node.className in setOf(
    "SequenceRootContainer",
    "StartAreaContainer",
    "TargetAreaContainer",
    "EndAreaContainer"
)

fun editableFields(node: NinaNode): List<SequenceEditField> {
    val fields = ArrayList<SequenceEditField>()
    val spec = SequenceCatalog.specByClass(node.className)
    if (spec?.isSet == true || node.fields.containsKey("Name") || node.className.endsWith("Container")) {
        fields += SequenceEditField("Name", "名称", "Name")
    }
    if (node.className == "DeepSkyObjectContainer") {
        fields += SequenceEditField("TargetName", "目标名", "Target name")
    }
    spec?.fields?.forEach { field ->
        fields += SequenceEditField(field.editPath, field.labelZh, field.labelEn)
    }
    if (!sequenceStructural(node) && spec?.slot != SequenceSlot.Condition) {
        fields += SequenceEditField("ErrorBehavior", "失败策略", "On error")
        fields += SequenceEditField("Attempts", "重试", "Attempts")
    }
    return fields.distinctBy { it.path }
}

fun sequenceIsTimeInstruction(node: NinaNode): Boolean =
    node.className == "TimeCondition" || node.className == "WaitForTime"

fun sequenceParamSummary(node: NinaNode, chinese: Boolean): String {
    val params = baseParamSummary(node, chinese)
    val action = node.centerAction() ?: return params
    if (SequenceCenterPolicy.FIELD !in action.fields) return params
    val policy = action.centerPolicy()?.summary(chinese) ?: if (chinese) "请检查居中设置" else "Check centering"
    return listOf(policy, params).filter(String::isNotBlank).joinToString(" · ")
}

private fun baseParamSummary(node: NinaNode, chinese: Boolean): String {
    if (sequenceIsTimeInstruction(node)) return sequenceTimeInstructionSummary(node, chinese)
    if (node.className == "DeepSkyObjectContainer") {
        val parts = ArrayList<String>()
        dsoTargetName(node)?.takeIf(String::isNotBlank)?.let { parts += it }
        val ra = dsoRaHours(node)
        val dec = dsoDecDegrees(node)
        if (ra != null && dec != null) {
            parts += if (chinese) "赤经 ${formatDecimal(ra, 4)} h" else "RA ${formatDecimal(ra, 4)} h"
            parts += if (chinese) "赤纬 ${signedDegrees(dec)}" else "Dec ${signedDegrees(dec)}"
        }
        return parts.joinToString(" · ")
    }
    val spec = SequenceCatalog.specByClass(node.className) ?: return ""
    if (spec.fields.any { it.key == "Inherited" }) {
        val inheritedLabel = if (chinese) "使用目标坐标" else "Use target coordinates"
        val manualLabel = if (chinese) "手动坐标" else "Manual coordinates"
        if (sequenceInherited(node)) return inheritedLabel
        val parts = ArrayList<String>()
        parts += manualLabel
        manualCoordinateSummary(node, chinese).takeIf(String::isNotBlank)?.let { parts += it }
        spec.fields
            .filterNot { it.key in setOf("Inherited", "RAHours", "DecDegrees") }
            .forEach { field ->
                fieldSummaryPart(node, field, chinese)?.takeIf(String::isNotBlank)?.let { parts += it }
            }
        return parts.take(4).joinToString(" · ")
    }
    val parts = ArrayList<String>()
    spec.fields.forEach { field ->
        val part = fieldSummaryPart(node, field, chinese) ?: return@forEach
        if (part.isNotBlank()) parts += part
        if (parts.size >= 4) return@forEach
    }
    return parts.take(4).joinToString(" · ")
}

private fun manualCoordinateSummary(node: NinaNode, chinese: Boolean): String {
    val spec = SequenceCatalog.specByClass(node.className) ?: return ""
    val raSpec = spec.fields.firstOrNull { it.key == "RAHours" }
    val decSpec = spec.fields.firstOrNull { it.key == "DecDegrees" }
    if (raSpec == null && decSpec == null) return ""
    val parts = ArrayList<String>()
    raSpec?.let { field ->
        sequenceFieldDisplayText(node, field).toDoubleOrNull()?.let { ra ->
            parts += if (chinese) "赤经 ${formatSummaryNumber(ra)} h" else "RA ${formatSummaryNumber(ra)} h"
        }
    }
    decSpec?.let { field ->
        sequenceFieldDisplayText(node, field).toDoubleOrNull()?.let { dec ->
            parts += if (chinese) "赤纬 ${signedDegrees(dec)}" else "Dec ${signedDegrees(dec)}"
        }
    }
    return parts.joinToString(" · ")
}

private fun fieldSummaryPart(
    node: NinaNode,
    field: FieldSpec,
    chinese: Boolean
): String? {
    val text = sequenceFieldDisplayText(node, field)
    if (text.isBlank()) return null
    val label = if (chinese) field.labelZh else field.labelEn
    if (field.kind == FieldKind.Bool) {
        val enabled = text.equals("true", ignoreCase = true)
        return when (field.key) {
            "Inherited" -> if (enabled) {
                if (chinese) "使用目标坐标" else "Use target coordinates"
            } else {
                if (chinese) "手动坐标" else "Manual coordinates"
            }
            "OnOff" -> if (chinese) { if (enabled) "打开" else "关闭" }
                else { if (enabled) "On" else "Off" }
            "Absolute" -> if (chinese) { if (enabled) "绝对" else "相对" }
                else { if (enabled) "Absolute" else "Relative" }
            "ForceCalibration" -> if (enabled) {
                if (chinese) "强制校准" else "Force calibration"
            } else {
                if (chinese) "沿用已有校准" else "Keep existing calibration"
            }
            "TrendPerFilter" -> if (enabled) {
                if (chinese) "按滤镜统计" else "Per filter"
            } else {
                if (chinese) "不按滤镜统计" else "All filters"
            }
            else -> if (enabled) label else null
        }
    }
    val numeric = text.toDoubleOrNull()
    return when (field.key) {
        "ImageType" -> when (text.uppercase()) {
            "LIGHT" -> if (chinese) "亮场" else "Light"
            "FLAT" -> if (chinese) "平场" else "Flat"
            "DARK" -> if (chinese) "暗场" else "Dark"
            "BIAS" -> if (chinese) "偏置场" else "Bias"
            "SNAPSHOT" -> if (chinese) "快照" else "Snapshot"
            else -> text
        }
        "TrackingMode" -> when (text) {
            "0" -> if (chinese) "恒星速" else "Sidereal"
            "1" -> if (chinese) "月球速" else "Lunar"
            "2" -> if (chinese) "太阳速" else "Solar"
            "3" -> "King"
            "5" -> if (chinese) "停止跟踪" else "Tracking stopped"
            else -> "$label $text"
        }
        "Comparator" -> when (text) {
            "0" -> if (chinese) "约等于" else "Within 0.5"
            "1" -> if (chinese) "小于" else "Below"
            "2" -> if (chinese) "小于或等于" else "At or below"
            "3" -> if (chinese) "大于" else "Above"
            "4" -> if (chinese) "大于或等于" else "At or above"
            "5" -> if (chinese) "不等于" else "Not equal"
            else -> "$label $text"
        }
        "Binning" -> text.replace("x", "×")
        "Gain", "Offset" -> if (text == "-1" || text == "-1.0") {
            if (chinese) "$label 相机" else "$label camera"
        } else if (numeric != null) "$label ${formatSummaryNumber(numeric)}" else "$label $text"
        "ExposureTime" -> if (numeric != null) "${formatSummaryNumber(numeric)} s" else "$label $text"
        "Iterations" -> if (numeric != null) {
            if (chinese) "${formatSummaryNumber(numeric)} 次" else "${formatSummaryNumber(numeric)} times"
        } else "$label $text"
        "AfterExposures" -> if (numeric != null) {
            if (chinese) "每 ${formatSummaryNumber(numeric)} 张" else "Every ${formatSummaryNumber(numeric)} exposures"
        } else "$label $text"
        "Duration" -> if (numeric != null) "${formatSummaryNumber(numeric)} ${field.unit ?: "min"}"
            else if (field.unit.isNullOrBlank()) "$label $text" else "$label $text ${field.unit}"
        "Temperature" -> if (numeric != null) "${formatSummaryNumber(numeric)} °C" else "$label $text"
        "PositionAngle", "MechanicalAngle" -> if (numeric != null) "$label ${formatSummaryNumber(numeric)}°"
            else "$label $text"
        "ROIPct" -> if (numeric != null) "$label ${formatSummaryNumber(numeric)}%" else "$label $text"
        "USBLimit" -> "$label $text"
        else -> when {
            field.unit != null && numeric != null -> "$label ${formatSummaryNumber(numeric)} ${field.unit}"
            else -> "$label $text"
        }
    }
}

private fun formatSummaryNumber(value: Double): String {
    if (!value.isFinite()) return value.toString()
    val text = formatDecimal(value, 4)
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}

private fun signedDegrees(value: Double): String =
    (if (value >= 0.0) "+" else "") + formatSummaryNumber(value) + "°"

fun sequenceTimeInstructionSummary(node: NinaNode, chinese: Boolean): String {
    val provider = sequenceTimeProviderId(node)
    val offset = node.intField("MinutesOffset") ?: 0
    if (provider == "TimeProvider") {
        val clock = sequenceClockTimeText(node)
        val label = sequenceTimeProviderLabel(provider, chinese)
        return when {
            offset > 0 && chinese -> "$label $clock · 另加 $offset 分钟"
            offset < 0 && chinese -> "$label $clock · 另减 ${kotlin.math.abs(offset)} 分钟"
            offset > 0 -> "$label $clock · plus ${kotlin.math.abs(offset)} min"
            offset < 0 -> "$label $clock · minus ${kotlin.math.abs(offset)} min"
            else -> "$label $clock"
        }
    }
    val label = sequenceTimeProviderLabel(provider, chinese)
    return sequenceTimeOffsetPhrase(label, offset, chinese)
}

fun sequenceClockTimeText(node: NinaNode): String {
    val hours = (node.intField("Hours") ?: 0).coerceAtLeast(0)
    val minutes = (node.intField("Minutes") ?: 0).coerceAtLeast(0)
    val seconds = (node.intField("Seconds") ?: 0).coerceAtLeast(0)
    return hours.toString().padStart(2, '0') + ":" +
        minutes.toString().padStart(2, '0') + ":" +
        seconds.toString().padStart(2, '0')
}

fun sequenceTimeOffsetPhrase(label: String, offsetMinutes: Int, chinese: Boolean): String = when {
    offsetMinutes == 0 -> label
    chinese && offsetMinutes < 0 -> "${label}前 ${kotlin.math.abs(offsetMinutes)} 分钟"
    chinese -> "${label}后 ${kotlin.math.abs(offsetMinutes)} 分钟"
    offsetMinutes < 0 -> "${kotlin.math.abs(offsetMinutes)} min before $label"
    else -> "${kotlin.math.abs(offsetMinutes)} min after $label"
}

fun sequenceTimeProviderIsKnown(id: String): Boolean = id in SEQUENCE_TIME_PROVIDER_IDS

fun sequenceExpanded(node: NinaNode): Boolean =
    (node.fields["IsExpanded"] as? NinaValue.Bool)?.value != false

fun setSequenceExpanded(root: NinaNode, id: String, expanded: Boolean): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    node.fields["IsExpanded"] = NinaValue.Bool(expanded)
    return true
}

fun setAllSequenceExpanded(root: NinaNode, expanded: Boolean): Boolean {
    var changed = false
    fun walk(node: NinaNode) {
        if (!sequenceStructural(node) && SequenceCatalog.isSet(node.className)) {
            if (sequenceExpanded(node) != expanded) {
                node.fields["IsExpanded"] = NinaValue.Bool(expanded)
                changed = true
            }
        }
        listOf("Items", "Conditions", "Triggers").forEach { field ->
            node.collectionNodes(field).forEach(::walk)
        }
    }
    walk(root)
    return changed
}

fun resetSequenceProgress(root: NinaNode, id: String): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    fun reset(current: NinaNode) {
        if (current.intField("Status") != SEQUENCE_STATUS_DISABLED) current.fields.remove("Status")
        if (current.className == "LoopCondition") {
            current.fields["CompletedIterations"] = NinaValue.Num(0.0, true)
        }
        if (current.className == "TakeExposure" || current.className == "TakeSubframeExposure") {
            current.fields["ExposureCount"] = NinaValue.Num(0.0, true)
        }
        listOf("Items", "Conditions", "Triggers").forEach { field ->
            current.collectionNodes(field).forEach { reset(it) }
        }
        current.triggerRunnerNodes().forEach(::reset)
    }
    reset(node)
    return true
}

fun dsoTargetName(node: NinaNode): String? =
    ((node.fields["Target"] as? NinaValue.Obj)?.node)?.textField("TargetName")

fun dsoRaHours(node: NinaNode): Double? {
    return dsoCoordinates(node)?.let(::coordinateRaHours)
}

fun coordinateRaHours(coordinates: NinaNode): Double? {
    val hours = coordinates.doubleField("RAHours") ?: return null
    val minutes = coordinates.doubleField("RAMinutes") ?: 0.0
    val seconds = coordinates.doubleField("RASeconds") ?: 0.0
    return hours + minutes / 60.0 + seconds / 3600.0
}

fun dsoDecDegrees(node: NinaNode): Double? {
    return dsoCoordinates(node)?.let(::coordinateDecDegrees)
}

fun coordinateDecDegrees(coordinates: NinaNode): Double? {
    val degrees = coordinates.doubleField("DecDegrees") ?: return null
    val minutes = coordinates.doubleField("DecMinutes") ?: 0.0
    val seconds = coordinates.doubleField("DecSeconds") ?: 0.0
    val absolute = kotlin.math.abs(degrees) + minutes / 60.0 + seconds / 3600.0
    val negative = (coordinates.fields["NegativeDec"] as? NinaValue.Bool)?.value == true || degrees < 0
    return if (negative) -absolute else absolute
}

fun dsoPositionAngle(node: NinaNode): Double? {
    val target = (node.fields["Target"] as? NinaValue.Obj)?.node ?: return null
    target.doubleField("PositionAngle")?.let { return it }
    return target.doubleField("Rotation")?.let { 360.0 - it }
}

fun applyDsoSkyTarget(
    root: NinaNode,
    id: String,
    name: String,
    raHours: Double,
    decDeg: Double,
    positionAngleDeg: Double
): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    if (node.className != "DeepSkyObjectContainer") return false
    val target = (node.fields["Target"] as? NinaValue.Obj)?.node ?: return false
    val coordinates = dsoCoordinates(node) ?: return false
    writeScalar(target, "TargetName", name)
    node.fields["Name"] = NinaValue.Text(name)
    writeScalar(target, "PositionAngle", positionAngleDeg.toString())
    writeDsoEquatorial(coordinates, raHours, decDeg)
    return true
}

val SEQUENCE_TIME_PROVIDER_IDS = listOf(
    "TimeProvider",
    "SunsetProvider",
    "SunriseProvider",
    "CivilDuskProvider",
    "CivilDawnProvider",
    "NauticalDuskProvider",
    "NauticalDawnProvider",
    "DuskProvider",
    "DawnProvider",
    "MeridianProvider"
)

fun sequenceTimeProviderLabel(id: String, chinese: Boolean): String = when (id) {
    "TimeProvider" -> if (chinese) "指定时刻" else "Clock time"
    "SunsetProvider" -> if (chinese) "日落" else "Sunset"
    "SunriseProvider" -> if (chinese) "日出" else "Sunrise"
    "CivilDuskProvider" -> if (chinese) "民用昏影终" else "Civil dusk"
    "CivilDawnProvider" -> if (chinese) "民用晨光始" else "Civil dawn"
    "NauticalDuskProvider" -> if (chinese) "航海昏影终" else "Nautical dusk"
    "NauticalDawnProvider" -> if (chinese) "航海晨光始" else "Nautical dawn"
    "DuskProvider" -> if (chinese) "天文昏影终" else "Astronomical dusk"
    "DawnProvider" -> if (chinese) "天文晨光始" else "Astronomical dawn"
    "MeridianProvider" -> if (chinese) "目标过中天" else "Meridian"
    else -> if (chinese) "未知时间来源 ($id)" else "Unknown time source ($id)"
}

fun sequenceTimeProviderId(node: NinaNode): String =
    ((node.fields["SelectedProvider"] as? NinaValue.Obj)?.node)?.className ?: "TimeProvider"

fun setSequenceTimeProvider(root: NinaNode, id: String, className: String): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    val type = "NINA.Sequencer.Utility.DateTimeProvider.$className, NINA.Sequencer"
    node.fields["SelectedProvider"] = NinaValue.Obj(catalogInstruction(type, linkedMapOf()))
    return true
}

fun sequenceInherited(node: NinaNode): Boolean =
    (node.fields["Inherited"] as? NinaValue.Bool)?.value == true

fun sequenceBinningText(node: NinaNode): String {
    val bin = (node.fields["Binning"] as? NinaValue.Obj)?.node ?: return "1x1"
    return "${bin.intField("X") ?: 1}x${bin.intField("Y") ?: 1}"
}

fun setSequenceBinning(root: NinaNode, id: String, text: String): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    val parts = text.lowercase().split('x', '×')
    val x = parts.getOrNull(0)?.toIntOrNull() ?: return false
    val y = parts.getOrNull(1)?.toIntOrNull() ?: x
    val existing = (node.fields["Binning"] as? NinaValue.Obj)?.node
    val bin = existing ?: binningMode().also { node.fields["Binning"] = NinaValue.Obj(it) }
    bin.fields["X"] = NinaValue.Num(x.toDouble(), true)
    bin.fields["Y"] = NinaValue.Num(y.toDouble(), true)
    return true
}

fun dsoCoordinateText(node: NinaNode, part: String): String {
    val coordinates = dsoCoordinates(node) ?: return ""
    val value = coordinates.fields[part]
    return when (value) {
        is NinaValue.Num -> when {
            value.integral -> value.value.toLong().toString()
            part == "RASeconds" || part == "DecSeconds" ->
                formatDecimal(value.value, 1)
            else -> value.value.toString()
        }
        is NinaValue.Bool -> value.value.toString()
        else -> coordinates.doubleField(part)?.toString().orEmpty()
    }
}

fun setDsoCoordinatePart(root: NinaNode, id: String, part: String, text: String): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    if (node.className != "DeepSkyObjectContainer") return false
    val coordinates = dsoCoordinates(node) ?: return false
    writeScalar(coordinates, part, text)
    return true
}

data class SequenceExposureLine(
    val filter: String,
    val seconds: Double,
    val count: Int,
    val imageType: String
)

fun dsoExposureSummary(target: NinaNode): List<SequenceExposureLine> {
    val lines = ArrayList<SequenceExposureLine>()
    var filter = "—"
    fun walk(node: NinaNode, multiplier: Int) {
        when (node.className) {
            "SwitchFilter" -> filter = node.textField("ComboBoxText") ?: filter
            "TakeExposure", "TakeSubframeExposure" -> {
                val seconds = expressionNumber(node, "ExposureTime") ?: 0.0
                val type = node.textField("ImageType") ?: "LIGHT"
                lines += SequenceExposureLine(filter, seconds, multiplier.coerceAtLeast(1), type)
            }
            else -> {
                val loop = node.collectionNodes("Conditions")
                    .firstOrNull { it.className == "LoopCondition" }
                    ?.let { (expressionNumber(it, "Iterations") ?: 1.0).toInt() }
                    ?: if (node.className == "SmartExposure" || node.className == "TakeManyExposures") {
                        (expressionNumber(node, "Iterations") ?: 1.0).toInt()
                    } else {
                        1
                    }
                node.childItems().forEach { walk(it, multiplier * loop) }
            }
        }
    }
    walk(target, 1)
    return lines
}

fun sequenceFileStem(name: String): String =
    name.trim().ifBlank { "untitled" }
        .replace(Regex("""[\\/:*?"<>|]"""), "_")
        .take(80)

fun sequenceSlotField(slot: SequenceSlot): String = when (slot) {
    SequenceSlot.Trigger -> "Triggers"
    SequenceSlot.Condition -> "Conditions"
    SequenceSlot.Item -> "Items"
}

/** Assign fresh IDs only to new children, never to an existing panel being moved. */
fun copySequenceChild(incoming: NinaNode, parentId: String): NinaNode =
    cloneNode(incoming, HashMap()).apply { fields["Parent"] = NinaValue.Ref(parentId) }

fun insertSequenceSnippet(root: NinaNode, parentId: String, incoming: NinaNode, field: String? = null): Boolean {
    val parent = findSequenceNode(root, parentId) ?: return false
    val spec = SequenceCatalog.specByClass(incoming.className)
    val slotField = field ?: when {
        spec?.slot == SequenceSlot.Trigger || incoming.className.contains("Trigger") -> "Triggers"
        spec?.slot == SequenceSlot.Condition || incoming.className.endsWith("Condition") -> "Conditions"
        else -> "Items"
    }
    val slot = when (slotField) {
        "Conditions" -> SequenceSlot.Condition
        "Triggers" -> SequenceSlot.Trigger
        else -> SequenceSlot.Item
    }
    if (!sequenceAcceptsSlot(parent, slot)) return false
    val copy = copySequenceChild(incoming, parentId)
    val collection = ensureCollection(parent, slotField, slot)
    parent.fields[slotField] = collection.copy(values = collection.values + NinaValue.Obj(copy))
    return true
}

fun addSequenceNodeAt(
    root: NinaNode,
    parentId: String,
    catalogId: String,
    field: String,
    index: Int,
    currentFilterOnly: Boolean = false
): Boolean {
    if (!addSequenceNode(root, parentId, catalogId, currentFilterOnly)) return false
    val added = findSequenceNode(root, parentId)?.collectionNodes(field)?.lastOrNull() ?: return true
    val id = added.id ?: return true
    relocateSequenceNode(root, id, parentId, field, index)
    return true
}

fun formatRaHours(hours: Double): String {
    val sign = if (hours < 0) "-" else ""
    val abs = kotlin.math.abs(hours)
    val h = abs.toInt()
    val m = ((abs - h) * 60.0).toInt()
    val s = ((abs - h) * 60.0 - m) * 60.0
    return sign + h.toString().padStart(2, '0') + "h" + m.toString().padStart(2, '0') + "m" +
        formatDecimal(s, 1).padStart(4, '0') + "s"
}

fun formatDecDegrees(degrees: Double): String {
    val sign = if (degrees < 0) "-" else "+"
    val abs = kotlin.math.abs(degrees)
    val d = abs.toInt()
    val m = ((abs - d) * 60.0).toInt()
    val s = ((abs - d) * 60.0 - m) * 60.0
    return sign + d.toString().padStart(2, '0') + "°" + m.toString().padStart(2, '0') + "′" +
        formatDecimal(s, 1).padStart(4, '0') + "″"
}

fun sequenceHidesLoopSections(className: String): Boolean =
    className != "SequentialContainer" && className != "DeepSkyObjectContainer"

private fun sequenceAcceptsSlot(parent: NinaNode, slot: SequenceSlot): Boolean =
    when (parent.className) {
        "SequenceRootContainer" -> slot == SequenceSlot.Trigger
        "StartAreaContainer", "TargetAreaContainer", "EndAreaContainer" -> slot == SequenceSlot.Item
        else -> true
    }

/** Coordinates object preferred by SequenceRuntime.instructionCoordinates. */
fun sequenceInstructionCoordinateNode(node: NinaNode): NinaNode? {
    val direct = (node.fields["Coordinates"] as? NinaValue.Obj)?.node
    if (direct != null) return direct
    val data = (node.fields["Data"] as? NinaValue.Obj)?.node
    return (data?.fields?.get("Coordinates") as? NinaValue.Obj)?.node
}

/**
 * Value shown in summaries and editors. NINA omits default-valued properties in some
 * JSON files; display the effective default without adding fields until the user edits.
 */
fun sequenceFieldDisplayText(node: NinaNode, spec: FieldSpec): String {
    val raw = sequenceFieldText(node, spec.editPath)
    if (raw.isNotBlank()) return raw
    return when (spec.key) {
        "ExposureTime" -> "1"
        "Gain", "Offset" -> "-1"
        "ImageType" -> "LIGHT"
        else -> when (spec.kind) {
            FieldKind.Bool -> (spec.defaultBool ?: false).toString()
            FieldKind.Number, FieldKind.Expression ->
                spec.defaultNumber?.let(::formatSummaryNumber).orEmpty()
            FieldKind.Text -> spec.defaultText.orEmpty()
        }
    }
}

fun sequenceFieldText(node: NinaNode, path: String): String {
    if (node.className != "DeepSkyObjectContainer") {
        sequenceInstructionCoordinateNode(node)?.let { coordinates ->
            when (path) {
                "RAHours" -> return coordinateRaHours(coordinates)?.toString().orEmpty()
                "DecDegrees" -> return coordinateDecDegrees(coordinates)?.toString().orEmpty()
            }
        }
    }
    if (node.className == "DeepSkyObjectContainer") {
        when (path) {
            "RAHours" -> return dsoRaHours(node)?.toString().orEmpty()
            "DecDegrees" -> return dsoDecDegrees(node)?.toString().orEmpty()
            "TargetName" -> return dsoTargetName(node).orEmpty()
            "PositionAngle" -> {
                val angle = dsoPositionAngle(node) ?: return ""
                return if (angle % 1.0 == 0.0) angle.toLong().toString() else angle.toString()
            }
            "RAMinutes", "RASeconds", "DecMinutes", "DecSeconds" ->
                return dsoCoordinateText(node, path)
        }
    }
    if (path == "Binning") return sequenceBinningText(node)
    if (path == "SelectedProvider") return sequenceTimeProviderId(node)
    val target = resolveFieldNode(node, path) ?: return ""
    val name = path.substringAfterLast('.')
    expressionDefinition(target, name)?.let { return it }
    return when (val value = target.fields[name]) {
        is NinaValue.Text -> value.value
        is NinaValue.Num -> if (value.integral) value.value.toLong().toString() else value.value.toString()
        is NinaValue.Bool -> value.value.toString()
        else -> ""
    }
}

internal fun sequenceExpressionInputIsIntermediate(text: String): Boolean =
    text.trim() in setOf("-", "+", ".", "-.", "+.")

internal fun sequenceExpressionInputIsUnsupported(text: String): Boolean =
    text.isNotBlank() &&
        !sequenceExpressionInputIsIntermediate(text) &&
        text.toDoubleOrNull() == null

fun findSequenceNode(root: NinaNode, id: String): NinaNode? {
    if (root.id == id) return root
    for (field in listOf("Items", "Conditions", "Triggers")) {
        for (child in root.collectionNodes(field)) {
            findSequenceNode(child, id)?.let { return it }
        }
    }
    return null
}

/**
 * Resolves the target container with the same fallback as SequenceRuntime.targetContainer:
 * an enabled TargetAreaContainer child that contains the node, otherwise the sole enabled target.
 */
fun sequenceEnclosingTarget(root: NinaNode, id: String): NinaNode? {
    val targetArea = root.collectionNodes("Items")
        .firstOrNull { it.className == "TargetAreaContainer" }
    val enabledTargets = targetArea?.collectionNodes("Items")
        ?.filter { it.className == "DeepSkyObjectContainer" && !sequenceNodeDisabled(it) }
        .orEmpty()
    return enabledTargets.firstOrNull { findSequenceNode(it, id) != null }
        ?: enabledTargets.singleOrNull()
}

/** Deep copy for an edit dialog. IDs stay identical so existing edit helpers can target the draft. */
fun copySequenceNodeForEdit(node: NinaNode): NinaNode = NinaNode(
    node.type,
    node.id,
    LinkedHashMap<String, NinaValue>().also { fields ->
        node.fields.forEach { (key, value) -> fields[key] = copySequenceValueForEdit(value) }
    }
)

private fun copySequenceValueForEdit(value: NinaValue): NinaValue = when (value) {
    NinaValue.Null -> NinaValue.Null
    is NinaValue.Bool -> value
    is NinaValue.Num -> value
    is NinaValue.Text -> value
    is NinaValue.Ref -> value
    is NinaValue.Obj -> NinaValue.Obj(copySequenceNodeForEdit(value.node))
    is NinaValue.Array -> NinaValue.Array(value.values.map(::copySequenceValueForEdit))
    is NinaValue.Collection -> NinaValue.Collection(
        value.type,
        value.id,
        value.values.map(::copySequenceValueForEdit)
    )
}

/**
 * Commits only editable fields from a dialog draft. Child collections stay owned by the host
 * document so reordering or adding instructions while a dialog is open cannot be overwritten.
 */
fun applySequenceNodeEdit(root: NinaNode, draft: NinaNode): Boolean {
    val id = draft.id ?: return false
    val target = findSequenceNode(root, id) ?: return false
    fun applyFields(real: NinaNode, edited: NinaNode) {
        edited.fields.forEach { (key, value) ->
            if (key !in setOf("Items", "Conditions", "Triggers")) {
                real.fields[key] = value
            }
        }
        for (field in listOf("Items", "Conditions", "Triggers")) {
            val editedChildren = edited.collectionNodes(field)
            if (editedChildren.isEmpty()) continue
            val realChildren = real.collectionNodes(field)
            editedChildren.forEach { editedChild ->
                val childId = editedChild.id ?: return@forEach
                realChildren.firstOrNull { it.id == childId }?.let { realChild ->
                    applyFields(realChild, editedChild)
                }
            }
        }
    }
    applyFields(target, draft)
    return true
}

/**
 * Updates the optional SwitchFilter child of SmartExposure without changing the
 * NINA JSON schema. A null filter removes that optional step so the exposure uses
 * the optical path as-is.
 */
fun smartExposureFilterNode(node: NinaNode): NinaNode? {
    if (node.className != "SmartExposure") return null
    val children = node.childItems()
    val switchIndices = children.indices.filter { children[it].className == "SwitchFilter" }
    if (switchIndices.size != 1) return null
    val switchIndex = switchIndices.single()
    val exposureIndex = children.indexOfFirst {
        it.className == "TakeExposure" || it.className == "TakeSubframeExposure"
    }
    return if (switchIndex == 0 && exposureIndex == 1) children[switchIndex] else null
}

fun setSmartExposureFilter(root: NinaNode, id: String, filterName: String?): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    if (node.className != "SmartExposure") return false
    val items = node.fields["Items"] as? NinaValue.Collection ?: return false
    val hasAnySwitch = items.values.any {
        (it as? NinaValue.Obj)?.node?.className == "SwitchFilter"
    }
    val standardSwitch = smartExposureFilterNode(node)
    if (filterName.isNullOrBlank()) {
        if (hasAnySwitch && standardSwitch == null) return false
        node.fields["Items"] = items.copy(
            values = items.values.filterNot { value ->
                val child = (value as? NinaValue.Obj)?.node
                child != null && child === standardSwitch
            }
        )
        return true
    }
    if (hasAnySwitch && standardSwitch == null) return false
    if (standardSwitch != null) {
        val switch = standardSwitch
        switch.fields["ComboBoxText"] = NinaValue.Text(filterName)
        ((switch.fields["Filter"] as? NinaValue.Obj)?.node)?.let { filter ->
            filter.fields["_name"] = NinaValue.Text(filterName)
        }
        return true
    }
    val first = node.childItems().firstOrNull()
    if (first?.className !in setOf("TakeExposure", "TakeSubframeExposure")) return false
    val switch = SequenceCatalog.create("SwitchFilter")
    switch.fields["ComboBoxText"] = NinaValue.Text(filterName)
    switch.fields["Parent"] = NinaValue.Ref(id)
    node.fields["Items"] = items.copy(values = listOf(NinaValue.Obj(switch)) + items.values)
    return true
}

fun addSequenceNode(
    root: NinaNode,
    parentId: String,
    catalogId: String,
    currentFilterOnly: Boolean = false
): Boolean {
    val parent = findSequenceNode(root, parentId) ?: return false
    val entry = catalogEntry(catalogId) ?: return false
    if (!sequenceAcceptsSlot(parent, entry.slot)) return false
    val field = when (entry.slot) {
        SequenceSlot.Trigger -> "Triggers"
        SequenceSlot.Condition -> "Conditions"
        SequenceSlot.Item -> "Items"
    }
    val child = createCatalogNode(entry, currentFilterOnly)
    child.fields["Parent"] = NinaValue.Ref(parentId)
    val collection = ensureCollection(parent, field, entry.slot)
    parent.fields[field] = collection.copy(values = collection.values + NinaValue.Obj(child))
    return true
}

fun duplicateSequenceNode(root: NinaNode, id: String): Boolean {
    val slot = findSlot(root, id) ?: return false
    val source = (slot.collection.values[slot.index] as? NinaValue.Obj)?.node ?: return false
    if (sequenceStructural(source)) return false
    val copy = cloneNode(source, HashMap())
    copy.fields["Status"] = NinaValue.Num(0.0, true)
    copy.fields["Parent"] = NinaValue.Ref(checkNotNull(slot.owner.id))
    val values = slot.collection.values.toMutableList()
    values.add(slot.index + 1, NinaValue.Obj(copy))
    slot.owner.fields[slot.field] = slot.collection.copy(values = values)
    return true
}

fun deleteSequenceNode(root: NinaNode, id: String): Boolean {
    val slot = findSlot(root, id) ?: return false
    val source = (slot.collection.values[slot.index] as? NinaValue.Obj)?.node ?: return false
    if (sequenceStructural(source)) return false
    val values = slot.collection.values.filterIndexed { index, _ -> index != slot.index }
    slot.owner.fields[slot.field] = slot.collection.copy(values = values)
    return true
}

fun moveSequenceNode(root: NinaNode, id: String, up: Boolean): Boolean {
    val slot = findSlot(root, id) ?: return false
    if (up && slot.index == 0) return false
    if (!up && slot.index >= slot.collection.values.lastIndex) return false
    val ownerId = slot.owner.id ?: return false
    val insertion = if (up) slot.index - 1 else slot.index + 2
    return relocateSequenceNode(root, id, ownerId, slot.field, insertion)
}

fun relocateSequenceNode(root: NinaNode, id: String, targetParentId: String, field: String, index: Int): Boolean {
    if (field != "Items" && field != "Conditions" && field != "Triggers") return false
    val slot = findSlot(root, id) ?: return false
    if (slot.field != field) return false
    val node = (slot.collection.values[slot.index] as? NinaValue.Obj)?.node ?: return false
    if (sequenceStructural(node)) return false
    val targetParent = findSequenceNode(root, targetParentId) ?: return false
    val targetSlot = when (field) {
        "Conditions" -> SequenceSlot.Condition
        "Triggers" -> SequenceSlot.Trigger
        else -> SequenceSlot.Item
    }
    if (!sequenceAcceptsSlot(targetParent, targetSlot)) return false
    if (subtreeContains(node, targetParentId)) return false
    val sourceValues = slot.collection.values.toMutableList()
    val moved = sourceValues.removeAt(slot.index)
    if (slot.owner.id == targetParentId) {
        var insertAt = index
        if (slot.index < insertAt) insertAt -= 1
        val clamped = insertAt.coerceIn(0, sourceValues.size)
        if (clamped == slot.index) return false
        sourceValues.add(clamped, moved)
        slot.owner.fields[field] = slot.collection.copy(values = sourceValues)
        return true
    }
    slot.owner.fields[field] = slot.collection.copy(values = sourceValues)
    node.fields["Parent"] = NinaValue.Ref(targetParentId)
    val targetCollection = ensureCollection(targetParent, field, targetSlot)
    val targetValues = targetCollection.values.toMutableList()
    targetValues.add(index.coerceIn(0, targetValues.size), moved)
    targetParent.fields[field] = targetCollection.copy(values = targetValues)
    return true
}

private fun subtreeContains(node: NinaNode, id: String): Boolean {
    if (node.id == id) return true
    return listOf("Items", "Conditions", "Triggers").any { field ->
        node.collectionNodes(field).any { subtreeContains(it, id) }
    }
}

fun setSequenceDisabled(root: NinaNode, id: String, disabled: Boolean): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    if (node.className == "SequenceRootContainer") return false
    node.fields["Status"] = NinaValue.Num(if (disabled) SEQUENCE_STATUS_DISABLED.toDouble() else 0.0, true)
    return true
}

fun enableOnlyMosaicPanel(root: NinaNode, id: String): Boolean {
    val area = root.childItems().firstOrNull { it.className == "TargetAreaContainer" }
        ?: return false
    val selected = area.childItems().firstOrNull {
        it.id == id && it.className == "DeepSkyObjectContainer" &&
            it.intField("MosaicPanelNumber") != null
    } ?: return false
    area.childItems()
        .filter { it.className == "DeepSkyObjectContainer" && it.intField("MosaicPanelNumber") != null }
        .forEach { panel ->
            panel.fields["Status"] = NinaValue.Num(
                if (panel === selected) 0.0 else SEQUENCE_STATUS_DISABLED.toDouble(),
                true
            )
        }
    resetSequenceProgress(root, id)
    return true
}

fun setSequenceField(root: NinaNode, id: String, path: String, text: String): Boolean {
    val node = findSequenceNode(root, id) ?: return false
    if (node.className == "DeepSkyObjectContainer") {
        if (path == "RAHours") {
            val coordinates = dsoCoordinates(node) ?: return false
            val hours = text.toDoubleOrNull()?.takeIf { it in 0.0..24.0 } ?: return false
            writeDsoEquatorial(coordinates, hours, dsoDecDegrees(node) ?: 0.0)
            return true
        }
        if (path == "DecDegrees") {
            val coordinates = dsoCoordinates(node) ?: return false
            val degrees = text.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return false
            writeDsoEquatorial(coordinates, dsoRaHours(node) ?: 0.0, degrees)
            return true
        }
        if (path == "TargetName") {
            val target = (node.fields["Target"] as? NinaValue.Obj)?.node ?: return false
            writeScalar(target, "TargetName", text)
            return true
        }
        if (path == "PositionAngle") {
            val target = (node.fields["Target"] as? NinaValue.Obj)?.node ?: return false
            writeScalar(target, "PositionAngle", text)
            return true
        }
        if (path in setOf("RAMinutes", "RASeconds", "DecMinutes", "DecSeconds")) {
            return setDsoCoordinatePart(root, id, path, text)
        }
    }
    if (path == "Binning") return setSequenceBinning(root, id, text)
    if (path == "SelectedProvider") return setSequenceTimeProvider(root, id, text)
    if (path == "RAHours" || path == "DecDegrees") {
        val coordinates = sequenceInstructionCoordinateNode(node)
        val value = text.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: return false
        if (path == "RAHours" && value !in 0.0..24.0) return false
        if (path == "DecDegrees" && value !in -90.0..90.0) return false
        if (coordinates != null) {
            val ra = if (path == "RAHours") value else coordinateRaHours(coordinates) ?: 0.0
            val dec = if (path == "DecDegrees") value else coordinateDecDegrees(coordinates) ?: 0.0
            writeDsoEquatorial(coordinates, ra, dec)
            return true
        }
        val spec = SequenceCatalog.specByClass(node.className)
        val raSpec = spec?.fields?.firstOrNull { it.editPath == "RAHours" } ?: return false
        val decSpec = spec.fields.firstOrNull { it.editPath == "DecDegrees" } ?: return false
        val ra = if (path == "RAHours") value else sequenceFieldDisplayText(node, raSpec).toDoubleOrNull() ?: 0.0
        val dec = if (path == "DecDegrees") value else sequenceFieldDisplayText(node, decSpec).toDoubleOrNull() ?: 0.0
        node.fields["RAHours"] = NinaValue.Num(ra, integral = ra % 1.0 == 0.0)
        node.fields["DecDegrees"] = NinaValue.Num(dec, integral = dec % 1.0 == 0.0)
        return true
    }
    if (path == "Attempts") {
        val attempts = text.trim().toIntOrNull()?.takeIf { it >= 0 } ?: return false
        node.fields["Attempts"] = NinaValue.Num(attempts.toDouble(), true)
        return true
    }
    if (path == "ErrorBehavior") {
        val behavior = text.trim().toIntOrNull()?.takeIf { it in 0..3 } ?: return false
        node.fields["ErrorBehavior"] = NinaValue.Num(behavior.toDouble(), true)
        return true
    }
    if (path == "MinutesOffset") {
        val offset = text.trim().toIntOrNull() ?: return false
        node.fields["MinutesOffset"] = NinaValue.Num(offset.toDouble(), true)
        return true
    }
    val target = resolveFieldNode(node, path) ?: return false
    val name = path.substringAfterLast('.')
    val spec = SequenceCatalog.specByClass(node.className)?.fields?.firstOrNull { it.editPath == path }
    if (spec != null) {
        when (spec.kind) {
            FieldKind.Bool -> {
                val lower = text.trim().lowercase()
                if (lower != "true" && lower != "false") return false
                target.fields[spec.key] = NinaValue.Bool(lower == "true")
                return true
            }
            FieldKind.Text -> {
                target.fields[spec.key] = NinaValue.Text(text)
                return true
            }
            FieldKind.Number -> {
                val number = text.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: return false
                if (spec.integral && number % 1.0 != 0.0) return false
                if (!isValidSequenceClockOrRange(path, number)) return false
                writeNumberField(target, spec.key, number, spec.integral)
                return true
            }
            FieldKind.Expression -> {
                if (text.isBlank() || sequenceExpressionInputIsIntermediate(text)) return false
            }
        }
    } else if (path == "Name") {
        target.fields[name] = NinaValue.Text(text)
        return true
    }
    writeScalar(target, name, text)
    if (node.className in setOf("SmartExposure", "TakeManyExposures") && path == "Iterations") {
        node.collectionNodes("Conditions").firstOrNull { it.className == "LoopCondition" }?.let { loop ->
            writeScalar(loop, "Iterations", text)
        }
    }
    return true
}

private fun isValidSequenceClockOrRange(path: String, value: Double): Boolean = when (path) {
    "Hours" -> value in 0.0..23.0 && value % 1.0 == 0.0
    "Minutes", "Seconds" -> value in 0.0..59.0 && value % 1.0 == 0.0
    else -> true
}

/**
 * Writes a numeric field and keeps legacy expression metadata in sync when the
 * imported NINA JSON already carries `<name>Expression` or `<name>Definition`.
 */
private fun writeNumberField(node: NinaNode, name: String, value: Double, integral: Boolean) {
    val whole = value % 1.0 == 0.0
    val definition = if (whole) value.toLong().toString() else value.toString()
    (node.fields["${name}Expression"] as? NinaValue.Obj)?.node?.let { expression ->
        val fields = LinkedHashMap(expression.fields)
        fields["Definition"] = NinaValue.Text(definition)
        node.fields["${name}Expression"] = NinaValue.Obj(
            NinaNode(expression.type, expression.id, fields)
        )
    }
    if (node.fields.containsKey("${name}Definition")) {
        node.fields["${name}Definition"] = NinaValue.Text(definition)
    }
    node.fields[name] = NinaValue.Num(value, integral = integral || whole)
}

private data class NodeSlot(val owner: NinaNode, val field: String, val index: Int, val collection: NinaValue.Collection)

private fun findSlot(root: NinaNode, id: String): NodeSlot? {
    for (field in listOf("Items", "Conditions", "Triggers")) {
        val collection = root.fields[field] as? NinaValue.Collection ?: continue
        collection.values.forEachIndexed { index, value ->
            val child = (value as? NinaValue.Obj)?.node ?: return@forEachIndexed
            if (child.id == id) return NodeSlot(root, field, index, collection)
            findSlot(child, id)?.let { return it }
        }
    }
    return null
}

private fun createCatalogNode(
    entry: SequenceCatalogEntry,
    currentFilterOnly: Boolean
): NinaNode = SequenceCatalog.create(entry.id, currentFilterOnly)

private fun ensureCollection(parent: NinaNode, field: String, slot: SequenceSlot): NinaValue.Collection {
    val existing = parent.fields[field] as? NinaValue.Collection
    if (existing != null) return existing
    return catalogCollection(slotElementType(slot))
}

private fun cloneNode(node: NinaNode, ids: HashMap<String, String>): NinaNode {
    val newId = node.id?.let { old -> ids.getOrPut(old) { nextSequenceEditId() } }
    val fields = LinkedHashMap<String, NinaValue>()
    node.fields.forEach { (key, value) -> fields[key] = cloneValue(value, ids) }
    return NinaNode(node.type, newId, fields)
}

private fun cloneValue(value: NinaValue, ids: HashMap<String, String>): NinaValue = when (value) {
    NinaValue.Null -> NinaValue.Null
    is NinaValue.Bool -> value
    is NinaValue.Num -> value
    is NinaValue.Text -> value
    is NinaValue.Ref -> NinaValue.Ref(ids[value.id] ?: value.id)
    is NinaValue.Obj -> NinaValue.Obj(cloneNode(value.node, ids))
    is NinaValue.Array -> NinaValue.Array(value.values.map { cloneValue(it, ids) })
    is NinaValue.Collection -> NinaValue.Collection(
        type = value.type,
        id = value.id?.let { old -> ids.getOrPut(old) { nextSequenceEditId() } },
        values = value.values.map { cloneValue(it, ids) }
    )
}

private fun dsoCoordinates(node: NinaNode): NinaNode? =
    ((node.fields["Target"] as? NinaValue.Obj)?.node?.fields?.get("InputCoordinates") as? NinaValue.Obj)?.node

private fun writeDsoEquatorial(coordinates: NinaNode, raHours: Double, decDeg: Double) {
    val ra = splitSexagesimal(raHours.coerceIn(0.0, 24.0))
    val decAbs = splitSexagesimal(kotlin.math.abs(decDeg))
    val signedDegrees = if (decDeg < 0) -decAbs.first else decAbs.first
    coordinates.fields["RAHours"] = NinaValue.Num(ra.first.toDouble(), true)
    coordinates.fields["RAMinutes"] = NinaValue.Num(ra.second.toDouble(), true)
    coordinates.fields["RASeconds"] = NinaValue.Num(ra.third, integral = ra.third % 1.0 == 0.0)
    coordinates.fields["NegativeDec"] = NinaValue.Bool(decDeg < 0)
    coordinates.fields["DecDegrees"] = NinaValue.Num(signedDegrees.toDouble(), true)
    coordinates.fields["DecMinutes"] = NinaValue.Num(decAbs.second.toDouble(), true)
    coordinates.fields["DecSeconds"] = NinaValue.Num(decAbs.third, integral = decAbs.third % 1.0 == 0.0)
}

private fun resolveFieldNode(node: NinaNode, path: String): NinaNode? {
    if (!path.contains('.')) return node
    var current: NinaNode? = node
    val parts = path.split('.')
    for (part in parts.dropLast(1)) {
        current = (current?.fields?.get(part) as? NinaValue.Obj)?.node
    }
    return current
}

private fun writeScalar(node: NinaNode, name: String, text: String) {
    val number = text.toDoubleOrNull()?.takeIf { it.isFinite() }
    val hasExpression = node.fields.containsKey("${name}Expression") ||
        node.fields.containsKey("${name}Definition") ||
        name in setOf(
            "ExposureTime", "Gain", "Offset", "Temperature", "Duration",
            "Iterations", "AfterExposures", "Amount", "DistanceArcMinutes",
            "SampleSize", "Position"
        )
    if (hasExpression) {
        putExpression(node.fields, name, text)
        return
    }
    node.fields[name] = if (number != null) {
        NinaValue.Num(number, integral = number % 1.0 == 0.0)
    } else {
        NinaValue.Text(text)
    }
}

fun splitSexagesimal(value: Double): Triple<Int, Int, Double> {
    val totalTenths = (abs(value) * 36_000.0).roundToLong()
    val whole = (totalTenths / 36_000L).toInt()
    val remainder = totalTenths % 36_000L
    val minutes = (remainder / 600L).toInt()
    val seconds = (remainder % 600L) / 10.0
    return Triple(whole, minutes, seconds)
}
