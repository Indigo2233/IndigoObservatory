package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray.strings() = List(length()) { getString(it) }

/** A single actionable example. Never forward a file name, path or exception. */
internal fun StarReviewMember.draftIssue(reason: String): JSONObject =
    JSONObject().put("id", id).put("number", number).put("reason", reason)

/** Keep native ordering, compatibility, counts and totals while paging. The common UI
 * never loads whole-night metadata or runs a second scientific selector. */
internal class StarReviewIndex(val members: List<StarReviewMember>) {
    private val rows = JSONArray(members.map { it.row })
    val byId = members.associateBy { it.id }
    private val groups = members.associate { it.row.getString("group") to it.groupName }
    var revision = 1L
        private set
    private var cached: Pair<String, JSONObject>? = null
    // Keep the existing order while the viewer steps through a sorted or
    // filtered list. The first ordinary read recomputes the selector once.
    private var viewingRevision: Long? = null

    init { require(members.isNotEmpty() && byId.size == members.size) }

    fun changed(fromInspection: Boolean = false) {
        if (fromInspection && cached != null) {
            if (viewingRevision == null) viewingRevision = revision
        } else {
            cached = null
            viewingRevision = null
        }
        revision++
    }

    fun select(query: JSONObject): JSONObject {
        if (viewingRevision != null) {
            viewingRevision = null
            cached = null
        }
        val cacheKey = query.toString()
        cached?.takeIf { it.first == cacheKey }?.let { return it.second }
        val input = JSONObject().put("frames", rows).put("filters", query.opt("filters"))
            .put("sort", query.opt("sort")).put("keptOnly", query.opt("keptOnly"))
            .put("descending", query.opt("descending"))
        val result = callObservatoryDomain("starQuality.review", input) as JSONObject
        cached = cacheKey to result
        return result
    }

    fun page(query: JSONObject, offset: Int, anchor: String? = null, viewing: Long? = null): JSONObject {
        require(offset >= 0 && (anchor == null || viewing == null))
        val retained = cached?.takeIf { viewing != null && viewing == viewingRevision && it.first == query.toString() }
        val selected = retained?.second ?: select(query)
        val ids = selected.getJSONArray("ids")
        val incompatible = selected.getJSONArray("incompatible").strings().toSet()
        val options = JSONObject(selected.getJSONObject("options").toString())
        val groupIds = options.getJSONArray("group").strings()
        val counts = groupIds.groupingBy { groups[it] }.eachCount()
        val labels = JSONArray()
        groupIds.forEachIndexed { index, id ->
            val name = groups[id].orEmpty()
            val caption = if (counts[name] == 1) name else name + " #" + (index + 1)
            labels.put(JSONObject().put("id", id).put("label", caption))
        }
        options.put("group", labels)
        val frames = JSONArray()
        // A newly measured row may have moved to a different page, or left
        // the "unmeasured" filter. Resolve its ID in the existing host order.
        val start = if (anchor == null) offset.coerceAtMost(ids.length()) else {
            val position = (0 until ids.length()).firstOrNull { ids.getString(it) == anchor }
                ?: minOf(offset, (ids.length() - 1).coerceAtLeast(0))
            position / 96 * 96
        }
        for (pos in start until minOf(start + 96, ids.length())) {
            val id = ids.getString(pos)
            frames.put(byId.getValue(id).present(id in incompatible))
        }
        val kept = selected.getJSONArray("keptIds").strings()
        val blocked = kept.firstNotNullOfOrNull { id ->
            val member = byId.getValue(id)
            when {
                !member.available -> member.draftIssue("missing")
                !member.light -> member.draftIssue("not_light")
                else -> null
            }
        }
        val canSubmit = selected.getBoolean("canSubmit") && blocked == null
        return JSONObject().put("frames", frames).put("revision", if (retained == null) revision else viewing)
            .put("options", options).put("offset", start.takeIf { anchor != null })
            .put("total", ids.length()).put("canSubmit", canSubmit)
            .put("mixedGroups", selected.getBoolean("mixedGroups"))
            .put("issue", blocked.takeUnless { selected.getBoolean("mixedGroups") })
            .put("kept", selected.getInt("kept")).put("excluded", selected.getInt("excluded"))
            .put("seconds", selected.getDouble("seconds")).put("unmeasured", selected.getInt("unmeasured"))
    }
}
