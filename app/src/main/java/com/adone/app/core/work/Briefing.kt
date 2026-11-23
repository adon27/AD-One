package com.adone.app.core.work

import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.Hub
import com.adone.app.core.hub.HubItem
import com.adone.app.core.reminders.Recur
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.safelyOrNull
import kotlinx.coroutines.flow.first
import java.time.YearMonth

/** One line of the day: what it is, a short note under it, and the screen that shows it. */
data class BriefingRow(
    val title: String,
    val detail: String,
    val route: String,
    /** Late: overdue, expired. Shown in the warning colour. */
    val urgent: Boolean = false,
    /** Only for habits: already done today. */
    val done: Boolean = false,
)

/** Everything the "Today" screen and the morning notification show, gathered once from what is on the phone. */
data class BriefingData(
    /** Epoch day the data was gathered for. */
    val today: Long,
    val currency: String = "₹",
    val events: List<BriefingRow> = emptyList(),
    val tasksOverdue: List<BriefingRow> = emptyList(),
    val tasksToday: List<BriefingRow> = emptyList(),
    val habits: List<BriefingRow> = emptyList(),
    /** Bills and other dated things (not expiries) that are late. */
    val overdue: List<BriefingRow> = emptyList(),
    /** Bills and other dated things due today or in the next [Briefing.DUE_DAYS] days. */
    val dueSoon: List<BriefingRow> = emptyList(),
    /** Documents and other things that have expired or expire within [Briefing.EXPIRY_DAYS] days. */
    val expiring: List<BriefingRow> = emptyList(),
    val monthSpendMinor: Long = 0,
    val chores: Int = 0,
    val flashcards: Int = 0,
    /** Weather, headlines and other lines from the tools, most important first. */
    val lines: List<BriefingRow> = emptyList(),
) {
    val isEmpty: Boolean get() = Briefing.sections(this).isEmpty()
}

/** A titled group of rows on the "Today" screen. [route] opens the place where all of them can be seen, when there is one. */
data class DaySection(val key: String, val title: String, val rows: List<BriefingRow>, val route: String? = null)

/**
 * The morning briefing. [load] reads the database and the hub; everything else is plain arithmetic and
 * wording on what was loaded, so it can be tested without a phone.
 */
object Briefing {
    const val ROUTE = "briefing"
    const val DUE_DAYS = 7
    const val EXPIRY_DAYS = 30
    /** A vehicle paper that ran out longer ago than this is no longer news. */
    const val EXPIRED_LOOKBACK_DAYS = 60
    const val MAX_ROWS = 200
    const val MAX_LINES = 12
    const val NOTIFICATION_LINES = 7
    const val NOTHING = "Nothing is due today."
    private const val MAX_TITLE = 120
    private const val MAX_DETAIL = 160
    private const val MAX_NOTIFICATION_LINE = 110

    // ── wording ──

    /** One tidy line: no line breaks or control characters, never longer than [max]. */
    fun oneLine(text: String?, max: Int): String {
        if (text.isNullOrEmpty() || max <= 0) return ""
        val out = StringBuilder(minOf(text.length, max + 1))
        var space = false
        for (ch in text) {
            if (ch.isWhitespace() || ch.isISOControl()) { space = true; continue }
            if (space && out.isNotEmpty()) out.append(' ')
            space = false
            out.append(ch)
            if (out.length > max) break
        }
        return if (out.length <= max) out.toString() else out.substring(0, (max - 1).coerceAtLeast(0)).trimEnd() + "…"
    }

    /** "1 task", "2 tasks", "0 tasks". */
    fun count(n: Int, noun: String): String = if (n == 1) "1 $noun" else "$n ${noun}s"

    /** "today", "tomorrow", "in 5 days", "3 days ago", or "on 4 Jan 2027" when it is far away. */
    fun dayText(day: Long, today: Long): String = when (val d = day - today) {
        0L -> "today"
        1L -> "tomorrow"
        -1L -> "yesterday"
        in 2L..60L -> "in $d days"
        in -60L..-2L -> "${-d} days ago"
        else -> safelyOrNull { "on " + Dates.formatDate(day) } ?: if (d > 0) "later" else "a long time ago"
    }

