package com.adone.app.feature.lend.domain

import com.adone.app.core.util.Money

object Direction {
    /** They owe you (you lent, or you paid their share). */
    const val OWED_TO_ME = "OWED_TO_ME"
    /** You owe them. */
    const val I_OWE = "I_OWE"
    val all = listOf(OWED_TO_ME, I_OWE)
    fun label(direction: String): String = if (direction == I_OWE) "I owe them" else "They owe me"
}

/** A part (or all) of an entry paid back. */
data class Settlement(val id: String, val amountMinor: Long, val date: Long, val note: String = "")

/**
 * Money between you and one person. Dates are epoch days, amounts minor units (paise).
 * [personId] is the id of a row of the `people` table when the name was picked from there.
 */
data class LendEntry(
    val id: String,
    val person: String,
    val personId: String? = null,
    val amountMinor: Long,
    val direction: String = Direction.OWED_TO_ME,
    val date: Long,
    val note: String = "",
    val dueDate: Long? = null,
    val settlements: List<Settlement> = emptyList(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    val settledMinor: Long get() = settlements.sumOf { it.amountMinor }.coerceIn(0, amountMinor)
    val outstandingMinor: Long get() = amountMinor - settledMinor
    val isSettled: Boolean get() = outstandingMinor == 0L
}

data class LendData(val entries: List<LendEntry> = emptyList())

/** Everything with one person. [netMinor] above zero: they owe you; below zero: you owe them. */
data class PersonBalance(val key: String, val person: String, val netMinor: Long, val entries: List<LendEntry>) {
    val openCount: Int get() = entries.count { !it.isSettled }
}

data class LendTotals(val owedToYouMinor: Long, val youOweMinor: Long)

object LendMath {
    const val MAX_ENTRIES = 2000
    const val MAX_SETTLEMENTS = 50
    const val MAX_PERSON = 60
    const val MAX_NOTE = 300

    /** Entries belong together when they name the same person: the same `people` row, else the same name ignoring case and spaces. */
    fun personKey(entry: LendEntry): String = personKey(entry.personId, entry.person)

    fun personKey(personId: String?, person: String): String =
        if (!personId.isNullOrEmpty()) "id:$personId" else "name:" + person.trim().lowercase().replace(Regex("\\s+"), " ")

    private fun signed(entry: LendEntry): Long = if (entry.direction == Direction.I_OWE) -entry.outstandingMinor else entry.outstandingMinor

    /** One balance per person: people with open money first (largest amount first), then settled ones by name. */
    fun balances(entries: List<LendEntry>): List<PersonBalance> =
        entries.groupBy { personKey(it) }.map { (key, list) ->
            val newestFirst = list.sortedWith(compareByDescending<LendEntry> { it.date }.thenByDescending { it.createdAt })
            PersonBalance(key, newestFirst.first().person, list.sumOf { signed(it) }, newestFirst)
        }.sortedWith(
            compareBy<PersonBalance> { it.openCount == 0 }.thenByDescending { kotlin.math.abs(it.netMinor) }.thenBy { it.person.lowercase() }
        )

    /** Per-person nets added up: what people owe you on balance, and what you owe on balance. */
    fun totals(balances: List<PersonBalance>): LendTotals = LendTotals(
        owedToYouMinor = balances.filter { it.netMinor > 0 }.sumOf { it.netMinor },
        youOweMinor = balances.filter { it.netMinor < 0 }.sumOf { -it.netMinor },
    )

    /** Why this settlement cannot be recorded, or null when it can. */
    fun settleError(entry: LendEntry, amountMinor: Long?): String? = when {
        amountMinor == null -> "Enter a valid amount, e.g. 1250.50"
        amountMinor <= 0 -> "Amount must be greater than zero"
        entry.isSettled -> "This entry is already settled"
        amountMinor > entry.outstandingMinor -> "That is more than the ${Money.plain(entry.outstandingMinor)} still open"
        // Near the limit only a payment that closes the entry is taken, so the list stays bounded.
        entry.settlements.size >= MAX_SETTLEMENTS - 1 && amountMinor != entry.outstandingMinor ->
            "This entry has many part payments. Settle the remaining ${Money.plain(entry.outstandingMinor)} in one go."
        else -> null
    }

    /** The entry with the settlement added, or null when [settleError] objects. */
    fun settle(entry: LendEntry, settlementId: String, amountMinor: Long, date: Long, note: String, now: Long): LendEntry? {
        if (settleError(entry, amountMinor) != null) return null
        return entry.copy(
            settlements = entry.settlements + Settlement(settlementId, amountMinor, date, note.trim().take(MAX_NOTE)),
            updatedAt = now,
        )
    }

    fun removeSettlement(entry: LendEntry, settlementId: String, now: Long): LendEntry =
        if (entry.settlements.none { it.id == settlementId }) entry
        else entry.copy(settlements = entry.settlements.filter { it.id != settlementId }, updatedAt = now)

    /** Adds or replaces entries. New ones beyond [MAX_ENTRIES] are left out. */
    fun upsert(data: LendData, entries: List<LendEntry>): LendData {
        var list = data.entries
        var changed = false
        for (e in entries) {
            if (list.any { it.id == e.id }) { list = list.map { if (it.id == e.id) e else it }; changed = true }
            else if (list.size < MAX_ENTRIES) { list = list + e; changed = true }
        }
        return if (changed) LendData(list) else data
    }

    fun delete(data: LendData, entryId: String): LendData =
        if (data.entries.none { it.id == entryId }) data else LendData(data.entries.filter { it.id != entryId })

    /** Case-insensitive search over names and notes. */
    fun search(entries: List<LendEntry>, query: String, limit: Int): List<LendEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        return entries.filter { it.person.lowercase().contains(q) || it.note.lowercase().contains(q) }.take(limit)
    }
}

