package com.adone.app.feature.lend.domain

import com.adone.app.core.util.JsonSafe
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import org.json.JSONArray
import org.json.JSONObject

/** The lend file as JSON text. Decoding never throws and brings every value back into its allowed range. */
object LendJson {
    const val VERSION = 1

    fun encode(data: LendData): String {
        val entries = JSONArray()
        data.entries.take(LendMath.MAX_ENTRIES).forEach { e ->
            val settlements = JSONArray()
            e.settlements.forEach { s ->
                settlements.put(JSONObject().put("id", s.id).put("amount", s.amountMinor).put("date", s.date).put("note", s.note))
            }
            val o = JSONObject().put("id", e.id).put("person", e.person).put("amount", e.amountMinor).put("direction", e.direction)
                .put("date", e.date).put("note", e.note).put("settlements", settlements)
                .put("createdAt", e.createdAt).put("updatedAt", e.updatedAt)
            if (e.personId != null) o.put("personId", e.personId)
            if (e.dueDate != null) o.put("dueDate", e.dueDate)
            entries.put(o)
        }
        return JSONObject().put("v", VERSION).put("entries", entries).toString()
    }

    /** Null when the text is not a lend file (or was written by a newer version of the app). */
    fun decode(text: String): LendData? {
        val o = JsonSafe.obj(text) ?: return null
        if (o.optInt("v", 0) !in 1..VERSION) return null
        val out = ArrayList<LendEntry>()
        val seen = HashSet<String>()
        val a = o.optJSONArray("entries")
        if (a != null) for (i in 0 until a.length()) {
            if (out.size >= LendMath.MAX_ENTRIES) break
            val e = a.optJSONObject(i)?.let { entryFrom(it) } ?: continue
            if (seen.add(e.id)) out.add(e)
        }
        return LendData(out)
    }

    private fun entryFrom(o: JSONObject): LendEntry? {
        val id = JsonSafe.id(o.optString("id", "")) ?: return null
        val person = JsonSafe.line(o, "person", LendMath.MAX_PERSON).ifEmpty { return null }
        val amount = JsonSafe.amount(o, "amount")
        if (amount <= 0) return null
        val date = JsonSafe.day(o, "date") ?: return null
        val settlements = ArrayList<Settlement>()
        val seen = HashSet<String>()
        var left = amount
        val a = o.optJSONArray("settlements")
        if (a != null) for (i in 0 until a.length()) {
            if (settlements.size >= LendMath.MAX_SETTLEMENTS) break
            val s = a.optJSONObject(i) ?: continue
            val sid = JsonSafe.id(s.optString("id", "")) ?: continue
            val paid = JsonSafe.amount(s, "amount")
            val on = JsonSafe.day(s, "date") ?: continue
            // A part payment larger than what is still open is not one this app recorded.
            if (paid <= 0 || paid > left || !seen.add(sid)) continue
            left -= paid
            settlements.add(Settlement(sid, paid, on, JsonSafe.line(s, "note", LendMath.MAX_NOTE)))
        }
        return LendEntry(
            id = id, person = person, personId = JsonSafe.id(if (o.isNull("personId")) null else o.optString("personId", "")),
            amountMinor = amount,
            direction = o.optString("direction", Direction.OWED_TO_ME).takeIf { it in Direction.all } ?: Direction.OWED_TO_ME,
            date = date, note = JsonSafe.text(o, "note", LendMath.MAX_NOTE), dueDate = JsonSafe.day(o, "dueDate"),
            settlements = settlements,
            createdAt = o.optLong("createdAt", 0).coerceAtLeast(0), updatedAt = o.optLong("updatedAt", 0).coerceAtLeast(0),
        )
    }
}

/** What the entry form holds, as typed. */
data class LendInput(
    val person: String = "",
    val personId: String? = null,
    val amount: String = "",
    val direction: String = Direction.OWED_TO_ME,
    val date: Long? = null,
    val note: String = "",
    val dueDate: Long? = null,
)

data class LendFormErrors(
    val person: String? = null, val amount: String? = null, val date: String? = null,
    val dueDate: String? = null, val general: String? = null,
) {
    val ok get() = person == null && amount == null && date == null && dueDate == null && general == null
}

