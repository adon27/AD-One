package com.adone.app.core

import com.adone.app.core.hub.HubItem
import com.adone.app.core.work.Briefing
import com.adone.app.core.work.BriefingData
import com.adone.app.core.work.BriefingRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingTest {
    private val today = 20_780L

    private fun row(title: String, urgent: Boolean = false, done: Boolean = false) = BriefingRow(title, "", "calendar", urgent, done)

    private fun item(kind: String, amount: Long? = null, title: String = "Rent", detail: String = "Landlord") =
        HubItem(source = "bills", id = "1", title = title, detail = detail, dueAt = 0L, route = "bills", kind = kind, amountMinor = amount)

    @Test fun countsArePluralCorrect() {
        assertEquals("1 task", Briefing.count(1, "task"))
        assertEquals("2 tasks", Briefing.count(2, "task"))
        assertEquals("0 habits", Briefing.count(0, "habit"))
    }

    @Test fun daysAreSaidInWords() {
        assertEquals("today", Briefing.dayText(today, today))
        assertEquals("tomorrow", Briefing.dayText(today + 1, today))
        assertEquals("yesterday", Briefing.dayText(today - 1, today))
        assertEquals("in 5 days", Briefing.dayText(today + 5, today))
        assertEquals("3 days ago", Briefing.dayText(today - 3, today))
        assertTrue(Briefing.dayText(today + 400, today).startsWith("on "))
        assertEquals("Due today", Briefing.dueText(today, today))
        assertEquals("Was due 2 days ago", Briefing.dueText(today - 2, today))
        assertEquals("Expires in 9 days", Briefing.expiryText(today + 9, today))
        assertEquals("Expired yesterday", Briefing.expiryText(today - 1, today))
    }

    @Test fun absurdDaysNeverThrow() {
        for (day in listOf(Long.MAX_VALUE, Long.MIN_VALUE, 0L, -1L)) {
            assertTrue(Briefing.dayText(day, today).isNotEmpty())
            assertTrue(Briefing.dueText(day, today).isNotEmpty())
        }
    }

    @Test fun hubRowSaysWhenHowMuchAndWhat() {
        val bill = Briefing.hubRow(item(HubItem.BILL, 1_500_000), today + 1, today, "₹")
        assertEquals("Rent", bill.title)
        assertEquals("Due tomorrow · ₹15,000.00 · Landlord", bill.detail)
        assertEquals("bills", bill.route)
        assertFalse(bill.urgent)

        val expired = Briefing.hubRow(item(HubItem.EXPIRY, title = "Passport", detail = ""), today - 3, today, "₹")
        assertEquals("Expired 3 days ago", expired.detail)
        assertTrue(expired.urgent)

        // No amount, a zero amount and a negative one are all simply not shown.
        assertEquals("Due today · Landlord", Briefing.hubRow(item(HubItem.DEBT, 0), today, today, "₹").detail)
        assertEquals("Due today · Landlord", Briefing.hubRow(item(HubItem.DEBT, -5), today, today, "₹").detail)
    }

    @Test fun hostileTextIsBoundedAndOnOneLine() {
        val long = "x".repeat(50_000)
        val row = Briefing.hubRow(item(HubItem.BILL, title = "Line one\nLine two\u0000\t end", detail = long), today, today, "₹")
        assertEquals("Line one Line two end", row.title)
        assertTrue(row.detail.length <= 160)
        assertEquals("(no name)", Briefing.hubRow(item(HubItem.BILL, title = " \n "), today, today, "₹").title)
        assertTrue(Briefing.oneLine(long, 120).length <= 120)
        assertEquals("", Briefing.oneLine(null, 10))
        assertEquals("", Briefing.oneLine("abc", 0))
        assertTrue(Briefing.taskRow(long, today, today, long).title.length <= 120)
    }

    @Test fun habitRowsKnowWhenTheyAreDone() {
        assertTrue(Briefing.habitRow("Walk", 1, 1).done)
        assertEquals("Done", Briefing.habitRow("Walk", 1, 1).detail)
        assertFalse(Briefing.habitRow("Walk", 0, 1).done)
        assertEquals("Not done yet", Briefing.habitRow("Walk", 0, 1).detail)
        assertEquals("2 of 8 today", Briefing.habitRow("Water", 2, 8).detail)
        // A broken target or count cannot make a habit impossible or negative.
        assertTrue(Briefing.habitRow("Odd", 1, 0).done)
        assertEquals("0 of 3 today", Briefing.habitRow("Odd", -4, 3).detail)
    }

    @Test fun vehiclePaperRowNamesTheVehicle() {
        val row = Briefing.vehicleDocRow("Insurance", "Swift", today + 10, today)
        assertEquals("Insurance · Swift", row.title)
        assertEquals("Expires in 10 days", row.detail)
        assertEquals("vehicle", row.route)
        assertEquals("Insurance", Briefing.vehicleDocRow("Insurance", "", today, today).title)
        assertTrue(Briefing.vehicleDocRow("", "", today - 1, today).urgent)
    }

    @Test fun anEmptyDayHasNoSectionsAndAFriendlyNotification() {
        val empty = BriefingData(today = today)
        assertTrue(empty.isEmpty)
        assertTrue(Briefing.sections(empty).isEmpty())
        assertEquals(Briefing.NOTHING, Briefing.notificationText(empty))
        assertEquals("Nothing is waiting on you today", Briefing.summary(empty))
    }

    @Test fun emptySectionsAreHiddenAndTheRestKeepTheirOrder() {
        val d = BriefingData(
            today = today, events = listOf(row("Standup")), habits = listOf(row("Walk")),
            expiring = listOf(row("Insurance")), monthSpendMinor = 125_050, flashcards = 1, lines = listOf(row("Kochi: rain")),
        )
        assertFalse(d.isEmpty)
        val sections = Briefing.sections(d)
        assertEquals(listOf("events", "habits", "expiring", "money", "more", "lines"), sections.map { it.key })
        assertEquals("₹1,250.50", sections.first { it.key == "money" }.rows.single().detail)
        assertEquals("1 flashcard to review", sections.first { it.key == "more" }.rows.single().title)
    }

    @Test fun overdueThingsComeBeforeWhatIsDueToday() {
        val d = BriefingData(today = today, tasksOverdue = listOf(row("Late", urgent = true)), tasksToday = listOf(row("Now")), overdue = listOf(row("Rent", urgent = true)), dueSoon = listOf(row("Power")))
        val sections = Briefing.sections(d)
        assertEquals(listOf("Late", "Now"), sections.first { it.key == "tasks" }.rows.map { it.title })
        assertEquals(listOf("Rent", "Power"), sections.first { it.key == "due" }.rows.map { it.title })
    }

    @Test fun notificationPutsTheMostPressingFirstAndStopsAtSevenLines() {
        val d = BriefingData(
            today = today,
            events = listOf(row("Standup")),
            tasksOverdue = listOf(row("Pay tax", urgent = true)),
            tasksToday = listOf(row("Call bank"), row("Buy milk"), row("Third")),
            habits = listOf(row("Walk", done = true), row("Read")),
            overdue = listOf(row("Rent", urgent = true)),
            dueSoon = listOf(row("Electricity")),
            expiring = listOf(row("Insurance")),
            monthSpendMinor = 125_050, chores = 2, flashcards = 1,
            lines = listOf(row("Kochi: light rain"), row("A headline")),
        )
        val lines = Briefing.notificationText(d).split("\n")
        assertEquals(7, lines.size)
        assertEquals("2 overdue: Pay tax, Rent", lines[0])
        assertEquals("1 event today: Standup", lines[1])
        assertEquals("3 tasks due today: Call bank, Buy milk", lines[2])
        assertEquals("1 due in the next 7 days: Electricity", lines[3])
        assertEquals("1 expiring soon: Insurance", lines[4])
        assertEquals("Kochi: light rain", lines[5])
        assertEquals("1 habit to do today", lines[6])
        assertEquals(3, Briefing.notificationText(d, maxLines = 3).split("\n").size)
        assertEquals(1, Briefing.notificationText(d, maxLines = 0).split("\n").size)
    }

    @Test fun notificationWordsTheQuietCases() {
        val quiet = BriefingData(today = today, habits = listOf(row("Walk", done = true)), chores = 1, flashcards = 2, monthSpendMinor = 100)
        assertEquals("All habits done for today\n1 home chore due\n2 flashcards to review\nSpent this month: ₹1.00", Briefing.notificationText(quiet))
        val expired = BriefingData(today = today, expiring = listOf(row("Passport", urgent = true), row("Licence", urgent = true)))
        assertEquals("2 expired: Passport, Licence", Briefing.notificationText(expired))
    }

    @Test fun notificationLinesAreBounded() {
        val long = "word ".repeat(5_000)
        val d = BriefingData(today = today, events = listOf(row(long), row(long)), lines = listOf(row(long)))
        val lines = Briefing.notificationText(d).split("\n")
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.length <= 110 })
    }

    @Test fun summaryCountsWhatNeedsAttention() {
        val d = BriefingData(
            today = today, events = listOf(row("A")), tasksOverdue = listOf(row("B", urgent = true)), tasksToday = listOf(row("C"), row("D")),
            habits = listOf(row("E"), row("F", done = true)), expiring = listOf(row("G", urgent = true), row("H")), dueSoon = listOf(row("I")),
        )
        assertEquals("2 overdue · 1 event · 2 tasks due · 1 habit to go · 1 due soon", Briefing.summary(d))
    }
}