/** Splitting one bill between people. Shares always add up to exactly the total. */
object Split {
    const val MAX_PEOPLE = 30

    /**
     * [total] split into [people] shares that differ by at most one paisa. The first shares carry the extra
     * paise, and the first share is yours, so nobody else is asked for more than their even share.
     * Empty when [people] is not between 1 and [MAX_PEOPLE] or the total is negative.
     */
    fun equal(totalMinor: Long, people: Int): List<Long> {
        if (people !in 1..MAX_PEOPLE || totalMinor < 0) return emptyList()
        val base = totalMinor / people
        val extra = (totalMinor % people).toInt()
        return List(people) { i -> if (i < extra) base + 1 else base }
    }

    /**
     * Your own share when the others pay [others]: the total less what they pay.
     * Null when an amount is negative or the others together would pay more than the total.
     */
    fun yourShare(totalMinor: Long, others: List<Long>): Long? {
        if (totalMinor < 0 || others.any { it < 0 || it > totalMinor }) return null
        var rest = totalMinor
        for (o in others) { rest -= o; if (rest < 0) return null }
        return rest
    }

    /** Names typed with commas or one per line: trimmed, without blanks or repeats (ignoring case), at most [MAX_PEOPLE] - 1. */
    fun names(text: String): List<String> {
        val out = ArrayList<String>()
        for (raw in text.split(',', '\n', ';')) {
            val n = raw.trim().replace(Regex("\\s+"), " ").take(LendMath.MAX_PERSON)
            if (n.isNotEmpty() && out.none { it.equals(n, ignoreCase = true) }) out.add(n)
            if (out.size >= MAX_PEOPLE - 1) break
        }
        return out
    }
}

object LendText {
    /**
     * The message for the share sheet. [netMinor] above zero asks for the money; below zero says what you owe.
     * [lines] are the open entries, already limited by the caller.
     */
    fun reminder(person: String, netMinor: Long, symbol: String, lines: List<String>): String {
        val amount = Money.format(kotlin.math.abs(netMinor), symbol)
        val first = person.trim().substringBefore(' ').ifEmpty { "there" }
        val sb = StringBuilder()
        if (netMinor >= 0) sb.append("Hi $first, a gentle reminder that $amount is pending from your side.")
        else sb.append("Hi $first, a note that I owe you $amount. I will settle it soon.")
        if (lines.isNotEmpty()) {
            sb.append("\n")
            lines.take(10).forEach { sb.append("\n• ").append(it) }
        }
        if (netMinor >= 0) sb.append("\n\nPlease pay when you can. Thank you!")
        return sb.toString()
    }
}