    fun dueText(day: Long, today: Long): String = if (day >= today) "Due ${dayText(day, today)}" else "Was due ${dayText(day, today)}"

    fun expiryText(day: Long, today: Long): String = if (day >= today) "Expires ${dayText(day, today)}" else "Expired ${dayText(day, today)}"

    private fun details(vararg parts: String?): String = oneLine(parts.filter { !it.isNullOrBlank() }.joinToString(" · "), MAX_DETAIL)

    // ── rows ──

    /** A bill, debt, renewal or expiry from another tool, worded for the list. [dueDay] is the epoch day of [HubItem.dueAt]. */
    fun hubRow(item: HubItem, dueDay: Long, today: Long, currency: String): BriefingRow {
        val whenText = if (item.kind == HubItem.EXPIRY) expiryText(dueDay, today) else dueText(dueDay, today)
        val amount = item.amountMinor?.takeIf { it > 0 && it <= Money.MAX_MINOR }?.let { Money.format(it, currency) }
        return BriefingRow(
            title = oneLine(item.title, MAX_TITLE).ifEmpty { "(no name)" },
            detail = details(whenText, amount, oneLine(item.detail, 80)),
            route = item.route,
            urgent = dueDay < today,
        )
    }

    fun eventRow(title: String, allDay: Boolean, startMillis: Long, dayStart: Long, location: String): BriefingRow {
        val time = when {
            allDay -> "All day"
            startMillis < dayStart -> "Started earlier"
            else -> safelyOrNull { Dates.formatTimeOf(startMillis) } ?: ""
        }
        return BriefingRow(oneLine(title, MAX_TITLE).ifEmpty { "(untitled event)" }, details(time, oneLine(location, 60)), "calendar")
    }

    fun taskRow(title: String, dueDay: Long, today: Long, project: String): BriefingRow = BriefingRow(
        title = oneLine(title, MAX_TITLE).ifEmpty { "(untitled task)" },
        detail = details(dueText(dueDay, today), oneLine(project, 40)),
        route = "calendar",
        urgent = dueDay < today,
    )

    fun habitRow(name: String, countToday: Int, targetPerDay: Int): BriefingRow {
        val target = targetPerDay.coerceAtLeast(1)
        val count = countToday.coerceAtLeast(0)
        val done = count >= target
        val detail = when {
            target > 1 -> "$count of $target today"
            done -> "Done"
            else -> "Not done yet"
        }
        return BriefingRow(oneLine(name, MAX_TITLE).ifEmpty { "(unnamed habit)" }, detail, "habits", done = done)
    }

    fun vehicleDocRow(kind: String, vehicle: String, expiryDay: Long, today: Long): BriefingRow = BriefingRow(
        title = details(oneLine(kind, 40).ifEmpty { "Vehicle document" }, oneLine(vehicle, 60)),
        detail = expiryText(expiryDay, today),
        route = "vehicle",
        urgent = expiryDay < today,
    )

    // ── screen sections ──

    /** The sections of the "Today" screen in the order they are shown. A section with nothing in it is left out. */
    fun sections(d: BriefingData): List<DaySection> = buildList {
        fun put(key: String, title: String, rows: List<BriefingRow>, route: String? = null) {
            if (rows.isNotEmpty()) add(DaySection(key, title, rows, route))
        }
        put("events", "Events today", d.events, "calendar")
        put("tasks", "Tasks", d.tasksOverdue + d.tasksToday, "calendar")
        put("habits", "Habits today", d.habits, "habits")
        put("due", "Due soon and overdue", d.overdue + d.dueSoon)
        put("expiring", "Expiring soon", d.expiring)
        if (d.monthSpendMinor > 0) {
            put("money", "This month", listOf(BriefingRow("Spent so far", Money.format(d.monthSpendMinor, d.currency), "finance")), "finance")
        }
        put("more", "Also today", buildList {
            if (d.chores > 0) add(BriefingRow("${count(d.chores, "home chore")} due", "", "shopping"))
            if (d.flashcards > 0) add(BriefingRow("${count(d.flashcards, "flashcard")} to review", "", "knowledge"))
        })
        put("lines", "Good to know", d.lines)
    }

