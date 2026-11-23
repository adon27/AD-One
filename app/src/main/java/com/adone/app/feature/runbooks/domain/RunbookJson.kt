package com.adone.app.feature.runbooks.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject

/**
 * The runbooks file as JSON text. Reading never throws: text that is not a JSON object gives null (the store
 * then moves the file aside), and every value that is read is brought back into its allowed range.
 */
object RunbookJson {
    const val VERSION = 1

    fun toText(data: RunbooksData): String {
        val books = JSONArray()
        data.runbooks.take(RunbookRules.MAX_RUNBOOKS).forEach { b ->
            val steps = JSONArray()
            b.steps.take(RunbookRules.MAX_STEPS).forEach { s -> steps.put(JSONObject().put("id", s.id).put("text", s.text).put("note", s.note).put("command", s.command)) }
            books.put(
                JSONObject().put("id", b.id).put("title", b.title).put("description", b.description).put("tag", b.tag).put("steps", steps)
                    .put("createdAt", b.createdAt).put("updatedAt", b.updatedAt),
            )
        }
        val runs = JSONArray()
        data.runs.take(RunbookRules.MAX_RUNS).forEach { r ->
            val steps = JSONArray()
            r.steps.take(RunbookRules.MAX_STEPS).forEach { s -> steps.put(JSONObject().put("text", s.text).put("note", s.note).put("command", s.command).put("doneAt", s.doneAt)) }
            runs.put(
                JSONObject().put("id", r.id).put("runbookId", r.runbookId).put("title", r.title).put("steps", steps).put("note", r.note)
                    .put("startedAt", r.startedAt).put("finishedAt", r.finishedAt),
            )
        }
        return JSONObject().put("v", VERSION).put("runbooks", books).put("runs", runs).toString()
    }

    /** Empty text is an empty list; null means the text is damaged. */
    fun fromText(text: String): RunbooksData? {
        if (text.isBlank()) return RunbooksData()
        val root = parse(text) ?: return null
        return try {
            RunbooksData(
                runbooks = list<Runbook>(root.optJSONArray("runbooks"), RunbookRules.MAX_RUNBOOKS, { it.id }) { book(it) },
                runs = list<Run>(root.optJSONArray("runs"), RunbookRules.MAX_RUNS, { it.id }) { run(it) }.sortedByDescending { it.startedAt },
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun parse(text: String): JSONObject? = try {
        if (JsonGuard.tooDeep(text, 20)) null else JSONObject(text)
    } catch (e: Exception) { null } catch (e: StackOverflowError) { null } catch (e: OutOfMemoryError) { null }

    private fun <T> list(a: JSONArray?, max: Int, idOf: (T) -> String, read: (JSONObject) -> T?): List<T> {
        if (a == null) return emptyList()
        val out = ArrayList<T>()
        val ids = HashSet<String>()
        for (i in 0 until a.length()) {
            if (out.size >= max) break
            val item = a.optJSONObject(i)?.let(read) ?: continue
            if (ids.add(idOf(item))) out.add(item)
        }
        return out
    }

    private fun str(o: JSONObject, key: String, max: Int, multiline: Boolean = false): String =
        if (o.isNull(key)) "" else RunbookRules.clean(o.optString(key, ""), max, multiline)

    private fun id(o: JSONObject, key: String = "id"): String =
        (if (o.isNull(key)) "" else o.optString(key, "")).filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(64)

    private fun time(o: JSONObject, key: String): Long = o.optLong(key, 0).coerceAtLeast(0)

    private fun book(o: JSONObject): Runbook? {
        val id = id(o)
        val title = str(o, "title", RunbookRules.MAX_TITLE)
        if (id.isEmpty() || title.isEmpty()) return null
        val steps = list<Step>(o.optJSONArray("steps"), RunbookRules.MAX_STEPS, { it.id }) { s ->
            val sid = id(s)
            val text = str(s, "text", RunbookRules.MAX_STEP)
            if (sid.isEmpty() || text.isEmpty()) null
            else Step(sid, text, str(s, "note", RunbookRules.MAX_NOTE, true), str(s, "command", RunbookRules.MAX_COMMAND, true))
        }
        return Runbook(
            id = id, title = title, description = str(o, "description", RunbookRules.MAX_DESCRIPTION, true), tag = str(o, "tag", RunbookRules.MAX_TAG),
            steps = steps, createdAt = time(o, "createdAt"), updatedAt = time(o, "updatedAt"),
        )
    }

    private fun run(o: JSONObject): Run? {
        val id = id(o)
        if (id.isEmpty()) return null
        val steps = ArrayList<RunStep>()
        val a = o.optJSONArray("steps")
        if (a != null) {
            for (i in 0 until a.length()) {
                if (steps.size >= RunbookRules.MAX_STEPS) break
                val s = a.optJSONObject(i) ?: continue
                val text = str(s, "text", RunbookRules.MAX_STEP)
                if (text.isNotEmpty()) steps.add(RunStep(text, str(s, "note", RunbookRules.MAX_NOTE, true), str(s, "command", RunbookRules.MAX_COMMAND, true), time(s, "doneAt")))
            }
        }
        return Run(
            id = id, runbookId = id(o, "runbookId"), title = str(o, "title", RunbookRules.MAX_TITLE).ifEmpty { "Run" }, steps = steps,
            note = str(o, "note", RunbookRules.MAX_NOTE, true), startedAt = time(o, "startedAt"), finishedAt = time(o, "finishedAt"),
        )
    }
}
