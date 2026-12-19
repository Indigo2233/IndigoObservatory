package com.indigo.mobileobservatory.sequence

/**
 * One NINA sequence object. [type] is the raw `$type` string.
 * [fields] keeps every other property, including ones this app does not execute.
 */
class NinaNode(
    val type: String,
    val id: String?,
    val fields: LinkedHashMap<String, NinaValue> = LinkedHashMap()
) {
    val className: String get() = classNameOf(type)
}

sealed class NinaValue {
    data object Null : NinaValue()
    data class Bool(val value: Boolean) : NinaValue()
    data class Num(val value: Double, val integral: Boolean) : NinaValue()
    data class Text(val value: String) : NinaValue()
    data class Ref(val id: String) : NinaValue()
    data class Obj(val node: NinaNode) : NinaValue()
    data class Collection(val type: String, val id: String?, val values: List<NinaValue>) : NinaValue()
    data class Array(val values: List<NinaValue>) : NinaValue()
}

fun classNameOf(type: String): String {
    val fullName = type.substringBefore(',').trim()
    return fullName.substringAfterLast('.')
}

fun NinaNode.collectionNodes(field: String): List<NinaNode> {
    val collection = fields[field] as? NinaValue.Collection ?: return emptyList()
    return collection.values.mapNotNull { value ->
        when (value) {
            is NinaValue.Obj -> value.node
            else -> null
        }
    }
}

fun NinaNode.childItems(): List<NinaNode> = collectionNodes("Items")

fun NinaNode.intField(name: String): Int? = when (val value = fields[name]) {
    is NinaValue.Num -> value.value.toInt()
    is NinaValue.Text -> value.value.toIntOrNull()
    else -> null
}

fun NinaNode.doubleField(name: String): Double? = when (val value = fields[name]) {
    is NinaValue.Num -> value.value
    is NinaValue.Text -> value.value.toDoubleOrNull()
    else -> null
}

fun NinaNode.textField(name: String): String? = (fields[name] as? NinaValue.Text)?.value

const val NINA_EXPRESSION_TYPE = "NINA.Sequencer.Logic.Expression, NINA.Sequencer"

fun expressionDefinition(node: NinaNode, name: String): String? {
    val fromExpr = (node.fields["${name}Expression"] as? NinaValue.Obj)?.node?.textField("Definition")
    if (!fromExpr.isNullOrBlank()) return fromExpr
    val fromDefinition = node.textField("${name}Definition")
    if (!fromDefinition.isNullOrBlank()) return fromDefinition
    return when (val value = node.fields[name]) {
        is NinaValue.Num -> if (value.integral) value.value.toLong().toString() else value.value.toString()
        is NinaValue.Text -> value.value
        else -> null
    }
}

fun expressionNumber(node: NinaNode, name: String): Double? =
    expressionDefinition(node, name)?.toDoubleOrNull() ?: node.doubleField(name)

fun expressionIsUnsupported(node: NinaNode, name: String): Boolean {
    val definition = expressionDefinition(node, name) ?: return false
    if (definition.isBlank()) return false
    return definition.toDoubleOrNull() == null
}

fun putExpression(fields: LinkedHashMap<String, NinaValue>, name: String, value: Double, id: String? = null) {
    val integral = value % 1.0 == 0.0 && !value.isNaN() && !value.isInfinite()
    val definition = if (integral) value.toLong().toString() else value.toString()
    putExpression(fields, name, definition, NinaValue.Num(value, integral), id)
}

fun putExpression(
    fields: LinkedHashMap<String, NinaValue>,
    name: String,
    definition: String,
    snapshot: NinaValue? = null,
    id: String? = null
) {
    fields["${name}Expression"] = NinaValue.Obj(
        NinaNode(
            type = NINA_EXPRESSION_TYPE,
            id = id,
            fields = linkedMapOf("Definition" to NinaValue.Text(definition))
        )
    )
    val number = definition.toDoubleOrNull()?.takeIf { it.isFinite() }
    fields[name] = snapshot ?: if (number != null) {
        NinaValue.Num(number, integral = number % 1.0 == 0.0 && !number.isNaN() && !number.isInfinite())
    } else {
        NinaValue.Text(definition)
    }
    fields["${name}Definition"] = NinaValue.Text(definition)
}