    /** One line under the date: "2 overdue · 1 event · 3 tasks due · 1 habit to go". */
    fun summary(d: BriefingData): String {
        val late = d.tasksOverdue.size + d.overdue.size + d.expiring.count { it.urgent }
        val habitsLeft = d.habits.count { !it.done }
        val parts = buildList {
            if (late > 0) add("$late overdue")
            if (d.events.isNotEmpty()) add(count(d.events.size, "event"))
            if (d.tasksToday.isNotEmpty()) add("${count(d.tasksToday.size, "task")} due")
            if (habitsLeft > 0) add("${count(habitsLeft, "habit")} to go")
            if (d.dueSoon.isNotEmpty()) add("${d.dueSoon.size} due soon")
        }
        return if (parts.isEmpty()) "Nothing is waiting on you today" else parts.joinToString(" · ")
    }

    // ── notification ──

    private fun names(rows: List<BriefingRow>, take: Int = 2): String = rows.take(take).joinToString(", ") { oneLine(it.title, 28) }

    /**
     * The text of the morning notification: at most [maxLines] lines, the most pressing first
     * (late things, then today's events and tasks, then what is coming up, then the rest).
     */
    fun notificationText(d: BriefingData, maxLines: Int = NOTIFICATION_LINES): String {
        val late = d.tasksOverdue + d.overdue
        val lines = buildList {
            if (late.isNotEmpty()) add("${late.size} overdue: ${names(late)}")
            if (d.events.isNotEmpty()) add("${count(d.events.size, "event")} today: ${names(d.events)}")
            if (d.tasksToday.isNotEmpty()) add("${count(d.tasksToday.size, "task")} due today: ${names(d.tasksToday)}")
            if (d.dueSoon.isNotEmpty()) add("${d.dueSoon.size} due in the next $DUE_DAYS days: ${names(d.dueSoon)}")
            if (d.expiring.isNotEmpty()) {
                val word = if (d.expiring.all { it.urgent }) "expired" else "expiring soon"
                add("${d.expiring.size} $word: ${names(d.expiring)}")
            }
            d.lines.firstOrNull()?.let { add(it.title) }
            if (d.habits.isNotEmpty()) {
                val left = d.habits.count { !it.done }
                add(if (left == 0) "All habits done for today" else "${count(left, "habit")} to do today")
            }
            if (d.chores > 0) add("${count(d.chores, "home chore")} due")
            if (d.flashcards > 0) add("${count(d.flashcards, "flashcard")} to review")
            if (d.monthSpendMinor > 0) add("Spent this month: ${Money.format(d.monthSpendMinor, d.currency)}")
            d.lines.drop(1).forEach { add(it.title) }
        }.map { oneLine(it, MAX_NOTIFICATION_LINE) }.filter { it.isNotEmpty() }
        return if (lines.isEmpty()) NOTHING else lines.take(maxLines.coerceAtLeast(1)).joinToString("\n")
    }

    // ── loading ──

