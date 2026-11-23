package com.adone.app.feature.faith.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONObject
import java.time.LocalDate

/** A saying of the saint and where it comes from. [text] may exist in English, Malayalam or both. */
data class SaintWords(val text: Bi, val source: String)

data class Saint(
    val id: String,
    val name: Bi,
    val title: Bi,
    val years: String,
    val bio: Bi,
    val words: SaintWords?,
    val patron: Bi?,
    /** "roman", "syromalabar" or "both". */
    val calendar: String,
) {
    val calendarLabel: String get() = Saints.calendarLabel(calendar)
}

/** One saint on one day of the year: the key of the day ("04-23") and the saint. */
data class SaintOnDay(val day: String, val saint: Saint)

/** `saints.json`: saints by "MM-DD"; the first of each day is the day's saint. */
data class SaintBook(val version: Int, val note: String, val days: Map<String, List<Saint>>) {
    fun on(day: String): List<Saint> = days[day].orEmpty()

    fun find(day: String, id: String): Saint? = on(day).firstOrNull { it.id == id } ?: days.values.firstNotNullOfOrNull { list -> list.firstOrNull { it.id == id } }

    /** Every saint in calendar order. */
    val all: List<SaintOnDay> by lazy { days.keys.sorted().flatMap { d -> days[d].orEmpty().map { SaintOnDay(d, it) } } }
}

object Saints {
    const val ROMAN = "roman"
    const val SYRO_MALABAR = "syromalabar"
    const val BOTH = "both"
    const val MAX_SAINT_DAYS = 400
    const val MAX_PER_DAY = 12
    const val MAX_BIO = 6_000

    private val ID = Regex("[A-Za-z0-9_-]{1,64}")
    private val DAY = Regex("(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])")

    fun calendarLabel(calendar: String): String = when (calendar) {
        SYRO_MALABAR -> "Syro-Malabar calendar"
        BOTH -> "Roman and Syro-Malabar calendars"
        else -> "Roman calendar"
    }

    /** "04-23" for a date. */
    fun dayKey(date: LocalDate): String = "%02d-%02d".format(java.util.Locale.ROOT, date.monthValue, date.dayOfMonth)

    fun dayKey(epochDay: Long): String = dayKey(LocalDate.ofEpochDay(epochDay))

    /**
     * The saints shown on [date]: the day's own list (first = saint of the day). On 28 February of a year that
     * is not a leap year the saints of 29 February are added after them, so they are not lost for three years.
     */
    fun forDate(book: SaintBook, date: LocalDate): List<Saint> {
        val own = book.on(dayKey(date))
        if (date.monthValue == 2 && date.dayOfMonth == 28 && !date.isLeapYear) {
            val leap = book.on("02-29").filter { s -> own.none { it.id == s.id } }
            return own + leap
        }
        return own
    }

    /** Name matches first (either language), then title and patronage. Case-insensitive. */
    fun search(book: SaintBook, query: String, limit: Int = 100): List<SaintOnDay> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val byName = book.all.filter { it.saint.name.contains(q) }
        val other = book.all.filter { !it.saint.name.contains(q) && (it.saint.title.contains(q) || it.saint.patron?.contains(q) == true) }
        return (byName + other).take(limit)
    }

    /** Saints of one month (1..12), in day order. */
    fun month(book: SaintBook, month: Int): List<SaintOnDay> {
        val prefix = "%02d-".format(java.util.Locale.ROOT, month)
        return book.all.filter { it.day.startsWith(prefix) }
    }

    /** For sharing: the name, the saint's words with their source when there are any, else the title. */
    fun shareText(s: Saint, lang: Lang): String {
        val pick = if (lang == Lang.BOTH) Lang.EN else lang
        val sb = StringBuilder(s.name.pick(pick))
        val words = s.words
        if (words != null && !words.text.isEmpty) {
            sb.append("\n\n“").append(words.text.pick(pick)).append('”')
            if (words.source.isNotBlank()) sb.append("\n— ").append(words.source)
        } else {
            s.title.pick(pick).takeIf { it.isNotBlank() }?.let { sb.append("\n").append(it) }
        }
        return sb.toString()
    }

    /** "23 April" from "04-23". */
    fun dayLabel(day: String): String {
        val m = day.take(2).toIntOrNull() ?: return day
        val d = day.drop(3).toIntOrNull() ?: return day
        val months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
        return if (m in 1..12) "$d ${months[m - 1]}" else day
    }

    // ───────────── Reading the file ─────────────

    private fun str(o: JSONObject, key: String, max: Int = 400): String = (o.opt(key) as? String)?.trim()?.take(max).orEmpty()

    private fun bi(o: JSONObject, key: String, max: Int = 400): Bi = when (val v = o.opt(key)) {
        is JSONObject -> Bi(str(v, "en", max), str(v, "ml", max))
        is String -> Bi(v.trim().take(max), "")
        else -> Bi.EMPTY
    }

    /** Null for a file with no usable saint. Single broken entries are skipped. Never throws. */
    fun parse(text: String?): SaintBook? = try {
        if (text.isNullOrBlank() || text.length > FaithParsers.MAX_CHARS || JsonGuard.tooDeep(text, 8)) null else {
            val root = JSONObject(text)
            val days = root.optJSONObject("days")
            if (days == null) null else {
                val out = HashMap<String, List<Saint>>()
                val keys = days.keys()
                while (keys.hasNext() && out.size < MAX_SAINT_DAYS) {
                    val day = keys.next()
                    if (!DAY.matches(day)) continue
                    val arr = days.optJSONArray(day) ?: continue
                    val list = ArrayList<Saint>()
                    for (i in 0 until minOf(arr.length(), MAX_PER_DAY)) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = str(o, "id", 64)
                        val name = bi(o, "name", 200)
                        if (!ID.matches(id) || name.isEmpty || list.any { it.id == id }) continue
                        val w = o.optJSONObject("words")
                        val words = w?.let { SaintWords(bi(it, "text", 2_000), str(it, "source", 400)) }?.takeIf { !it.text.isEmpty }
                        val calendar = str(o, "calendar", 20).lowercase().let { if (it == SYRO_MALABAR || it == BOTH) it else ROMAN }
                        list += Saint(
                            id, name, bi(o, "title", 300), str(o, "years", 80), bi(o, "bio", MAX_BIO), words,
                            bi(o, "patron", 400).takeIf { !it.isEmpty }, calendar,
                        )
                    }
                    if (list.isNotEmpty()) out[day] = list
                }
                if (out.isEmpty()) null else SaintBook((root.opt("version") as? Number)?.toInt() ?: 0, str(root, "note", 2_000), out)
            }
        }
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }
}
