package com.indigo.mobileobservatory.sequence

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.*

/** A local editing session. Only an explicit apply replaces the executable Host plan. */
internal class SequenceEditorDocument(initial: String, revision: Int) {
    var root by mutableStateOf(parseEditorNode(initial).also {
        require(it.className == "SequenceRootContainer")
    })
        private set
    var base by mutableStateOf(revision)
        private set
    var generation by mutableStateOf(0)
        private set
    var locked by mutableStateOf(false)
    private val history = SequenceHistory()
    private var original by mutableStateOf(root.editorJson())
    var json by mutableStateOf(original)
        private set
    val canUndo get() = history.canUndo
    val canRedo get() = history.canRedo
    val dirty get() = json != original

    fun edit(block: (NinaNode) -> Boolean) {
        if (locked) return
        if (block(root)) {
            root.syncMosaicPreparations()
            val next = root.editorJson()
            if (next != json) {
                history.record(json)
                json = next
                generation++
            }
        }
    }

    fun undo() {
        if (!locked) history.undo(json)?.let(::restore)
    }

    fun redo() {
        if (!locked) history.redo(json)?.let(::restore)
    }

    private fun restore(next: String) {
        // A local edit can exceed the wire limit. Keep undo and redo available so
        // the user can reduce it again before applying anything to the Host.
        root = decodeEditorNode(next)
        json = next
        generation++
    }

    fun insert(parent: String, kind: String, snippet: String): Boolean {
        val incoming = runCatching { parseEditorNode(snippet) }.getOrNull() ?: return false
        if (sequenceStructural(incoming) || kind !in setOf("target", "set")) return false
        if (kind == "target" && incoming.className != "DeepSkyObjectContainer") return false
        val before = generation
        edit { insertSequenceSnippet(it, parent, incoming, if (kind == "target") "Items" else null) }
        return before != generation
    }

    fun addTarget(sky: SequenceSkyTarget) {
        edit { root ->
            val area = root.childItems().firstOrNull { it.className == "TargetAreaContainer" }
                ?: return@edit false
            if (!addSequenceNode(root, area.id ?: return@edit false, "DeepSkyObjectContainer")) return@edit false
            val targetId = area.childItems().last().id ?: return@edit false
            applyDsoSkyTarget(root, targetId, sky.name, sky.raHours, sky.decDeg, sky.positionAngleDeg)
        }
    }

    /** Template writes advance Host generation too, but do not apply the local tree. */
    fun acknowledge(expected: Int, revision: Int, applied: String? = null) {
        if (base != expected || revision <= expected) return
        base = revision
        if (applied != null) original = applied
    }
}

// The Host uses org.json for Android file I/O. The wire codec preserves NINA metadata,
// references, unknown extension nodes and non-executed fields across Web edits.
internal const val SEQUENCE_WIRE_CHAR_LIMIT = 400_000

internal fun parseEditorNode(json: String): NinaNode {
    require(json.length <= SEQUENCE_WIRE_CHAR_LIMIT)
    return decodeEditorNode(json)
}

private fun decodeEditorNode(json: String): NinaNode {
    val value = Json.parseToJsonElement(json).asNinaValue(0)
    val root = (value as NinaValue.Obj).node
    require(root.type.isNotBlank())
    return root
}

private fun JsonElement.asNinaValue(depth: Int): NinaValue {
    require(depth < 128)
    return when (this) {
        JsonNull -> NinaValue.Null
        is JsonArray -> NinaValue.Array(map { it.asNinaValue(depth + 1) })
        is JsonPrimitive -> when {
            isString -> NinaValue.Text(content)
            booleanOrNull != null -> NinaValue.Bool(boolean)
            else -> NinaValue.Num(double.also { require(it.isFinite()) }, double % 1.0 == 0.0)
        }
        is JsonObject -> {
            require(SequenceCenterPolicy.FIELD !in this || ("\$ref" !in this && "\$values" !in this)) {
                "sequence_center_invalid"
            }
            val type = get("\$type")?.jsonPrimitive?.contentOrNull.orEmpty()
            val id = get("\$id")?.jsonPrimitive?.contentOrNull
            when {
                "\$ref" in this -> NinaValue.Ref(getValue("\$ref").jsonPrimitive.content)
                "\$values" in this -> NinaValue.Collection(type, id,
                    getValue("\$values").jsonArray.map { it.asNinaValue(depth + 1) })
                else -> {
                    val node = NinaNode(type, id)
                    for ((key, field) in this) {
                        if (key != "\$type" && key != "\$id") node.fields[key] = field.asNinaValue(depth + 1)
                    }
                    NinaValue.Obj(node.decodeCenterType())
                }
            }
        }
    }
}

internal fun NinaNode.editorJson(): String = NinaValue.Obj(this).wireValue().toString()

private fun NinaValue.wireValue(): JsonElement = when (this) {
    NinaValue.Null -> JsonNull
    is NinaValue.Bool -> JsonPrimitive(value)
    is NinaValue.Text -> JsonPrimitive(value)
    is NinaValue.Num -> if (integral) JsonPrimitive(value.toLong()) else JsonPrimitive(value)
    is NinaValue.Ref -> buildJsonObject { put("\$ref", id) }
    is NinaValue.Array -> JsonArray(values.map { it.wireValue() })
    is NinaValue.Obj -> buildJsonObject {
        node.id?.let { put("\$id", it) }
        if (node.type.isNotEmpty()) put("\$type", node.persistedType())
        node.fields.forEach { (key, field) -> put(key, field.wireValue()) }
    }
    is NinaValue.Collection -> buildJsonObject {
        id?.let { put("\$id", it) }
        if (type.isNotEmpty()) put("\$type", type)
        put("\$values", JsonArray(values.map { it.wireValue() }))
    }
}
