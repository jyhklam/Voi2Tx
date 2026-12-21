package com.jyhklam.voi2tx.ai

import com.jyhklam.voi2tx.domain.MapBranch
import com.jyhklam.voi2tx.domain.MeetingSummary
import com.jyhklam.voi2tx.domain.SectionKind
import com.jyhklam.voi2tx.domain.SummaryItem
import org.json.JSONArray
import org.json.JSONObject

/** Stores a [MeetingSummary] as JSON. Unknown keys and section names are ignored, so older apps can read newer rows. */
object SummaryCodec {
    fun encode(s: MeetingSummary): String = toJson(s).toString()

    fun toJson(s: MeetingSummary): JSONObject = JSONObject()
        .put("overview", s.overview)
        .put("sections", JSONObject().apply { s.sections.forEach { (k, items) -> put(k.name, JSONArray(items.map { item(it) })) } })
        .put("map", JSONArray(s.map.map { JSONObject().put("topic", it.topic).put("leaves", JSONArray(it.leaves)) }))
        .put("skippedParts", JSONArray(s.skippedParts))

    fun decode(json: String): MeetingSummary = fromJson(JSONObject(json))

    fun fromJson(j: JSONObject): MeetingSummary {
        val sections = linkedMapOf<SectionKind, List<SummaryItem>>()
        j.optJSONObject("sections")?.let { o ->
            o.keys().forEach { key ->
                val kind = runCatching { SectionKind.valueOf(key) }.getOrNull() ?: return@forEach
                val a = o.getJSONArray(key)
                sections[kind] = List(a.length()) { item(a.getJSONObject(it)) }
            }
        }
        val map = j.optJSONArray("map")?.let { a ->
            List(a.length()) { i ->
                val b = a.getJSONObject(i)
                val leaves = b.getJSONArray("leaves")
                MapBranch(b.getString("topic"), List(leaves.length()) { leaves.getString(it) })
            }
        }.orEmpty()
        val skipped = j.optJSONArray("skippedParts")?.let { a -> List(a.length()) { a.getInt(it) } }.orEmpty()
        return MeetingSummary(j.optString("overview"), sections, map, skipped)
    }

    /** Everything a person might search a summary for. */
    fun searchText(s: MeetingSummary): String = buildList {
        if (s.overview.isNotBlank()) add(s.overview)
        s.sections.values.flatten().forEach { i -> add((listOfNotNull(i.text, i.detail, i.owner) + i.agreedBy).joinToString(" ")) }
        s.map.forEach { b -> add((listOf(b.topic) + b.leaves).joinToString(" ")) }
    }.joinToString("\n")

    private fun item(i: SummaryItem): JSONObject = JSONObject().put("text", i.text).apply {
        i.detail?.let { put("detail", it) }
        i.owner?.let { put("owner", it) }
        i.due?.let { put("due", it) }
        i.fromMillis?.let { put("from", it) }
        i.toMillis?.let { put("to", it) }
        i.taskId?.let { put("taskId", it) }
        if (i.agreedBy.isNotEmpty()) put("agreedBy", JSONArray(i.agreedBy))
    }

    private fun item(o: JSONObject) = SummaryItem(
        text = o.getString("text"),
        detail = o.str("detail"), owner = o.str("owner"), due = o.str("due"),
        fromMillis = if (o.has("from")) o.getLong("from") else null,
        toMillis = if (o.has("to")) o.getLong("to") else null,
        taskId = o.str("taskId"),
        agreedBy = o.optJSONArray("agreedBy")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
    )

    private fun JSONObject.str(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
}
