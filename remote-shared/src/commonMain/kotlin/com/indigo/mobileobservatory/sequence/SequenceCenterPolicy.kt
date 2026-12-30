package com.indigo.mobileobservatory.sequence

enum class SequenceCenterPath {
    PRIMARY, AUX_TO_PRIMARY, AUX_VERIFY_PRIMARY, AUX_ONLY
}

/** Persist intent only. The Host must acquire fresh optical evidence for every run. */
data class SequenceCenterPolicy(
    val path: SequenceCenterPath = SequenceCenterPath.PRIMARY,
    val toleranceArcmin: Int? = 1,
    val allowGuideHandoff: Boolean = false
) {
    val auxiliary get() = path != SequenceCenterPath.PRIMARY
    val secondaryOnly get() = path == SequenceCenterPath.AUX_ONLY
    val verifyPrimary get() = path == SequenceCenterPath.AUX_VERIFY_PRIMARY

    init {
        require(if (toleranceArcmin == null) path == SequenceCenterPath.AUX_TO_PRIMARY
            else toleranceArcmin in 1..30)
        require(auxiliary || !allowGuideHandoff)
    }

    // One versioned value prevents partial reads from granting a different axis or handoff.
    val wire: String
        get() = "v1/${path.name}/${toleranceArcmin ?: "FIELD"}/${if (allowGuideHandoff) "HANDOFF" else "KEEP"}"

    fun sourceLabel(chinese: Boolean): String = when (path) {
        SequenceCenterPath.PRIMARY -> if (chinese) "主相机" else "Main camera"
        SequenceCenterPath.AUX_TO_PRIMARY -> if (chinese) "导星相机 → 主镜" else "Guide camera → telescope"
        SequenceCenterPath.AUX_VERIFY_PRIMARY -> if (chinese) "导星相机 → 主镜复核" else "Guide camera → verify with main"
        SequenceCenterPath.AUX_ONLY -> if (chinese) "仅导星镜" else "Guide scope only"
    }

    fun summary(chinese: Boolean): String = listOfNotNull(
        sourceLabel(chinese),
        toleranceArcmin?.let { "$it′" } ?: if (chinese) "送入目镜" else "In eyepiece",
        if (allowGuideHandoff) (if (chinese) "允许暂停导星" else "May pause guiding") else null
    ).joinToString(" · ")

    companion object {
        const val FIELD = "IndigoCenterPolicy"
        const val CAPABILITY = "pointing.auxiliary"
        const val CONFIGURE = "sequence.configure.center"
        val LEGACY = SequenceCenterPolicy()

        fun parse(wire: String): SequenceCenterPolicy? {
            val tokens = wire.split('/', limit = 5)
            if (tokens.size != 4 || tokens[0] != "v1") return null
            val path = SequenceCenterPath.entries.firstOrNull { it.name == tokens[1] } ?: return null
            val tolerance = if (tokens[2] == "FIELD") null else tokens[2].toIntOrNull() ?: return null
            return runCatching { SequenceCenterPolicy(path, tolerance, tokens[3] == "HANDOFF") }
                .getOrNull()?.takeIf { it.wire == wire }
        }
    }
}

// Old installations must see an unsupported instruction rather than a familiar
// Center with an ignored extension, which could authorize a main-camera SYNC.
private const val OPTICAL_CENTER = "Indigo.Sequence.OpticalCenter"
private const val OPTICAL_ROTATE = "Indigo.Sequence.OpticalCenterAndRotate"

fun NinaNode.persistedType(): String = if (SequenceCenterPolicy.FIELD !in fields) type else when (className) {
    "Center" -> OPTICAL_CENTER
    "CenterAndRotate" -> OPTICAL_ROTATE
    else -> type
}

fun NinaNode.decodeCenterType(): NinaNode {
    val name = when (type) {
        OPTICAL_CENTER -> "Center"
        OPTICAL_ROTATE -> "CenterAndRotate"
        else -> return this
    }
    // A missing field in an explicitly typed step is a corrupt policy, not a legacy step.
    if (SequenceCenterPolicy.FIELD !in fields) fields[SequenceCenterPolicy.FIELD] = NinaValue.Null
    return NinaNode("NINA.Sequencer.SequenceItem.Platesolving.$name, NINA.Sequencer", id, fields)
}

/** The standard drift trigger owns a Center in its runner. Preserve custom runners verbatim. */
internal fun NinaNode.centerAction(): NinaNode? = when (className) {
    "Center", "CenterAndRotate" -> this
    "CenterAfterDriftTrigger" -> triggerInstructions().singleOrNull()?.takeIf { it.className == "Center" }
    else -> null
}

