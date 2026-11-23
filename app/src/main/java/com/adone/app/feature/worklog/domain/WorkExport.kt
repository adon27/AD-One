package com.adone.app.feature.worklog.domain

import com.adone.app.core.util.Money
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** A period of the work log as a spreadsheet file (CSV) and as a text report a client can read. */
object WorkExport {
    /**
     * One CSV cell (RFC 4180): always quoted, quotes doubled. A cell whose first visible character is
     * = + - @ (or that starts with a tab or carriage return) gets a leading apostrophe, so a spreadsheet
     * shows it as text instead of running it as a formula.
     */
    fun cell(value: String): String {
        val v = value.replace("\u0000", "")
        val first = v.firstOrNull { it != ' ' }
        val risky = first != null && (first in "=+-@" || v[0] == '\t' || v[0] == '\r' || v[0] == '\n')
        return "\"" + (if (risky) "'$v" else v).replace("\"", "\"\"") + "\""
    }

    val HEADER = listOf("Date", "Client", "Work done", "Minutes", "Hours", "Billable", "Hourly rate", "Amount", "Tags", "Reference")

    /** Oldest first, one line per entry, CRLF line ends. Numbers are plain (no thousands separators). */
    fun csv(entries: List<WorkEntry>): String {
        val sb = StringBuilder()
        sb.append(HEADER.joinToString(",") { cell(it) }).append("\r\n")
        for (e in oldestFirst(entries)) {
            sb.append(
                listOf(
                    cell(isoDate(e.day)), cell(e.client), cell(e.task), e.minutes.toString(), WorkRules.decimalHours(e.minutes),
                    cell(if (e.billable) "Yes" else "No"), plainMoney(e.rateMinor), plainMoney(WorkRules.amountOf(e)),
                    cell(e.tags.joinToString(", ")), cell(e.ticket),
                ).joinToString(","),
            ).append("\r\n")
        }
        return sb.toString()
    }

    /** A plain text report: totals, totals per client, then every entry grouped by day. */
    fun report(entries: List<WorkEntry>, from: Long, to: Long, currency: String): String {
        val list = oldestFirst(entries)
        val total = WorkRules.summarise(list)
        val sb = StringBuilder()
        sb.append("Work report\n").append(isoDate(from)).append(" to ").append(isoDate(to)).append("\n\n")
        sb.append("Total: ").append(hours(total.minutes)).append(" in ").append(total.count).append(if (total.count == 1) " entry\n" else " entries\n")
        sb.append("Billable: ").append(hours(total.billableMinutes)).append('\n')
        if (total.amountMinor > 0) sb.append("Amount: ").append(Money.format(total.amountMinor, currency)).append('\n')
        if (list.isEmpty()) return sb.append("\nNo work was logged in this period.\n").toString()

        sb.append("\nBy client\n")
        for ((name, s) in WorkRules.byClient(list)) {
            sb.append("- ").append(name).append(": ").append(WorkRules.durationText(s.minutes))
            if (s.billableMinutes != s.minutes) sb.append(" (billable ").append(WorkRules.durationText(s.billableMinutes)).append(')')
            if (s.amountMinor > 0) sb.append(", ").append(Money.format(s.amountMinor, currency))
            sb.append('\n')
        }

        sb.append("\nEntries\n")
        var day = Long.MIN_VALUE
        for (e in list) {
            if (e.day != day) {
                day = e.day
                sb.append('\n').append(isoDate(day)).append(" (").append(LocalDate.ofEpochDay(day).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)).append(")\n")
            }
            sb.append("  ").append(WorkRules.durationText(e.minutes).padEnd(8)).append(e.client.ifBlank { WorkRules.NO_CLIENT }).append(": ").append(e.task.replace('\n', ' '))
            if (e.ticket.isNotBlank()) sb.append(" [").append(e.ticket).append(']')
            if (!e.billable) sb.append(" (not billable)")
            if (e.tags.isNotEmpty()) sb.append("  ").append(e.tags.joinToString(" ") { "#$it" })
            sb.append('\n')
        }
        return sb.toString()
    }

    /** "worklog_2026-11-01_to_2026-11-30.csv". */
    fun fileName(from: Long, to: Long, extension: String): String = "worklog_${isoDate(from)}_to_${isoDate(to)}.$extension"

    fun isoDate(day: Long): String = LocalDate.ofEpochDay(day.coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY)).toString()

    private fun hours(minutes: Int) = "${WorkRules.durationText(minutes)} (${WorkRules.decimalHours(minutes)} h)"

    /** "1250.50": minor units as a number a spreadsheet reads. */
    private fun plainMoney(minor: Long): String {
        val m = minor.coerceAtLeast(0)
        return "${m / 100}.${(m % 100).toString().padStart(2, '0')}"
    }

    private fun oldestFirst(entries: List<WorkEntry>) = entries.sortedWith(compareBy<WorkEntry> { it.day }.thenBy { it.createdAt })
}
