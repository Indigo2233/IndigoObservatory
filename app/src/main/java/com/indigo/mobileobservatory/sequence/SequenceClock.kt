package com.indigo.mobileobservatory.sequence

fun nextClockTimeMillis(
    node: NinaNode,
    nowMillis: Long,
    latitudeDeg: Double? = null,
    longitudeDeg: Double? = null,
    raHours: Double? = null
): Long? {
    val provider = sequenceTimeProviderId(node)
    val offset = node.intField("MinutesOffset") ?: 0
    if (provider != "TimeProvider") {
        return SequenceEphemeris.nextProviderMillis(
            provider,
            nowMillis,
            offset,
            latitudeDeg,
            longitudeDeg,
            raHours
        )
    }
    val hours = (node.intField("Hours") ?: 0).coerceIn(0, 23)
    val minutes = (node.intField("Minutes") ?: 0).coerceIn(0, 59)
    val seconds = (node.intField("Seconds") ?: 0).coerceIn(0, 59)
    val zone = java.time.ZoneId.systemDefault()
    val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
    var target = now.withHour(hours).withMinute(minutes).withSecond(seconds).withNano(0)
        .plusMinutes(offset.toLong())
    if (!target.toInstant().isAfter(java.time.Instant.ofEpochMilli(nowMillis))) {
        target = target.plusDays(1)
    }
    return target.toInstant().toEpochMilli()
}

fun insertSequenceSnippet(root: NinaNode, parentId: String, json: String, field: String? = null): Boolean =
    insertSequenceSnippet(root, parentId, parseNinaSequence(json), field)