/** Absent means the original main-camera action. Malformed or misplaced requests never do. */
fun NinaNode.centerPolicy(): SequenceCenterPolicy? {
    val stored = fields[SequenceCenterPolicy.FIELD] ?: return SequenceCenterPolicy.LEGACY
    val policy = SequenceCenterPolicy.parse((stored as? NinaValue.Text)?.value ?: return null) ?: return null
    return policy.takeIf { className == "Center" || (className == "CenterAndRotate" && !it.auxiliary) }
}

fun NinaNode.setCenterPolicy(policy: SequenceCenterPolicy): Boolean {
    if (className != "Center" && (className != "CenterAndRotate" || policy.auxiliary)) return false
    if (policy == SequenceCenterPolicy.LEGACY) fields.remove(SequenceCenterPolicy.FIELD)
    else fields[SequenceCenterPolicy.FIELD] = NinaValue.Text(policy.wire)
    return true
}

// Only the automatically generated preamble belongs to a mosaic center. An auxiliary
// center performs its own slew and guide handoff after checking both optical paths.
const val MOSAIC_PREPARATION = "IndigoMosaicPreparation"

fun NinaNode.syncMosaicPreparations() {
    childItems().firstOrNull { it.className == "TargetAreaContainer" }?.childItems()?.forEach { panel ->
        if (panel.textField("MosaicPlanName") == null) return@forEach
        val steps = panel.childItems()
        val center = steps.firstOrNull { it.className == "Center" || it.className == "CenterAndRotate" }
        val auxiliary = center?.takeUnless(::sequenceNodeDisabled)?.centerPolicy()?.auxiliary == true
        for (step in steps) {
            if (step === center) break
            val suppressed = (step.fields[MOSAIC_PREPARATION] as? NinaValue.Bool)?.value ?: continue
            if (step.className != "StopGuiding" && step.className != "SlewScopeToRaDec") continue
            if (auxiliary && !sequenceNodeDisabled(step)) {
                step.fields["Status"] = NinaValue.Num(SEQUENCE_STATUS_DISABLED.toDouble(), true)
                step.fields[MOSAIC_PREPARATION] = NinaValue.Bool(true)
            } else if (!auxiliary && suppressed && center != null && center.centerPolicy() != null) {
                step.fields["Status"] = NinaValue.Num(0.0, true)
                step.fields[MOSAIC_PREPARATION] = NinaValue.Bool(false)
            }
        }
    }
}

internal fun NinaNode.centerReview(chinese: Boolean): List<String> = buildList {
    fun visit(node: NinaNode) {
        if (sequenceNodeDisabled(node)) return
        if (SequenceCenterPolicy.FIELD in node.fields) {
            add(node.centerPolicy()?.summary(chinese) ?: if (chinese) "请检查居中设置" else "Check centering")
        }
        listOf("Items", "Triggers", "Conditions").forEach { field -> node.collectionNodes(field).forEach(::visit) }
        node.triggerRunnerNodes().forEach(::visit)
    }
    visit(this@centerReview)
}.distinct()

// Scan even unsupported representations. A legacy Host would otherwise insert a bare
// Center when it cannot read the runner, potentially allowing an unintended SYNC.
fun NinaNode.usesCenterPolicy(): Boolean =
    SequenceCenterPolicy.FIELD in fields || fields.values.any { it.containsCenterPolicy() }

private fun NinaValue.containsCenterPolicy(): Boolean = when (this) {
    is NinaValue.Obj -> node.usesCenterPolicy()
    is NinaValue.Collection -> values.any { it.containsCenterPolicy() }
    is NinaValue.Array -> values.any { it.containsCenterPolicy() }
    else -> false
}

/** Validate before issuing any device command, including before synthetic trigger actions. */
fun NinaNode.invalidCenterPolicyNode(): NinaNode? {
    fun visit(node: NinaNode, instruction: Boolean): NinaNode? {
        if (sequenceNodeDisabled(node)) return null
        if (node.hasUnreadableTriggerRunner()) return node
        if (SequenceCenterPolicy.FIELD in node.fields && (!instruction || node.centerPolicy() == null)) return node
        for ((key, value) in node.fields) {
            when {
                key == "TriggerRunner" && value is NinaValue.Obj -> {
                    visit(value.node, false)?.let { return it }
                }
                value is NinaValue.Collection && key in listOf("Items", "Triggers", "Conditions", "TriggerRunner") -> {
                    val item = key == "Items" || key == "TriggerRunner"
                    for (entry in value.values) {
                        if (entry is NinaValue.Obj) visit(entry.node, item)?.let { return it }
                        else if (entry.containsCenterPolicy()) return node
                    }
                }
                value.containsCenterPolicy() -> return node
            }
        }
        return null
    }
    return visit(this, false)
}
