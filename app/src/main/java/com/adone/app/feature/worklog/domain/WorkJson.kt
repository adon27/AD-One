package com.adone.app.feature.worklog.domain

import com.adone.app.core.util.JsonGuard
import com.adone.app.core.util.Money
import org.json.JSONArray
import org.json.JSONObject

/**
 * The work log file as JSON text. Reading never throws: text that is not a JSON object gives null (the store
 * then moves the file aside), and every value that is read is brought back into its allowed range.
 */
object WorkJson {
    const val VERSION = 1

    fun toText(data: WorkData): String {
        val entries = JSONArray()
        data.entries.take(WorkRules.MAX_ENTRIES).forEach { e ->
            entries.put(
                JSONObject().put("id", e.id).put("day", e.day).put("client", e.client).put("task", e.task).put("minutes", e.minutes)
                    .put("billable", e.billable).put("rate", e.rateMinor).put("tags", JSONArray(e.tags)).put("ticket", e.ticket)
                    .put("createdAt", e.createdAt).put("updatedAt", e.updatedAt),
            )
        }
        val root = JSONObject().put("v", VERSION).put("entries", entries)
        data.timer?.let { t ->
            root.put(
                "timer",
                JSONObject().put("startedAt", t.startedAt).put("client", t.client).put("task", t.task).put("billable", t.billable)
                    .put("rate", t.rateMinor).put("tags", JSONArray(t.tags)).put("ticket", t.ticket),
            )
        }
        return root.toString()
    }

    /** Empty text is an empty log; null means the text is damaged. */
    fun fromText(text: String): WorkData? {
        if (text.isBlank()) return WorkData()
        val root = parse(text) ?: return null
        return try {
            val out = ArrayList<WorkEntry>()
            val ids = HashSet<String>()
            val a = root.optJSONArray("entries")
            if (a != null) {
                for (i in 0 until a.length()) {
                    if (out.size >= WorkRules.MAX_ENTRIES) break
                    val e = a.optJSONObject(i)?.let { entry(it) } ?: continue
                    if (ids.add(e.id)) out.add(e)
                }
            }
            WorkData(out, root.optJSONObject("timer")?.let { timer(it) })
        } catch (e: Exception) {
            null
        }
    }

    private fun parse(text: String): JSONObject? = try {
        if (JsonGuard.tooDeep(text, 20)) null else JSONObject(text)
    } catch (e: Exception) { null } catch (e: StackOverflowError) { null } catch (e: OutOfMemoryError) { null }

    private fun str(o: JSONObject, key: String, max: Int): String = if (o.isNull(key)) "" else WorkRules.clean(o.optString(key, ""), max)

    private fun id(o: JSONObject): String = (if (o.isNull("id")) "" else o.optString("id", "")).filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(64)

    private fun tags(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val joined = StringBuilder()
        for (i in 0 until minOf(a.length(), WorkRules.MAX_TAGS * 2)) joined.append(a.optString(i, "").take(200)).append(',')
        return WorkRules.parseTags(joined.toString())
    }

    private fun rate(o: JSONObject): Long = o.optLong("rate", 0).coerceIn(0, Money.MAX_MINOR)

    private fun entry(o: JSONObject): WorkEntry? {
        val id = id(o)
        val day = o.optLong("day", -1)
        if (id.isEmpty() || day !in WorkRules.MIN_DAY..WorkRules.MAX_DAY) return null
        return WorkEntry(
            id = id, day = day, client = str(o, "client", WorkRules.MAX_CLIENT), task = str(o, "task", WorkRules.MAX_TASK),
            minutes = o.optInt("minutes", 1).coerceIn(1, WorkRules.MAX_MINUTES), billable = o.optBoolean("billable", true), rateMinor = rate(o),
            tags = tags(o.optJSONArray("tags")), ticket = str(o, "ticket", WorkRules.MAX_TICKET),
            createdAt = o.optLong("createdAt", 0).coerceAtLeast(0), updatedAt = o.optLong("updatedAt", 0).coerceAtLeast(0),
        )
    }

    private fun timer(o: JSONObject): WorkTimer? {
        val startedAt = o.optLong("startedAt", 0)
        if (startedAt <= 0) return null
        return WorkTimer(
            startedAt = startedAt, client = str(o, "client", WorkRules.MAX_CLIENT), task = str(o, "task", WorkRules.MAX_TASK),
            billable = o.optBoolean("billable", true), rateMinor = rate(o), tags = tags(o.optJSONArray("tags")), ticket = str(o, "ticket", WorkRules.MAX_TICKET),
        )
    }
}