object LendForm {
    fun validate(input: LendInput, existing: LendEntry?): LendFormErrors {
        val amount = Money.parse(input.amount)
        return LendFormErrors(
            person = Validate.name(input.person, "Name", max = LendMath.MAX_PERSON),
            amount = Validate.amount(input.amount)
                ?: if (existing != null && amount != null && amount < existing.settledMinor)
                    "Already ${Money.plain(existing.settledMinor)} was paid back; the amount cannot be less"
                else null,
            date = when {
                input.date == null -> "Pick the date"
                !JsonSafe.validDay(input.date) -> "Pick a date between 1970 and 2200"
                else -> null
            },
            dueDate = when {
                input.dueDate == null -> null
                !JsonSafe.validDay(input.dueDate) -> "Pick a date between 1970 and 2200"
                input.date != null && input.dueDate < input.date -> "The due date cannot be before the date"
                else -> null
            },
        )
    }

    /** The entry the form describes, or null when the input is not valid. [existing] keeps its id and part payments. */
    fun build(input: LendInput, existing: LendEntry?, newId: String, now: Long): LendEntry? {
        if (!validate(input, existing).ok) return null
        val amount = Money.parse(input.amount) ?: return null
        val person = input.person.trim().replace(Regex("\\s+"), " ").take(LendMath.MAX_PERSON)
        return LendEntry(
            id = existing?.id ?: newId, person = person, personId = JsonSafe.id(input.personId),
            amountMinor = amount, direction = input.direction.takeIf { it in Direction.all } ?: Direction.OWED_TO_ME,
            date = input.date ?: return null, note = input.note.trim().take(LendMath.MAX_NOTE), dueDate = input.dueDate,
            settlements = existing?.settlements.orEmpty(), createdAt = existing?.createdAt ?: now, updatedAt = now,
        )
    }
}

/** What the split calculator holds, as typed. */
data class SplitInput(
    val total: String = "",
    val what: String = "",
    val names: String = "",
    val custom: Boolean = false,
    /** Custom mode: amount typed for each name of [Split.names], by lower-case name. */
    val shares: Map<String, String> = emptyMap(),
    val date: Long? = null,
)

/** [others] pairs each name with what that person owes you; [yourShareMinor] is what is left for you. */
data class SplitResult(val others: List<Pair<String, Long>>, val yourShareMinor: Long, val error: String? = null)

object SplitForm {
    /** Works the split out. With an [SplitResult.error] nothing may be created. */
    fun compute(input: SplitInput): SplitResult {
        val names = Split.names(input.names)
        fun fail(message: String) = SplitResult(emptyList(), 0, message)
        Validate.amount(input.total, "Total")?.let { return fail(it) }
        val total = Money.parse(input.total) ?: return fail("Enter a valid total")
        if (names.isEmpty()) return fail("Add at least one other person")
        if (!JsonSafe.validDay(input.date)) return fail("Pick the date")
        if (!input.custom) {
            val shares = Split.equal(total, names.size + 1)
            if (shares.size != names.size + 1) return fail("Too many people")
            // shares[0] is yours and carries any extra paise.
            val others = names.mapIndexed { i, n -> n to shares[i + 1] }
            if (others.any { it.second <= 0 }) return fail("The total is too small to split between ${names.size + 1} people")
            return SplitResult(others, shares[0])
        }
        val others = ArrayList<Pair<String, Long>>()
        for (n in names) {
            val typed = input.shares[n.lowercase()].orEmpty()
            if (typed.isBlank()) return fail("Enter the share of $n")
            val minor = Money.parse(typed) ?: return fail("The share of $n is not a valid amount")
            others.add(n to minor)
        }
        val mine = Split.yourShare(total, others.map { it.second })
            ?: return fail("The shares add up to more than the total")
        return SplitResult(others.filter { it.second > 0 }, mine, if (others.all { it.second == 0L }) "Nobody else has a share" else null)
    }

    /** One "they owe me" entry per other person. Empty when the split has an error. */
    fun entries(input: SplitInput, ids: () -> String, now: Long): List<LendEntry> {
        val result = compute(input)
        val date = input.date
        if (result.error != null || date == null) return emptyList()
        val what = input.what.trim().take(LendMath.MAX_NOTE - 20)
        return result.others.map { (name, share) ->
            LendEntry(
                id = ids(), person = name, amountMinor = share, direction = Direction.OWED_TO_ME, date = date,
                note = if (what.isEmpty()) "Split bill" else "Split: $what", createdAt = now, updatedAt = now,
            )
        }
    }
}
