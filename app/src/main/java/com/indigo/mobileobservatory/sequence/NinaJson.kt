package com.indigo.mobileobservatory.sequence

import org.json.JSONArray
import org.json.JSONObject

fun parseNinaSequence(json: String): NinaNode {
    val root = parseAny(JSONObject(json))
    val node = (root as? NinaValue.Obj)?.node
        ?: throw IllegalArgumentException("Sequence root is not a JSON object")
    if (node.type.isEmpty()) throw IllegalArgumentException("Sequence root is missing ${'$'}type")
    return node
}

fun NinaNode.toJson(indent: Int = 2): String = writeNode(this).toString(indent)

private fun parseAny(value: Any?): NinaValue = when (value) {
    null, JSONObject.NULL -> NinaValue.Null
    is Boolean -> NinaValue.Bool(value)
    is Int -> NinaValue.Num(value.toDouble(), integral = true)
    is Long -> NinaValue.Num(value.toDouble(), integral = true)
    is Float -> parseFloating(value.toDouble())
    is Double -> parseFloating(value)
    is java.math.BigInteger -> NinaValue.Num(value.toDouble(), integral = true)
    is java.math.BigDecimal -> parseFloating(value.toDouble())
    is String -> NinaValue.Text(value)
    is JSONArray -> NinaValue.Array((0 until value.length()).map { parseAny(value.get(it)) })
    is JSONObject -> parseObject(value)
    else -> NinaValue.Text(value.toString())
}

private fun parseFloating(value: Double): NinaValue.Num =
    NinaValue.Num(value, integral = value % 1.0 == 0.0 && !value.isNaN() && !value.isInfinite())

private fun parseObject(obj: JSONObject): NinaValue {
    require(!obj.has(SequenceCenterPolicy.FIELD) || (!obj.has("\$ref") && !obj.has("\$values"))) {
        "sequence_center_invalid"
    }
    if (obj.has("\$ref")) return NinaValue.Ref(obj.getString("\$ref"))
    if (obj.has("\$values")) {
        val values = obj.getJSONArray("\$values")
        return NinaValue.Collection(
            type = obj.optString("\$type", ""),
            id = obj.optString("\$id", "").ifEmpty { null },
            values = (0 until values.length()).map { parseAny(values.get(it)) }
        )
    }
    val fields = LinkedHashMap<String, NinaValue>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (key == "\$id" || key == "\$type") continue
        fields[key] = parseAny(obj.get(key))
    }
    return NinaValue.Obj(
        NinaNode(
            type = obj.optString("\$type", ""),
            id = obj.optString("\$id", "").ifEmpty { null },
            fields = fields
        ).decodeCenterType()
    )
}

internal fun NinaNode.runtimeJson(): JSONObject = writeNode(this, persist = false)

private fun writeNode(node: NinaNode, persist: Boolean = true): JSONObject {
    val obj = JSONObject()
    if (node.id != null) obj.put("\$id", node.id)
    if (node.type.isNotEmpty()) obj.put("\$type", if (persist) node.persistedType() else node.type)
    for ((key, value) in node.fields) {
        obj.put(key, writeValue(value, persist))
    }
    return obj
}

private fun writeValue(value: NinaValue, persist: Boolean): Any = when (value) {
    NinaValue.Null -> JSONObject.NULL
    is NinaValue.Bool -> value.value
    is NinaValue.Num -> if (value.integral) value.value.toLong() else value.value
    is NinaValue.Text -> value.value
    is NinaValue.Ref -> JSONObject().put("\$ref", value.id)
    is NinaValue.Obj -> writeNode(value.node, persist)
    is NinaValue.Array -> JSONArray().apply { value.values.forEach { put(writeValue(it, persist)) } }
    is NinaValue.Collection -> JSONObject().apply {
        if (value.id != null) put("\$id", value.id)
        if (value.type.isNotEmpty()) put("\$type", value.type)
        put("\$values", JSONArray().apply { value.values.forEach { put(writeValue(it, persist)) } })
    }
}