    /**
     * Gathers the day from the database and the hub. Works offline. Every part is read on its own, so a part
     * that cannot be read is simply missing from the result; this never throws (except when cancelled).
     */
    suspend fun load(c: AppContainer, now: Long): BriefingData {
        val today = safelyOrNull { Dates.epochDayOf(now) } ?: Dates.today()
        val dayStart = Dates.startOfDayMillis(today)
        val dayEnd = Dates.startOfDayMillis(today + 1)
        val db = c.db
        val currency = safelyOrNull { c.settings.current().currencySymbol } ?: "₹"

        val events = safelyOrNull {
            val plain = db.eventDao().observeBetween(dayStart, dayEnd).first().map { it to it.startMillis }
            val repeating = db.eventDao().observeRecurringBefore(dayEnd).first().mapNotNull { e ->
                Recur.occurrencesBetween(e.startMillis, e.recurrence, dayStart, dayEnd, limit = 1).firstOrNull()?.let { e to it }
            }
            (plain + repeating).sortedBy { it.second }.take(MAX_ROWS).map { (e, at) -> eventRow(e.title, e.allDay, at, dayStart, e.location) }
        }.orEmpty()

        val tasks = safelyOrNull { db.taskDao().observeOpenDueThrough(today).first() }.orEmpty().take(MAX_ROWS * 2)
        val tasksOverdue = tasks.filter { (it.dueDate ?: today) < today }.take(MAX_ROWS).map { taskRow(it.title, it.dueDate ?: today, today, it.project) }
        val tasksToday = tasks.filter { (it.dueDate ?: today) >= today }.take(MAX_ROWS).map { taskRow(it.title, today, today, it.project) }

        val habits = safelyOrNull {
            val bit = Dates.dayBit(today)
            val counts = HashMap<String, Int>()
            for (checkin in db.habitCheckinDao().observeForDate(today).first()) counts[checkin.habitId] = (counts[checkin.habitId] ?: 0) + checkin.count.coerceAtLeast(0)
            db.habitDao().getAll().filter { !it.archived && (it.daysMask shr bit) and 1 == 1 }.take(MAX_ROWS)
                .map { habitRow(it.name, counts[it.id] ?: 0, it.targetPerDay) }
        }.orEmpty()

        val past = safelyOrNull { Hub.due(c, 0L, dayStart) }.orEmpty().take(MAX_ROWS)
        val ahead = safelyOrNull { Hub.due(c, dayStart, Dates.startOfDayMillis(today + EXPIRY_DAYS + 1)) }.orEmpty().take(MAX_ROWS * 2)
        fun dayOf(item: HubItem): Long? = safelyOrNull { Dates.epochDayOf(item.dueAt) }
        fun rows(items: List<HubItem>): List<BriefingRow> = items.mapNotNull { item -> dayOf(item)?.let { day -> safelyOrNull { hubRow(item, day, today, currency) } } }

        val overdue = rows(past.filter { it.kind != HubItem.EXPIRY })
        val dueSoon = rows(ahead.filter { it.kind != HubItem.EXPIRY && (dayOf(it) ?: Long.MAX_VALUE) <= today + DUE_DAYS })

        val vehiclePapers = safelyOrNull {
            val vehicles = db.vehicleDao().getAll().associate { it.id to it.name }
            db.vehicleDocDao().getAll()
                .filter { it.expiryDate > 0 && it.expiryDate in (today - EXPIRED_LOOKBACK_DAYS)..(today + EXPIRY_DAYS) }
                .take(MAX_ROWS)
                .map { it.expiryDate to vehicleDocRow(it.kind, vehicles[it.vehicleId].orEmpty(), it.expiryDate, today) }
        }.orEmpty()
        val hubExpiries = (past + ahead).filter { it.kind == HubItem.EXPIRY }.mapNotNull { item ->
            dayOf(item)?.let { day -> safelyOrNull { day to hubRow(item, day, today, currency) } }
        }
        val expiring = (hubExpiries + vehiclePapers).sortedBy { it.first }.take(MAX_ROWS).map { it.second }

        val monthSpend = safelyOrNull {
            val monthStart = Dates.monthStart(YearMonth.from(Dates.date(today)))
            db.transactionDao().observeSum(TxType.EXPENSE, monthStart, today).first()
        } ?: 0L
        val chores = safelyOrNull { db.choreDao().observeDueThrough(today).first().size } ?: 0
        val flashcards = safelyOrNull { db.flashcardDao().observeDueCount(today).first() } ?: 0

        val lines = safelyOrNull { Hub.today(c, now) }.orEmpty().take(MAX_LINES).mapNotNull { line ->
            oneLine(line.text, 200).takeIf { it.isNotEmpty() }?.let { BriefingRow(it, "", line.route) }
        }

        return BriefingData(
            today = today, currency = currency, events = events, tasksOverdue = tasksOverdue, tasksToday = tasksToday, habits = habits,
            overdue = overdue, dueSoon = dueSoon, expiring = expiring, monthSpendMinor = monthSpend.coerceAtLeast(0),
            chores = chores.coerceAtLeast(0), flashcards = flashcards.coerceAtLeast(0), lines = lines,
        )
    }
}
