package com.adone.app.feature.bills

import com.adone.app.core.util.JsonFileStore
import com.adone.app.core.util.Money
import com.adone.app.feature.bills.domain.Bill
import com.adone.app.feature.bills.domain.BillForm
import com.adone.app.feature.bills.domain.BillInput
import com.adone.app.feature.bills.domain.BillJson
import com.adone.app.feature.bills.domain.BillMath
import com.adone.app.feature.bills.domain.BillPayment
import com.adone.app.feature.bills.domain.BillStatus
import com.adone.app.feature.bills.domain.BillsData
import com.adone.app.feature.bills.domain.Cycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

class BillsTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    private fun bill(
        id: String = "b1", name: String = "Rent", amount: Long = 1_000_00, cycle: String = Cycle.MONTHLY,
        due: Long = day(2026, 11, 30), anchor: Int = 0, custom: Int = 30, active: Boolean = true,
    ) = Bill(id = id, name = name, amountMinor = amount, cycle = cycle, customDays = custom, nextDue = due, anchorDay = anchor, active = active)

    // ── Cycle maths ──

    @Test fun monthlyKeepsTheBillsOwnDayAcrossShortMonths() {
        val feb = BillMath.nextDue(day(2026, 1, 31), Cycle.MONTHLY, anchorDay = 31)
        assertEquals(day(2026, 2, 28), feb)
        assertEquals(day(2026, 3, 31), BillMath.nextDue(feb, Cycle.MONTHLY, anchorDay = 31))
        assertEquals(day(2026, 4, 30), BillMath.nextDue(day(2026, 3, 31), Cycle.MONTHLY, anchorDay = 31))
    }

    @Test fun monthlyInALeapYearUsesTheTwentyNinth() {
        assertEquals(day(2028, 2, 29), BillMath.nextDue(day(2028, 1, 31), Cycle.MONTHLY, anchorDay = 31))
        assertEquals(day(2028, 2, 29), BillMath.nextDue(day(2028, 1, 29), Cycle.MONTHLY, anchorDay = 29))
    }

    @Test fun monthlyCrossesTheYear() {
        assertEquals(day(2027, 1, 15), BillMath.nextDue(day(2026, 12, 15), Cycle.MONTHLY, anchorDay = 15))
    }

    @Test fun withoutAnAnchorTheCurrentDayIsUsed() {
        assertEquals(day(2026, 2, 28), BillMath.nextDue(day(2026, 1, 31), Cycle.MONTHLY))
        assertEquals(day(2026, 3, 28), BillMath.nextDue(day(2026, 2, 28), Cycle.MONTHLY))
    }

    @Test fun quarterlyAndHalfYearlyClampToMonthEnd() {
        assertEquals(day(2027, 2, 28), BillMath.nextDue(day(2026, 11, 30), Cycle.QUARTERLY, anchorDay = 30))
        assertEquals(day(2027, 2, 28), BillMath.nextDue(day(2026, 8, 31), Cycle.HALF_YEARLY, anchorDay = 31))
        assertEquals(day(2027, 5, 30), BillMath.nextDue(day(2027, 2, 28), Cycle.QUARTERLY, anchorDay = 30))
    }

    @Test fun yearlyFromLeapDayComesBackToLeapDay() {
        val y1 = BillMath.nextDue(day(2028, 2, 29), Cycle.YEARLY, anchorDay = 29)
        assertEquals(day(2029, 2, 28), y1)
        val y2 = BillMath.nextDue(y1, Cycle.YEARLY, anchorDay = 29)
        val y3 = BillMath.nextDue(y2, Cycle.YEARLY, anchorDay = 29)
        val y4 = BillMath.nextDue(y3, Cycle.YEARLY, anchorDay = 29)
        assertEquals(day(2032, 2, 29), y4)
    }

    @Test fun weeklyAndCustomAddDays() {
        val d = day(2026, 12, 28)
        assertEquals(d + 7, BillMath.nextDue(d, Cycle.WEEKLY))
        assertEquals(d + 45, BillMath.nextDue(d, Cycle.CUSTOM, customDays = 45))
        // A custom cycle of zero or fewer days must still move forward.
        assertEquals(d + 1, BillMath.nextDue(d, Cycle.CUSTOM, customDays = 0))
        assertEquals(d + 1, BillMath.nextDue(d, Cycle.CUSTOM, customDays = -9))
        assertEquals(d + Cycle.MAX_CUSTOM_DAYS, BillMath.nextDue(d, Cycle.CUSTOM, customDays = Int.MAX_VALUE))
    }

    @Test fun anUnknownCycleIsTreatedAsMonthly() {
        assertEquals(day(2026, 12, 10), BillMath.nextDue(day(2026, 11, 10), "FORTNIGHTLY"))
    }

    // ── Totals ──

    @Test fun costPerYearIsNormalisedAcrossCycles() {
        assertEquals(1_200_00L, BillMath.perYearMinor(bill(amount = 100_00, cycle = Cycle.MONTHLY)))
        assertEquals(400_00L, BillMath.perYearMinor(bill(amount = 100_00, cycle = Cycle.QUARTERLY)))
        assertEquals(200_00L, BillMath.perYearMinor(bill(amount = 100_00, cycle = Cycle.HALF_YEARLY)))
        assertEquals(100_00L, BillMath.perYearMinor(bill(amount = 100_00, cycle = Cycle.YEARLY)))
        assertEquals(36_500L, BillMath.perYearMinor(bill(amount = 700, cycle = Cycle.WEEKLY)))
        assertEquals(36_500L, BillMath.perYearMinor(bill(amount = 1000, cycle = Cycle.CUSTOM, custom = 10)))
    }

    @Test fun totalsLeaveOutPausedBills() {
        val totals = BillMath.totals(
            listOf(
                bill(id = "a", amount = 1_000_00, cycle = Cycle.MONTHLY),
                bill(id = "b", amount = 1_200_00, cycle = Cycle.YEARLY),
                bill(id = "c", amount = 9_999_00, cycle = Cycle.MONTHLY, active = false),
            )
        )
        assertEquals(13_200_00L, totals.perYearMinor)
        assertEquals(1_100_00L, totals.perMonthMinor)
    }

    @Test fun totalsOfNothingAreZeroAndLargeAmountsDoNotOverflow() {
        assertEquals(0L, BillMath.totals(emptyList()).perYearMinor)
        val many = List(BillMath.MAX_BILLS) { bill(id = "b$it", amount = Money.MAX_MINOR, cycle = Cycle.WEEKLY) }
        assertTrue(BillMath.totals(many).perYearMinor > 0)
    }

    // ── Status and order ──

    @Test fun statusFollowsTheDueDate() {
        val today = day(2026, 11, 23)
        assertEquals(BillStatus.OVERDUE, BillMath.status(bill(due = today - 1), today))
        assertEquals(BillStatus.DUE_SOON, BillMath.status(bill(due = today), today))
        assertEquals(BillStatus.DUE_SOON, BillMath.status(bill(due = today + 7), today))
        assertEquals(BillStatus.LATER, BillMath.status(bill(due = today + 8), today))
        assertEquals(BillStatus.PAUSED, BillMath.status(bill(due = today - 30, active = false), today))
    }

    @Test fun sortedPutsSoonestFirstAndPausedLast() {
        val today = day(2026, 11, 23)
        val sorted = BillMath.sorted(
            listOf(bill(id = "late", due = today + 40), bill(id = "paused", due = today - 5, active = false), bill(id = "soon", due = today + 2))
        )
        assertEquals(listOf("soon", "late", "paused"), sorted.map { it.id })
    }

    // ── Mark paid ──

    @Test fun markPaidRecordsThePaymentAndAdvances() {
        val b = bill(due = day(2026, 1, 31), anchor = 31)
        val after = BillMath.markPaid(BillsData(listOf(b)), "b1", "p1", paidOn = day(2026, 1, 30), amountMinor = 950_00, inFinance = true, now = 5)
        assertEquals(day(2026, 2, 28), after.bills.single().nextDue)
        assertEquals(5L, after.bills.single().updatedAt)
        val p = after.payments.single()
        assertEquals(BillPayment("p1", "b1", dueDate = day(2026, 1, 31), paidOn = day(2026, 1, 30), amountMinor = 950_00, inFinance = true), p)
        // The second payment settles February and moves on to 31 March.
        val again = BillMath.markPaid(after, "b1", "p2", day(2026, 2, 27), 950_00, false, 6)
        assertEquals(day(2026, 3, 31), again.bills.single().nextDue)
        assertEquals(2, again.payments.size)
    }

    @Test fun markPaidRefusesWhatItCannotRecord() {
        val data = BillsData(listOf(bill()))
        assertSame(data, BillMath.markPaid(data, "missing", "p1", 1, 100, false, 0))
        assertSame(data, BillMath.markPaid(data, "b1", "p1", 1, -1, false, 0))
        assertSame(data, BillMath.markPaid(data, "b1", "p1", 1, Money.MAX_MINOR + 1, false, 0))
        val once = BillMath.markPaid(data, "b1", "p1", 1, 100, false, 0)
        assertSame(once, BillMath.markPaid(once, "b1", "p1", 1, 100, false, 0))
    }

    @Test fun paymentHistoryIsBounded() {
        var data = BillsData(listOf(bill(cycle = Cycle.WEEKLY)))
        repeat(BillMath.MAX_PAYMENTS + 5) { data = BillMath.markPaid(data, "b1", "p$it", 1, 100, false, 0) }
        assertEquals(BillMath.MAX_PAYMENTS, data.payments.size)
        assertEquals("p${BillMath.MAX_PAYMENTS + 4}", data.payments.last().id)
    }

    @Test fun removingTheLatestPaymentMakesTheBillDueAgain() {
        val start = BillsData(listOf(bill(due = day(2026, 1, 31), anchor = 31)))
        val one = BillMath.markPaid(start, "b1", "p1", day(2026, 1, 31), 100, false, 0)
        val two = BillMath.markPaid(one, "b1", "p2", day(2026, 2, 28), 100, false, 0)
        // Removing an older payment leaves the due date alone.
        val olderGone = BillMath.removePayment(two, "p1", 9)
        assertEquals(day(2026, 3, 31), olderGone.bills.single().nextDue)
        assertEquals(listOf("p2"), olderGone.payments.map { it.id })
        // Removing the latest one goes back to the date it had settled.
        val latestGone = BillMath.removePayment(two, "p2", 9)
        assertEquals(day(2026, 2, 28), latestGone.bills.single().nextDue)
        assertSame(two, BillMath.removePayment(two, "nope", 9))
    }

    @Test fun removingAPaymentDoesNotUndoALaterEditOfTheDueDate() {
        val one = BillMath.markPaid(BillsData(listOf(bill(due = day(2026, 1, 10), anchor = 10))), "b1", "p1", 1, 100, false, 0)
        val edited = one.copy(bills = one.bills.map { it.copy(nextDue = day(2026, 6, 1)) })
        assertEquals(day(2026, 6, 1), BillMath.removePayment(edited, "p1", 0).bills.single().nextDue)
    }

    @Test fun deleteRemovesTheBillAndItsPayments() {
        val data = BillMath.markPaid(BillsData(listOf(bill(id = "b1"), bill(id = "b2"))), "b1", "p1", 1, 100, false, 0)
        val after = BillMath.delete(data, "b1")
        assertEquals(listOf("b2"), after.bills.map { it.id })
        assertTrue(after.payments.isEmpty())
        assertSame(data, BillMath.delete(data, "missing"))
    }

    @Test fun theListOfBillsIsBounded() {
        var data = BillsData()
        repeat(BillMath.MAX_BILLS) { data = BillMath.upsert(data, bill(id = "b$it")) }
        assertSame(data, BillMath.upsert(data, bill(id = "one-too-many")))
        // Editing an existing bill is still possible when the list is full.
        assertEquals("New name", BillMath.upsert(data, bill(id = "b0", name = "New name")).bills.first().name)
    }

    @Test fun searchLooksAtNamesCategoriesAndNotes() {
        val bills = listOf(bill(id = "a", name = "Netflix").copy(category = "Entertainment"), bill(id = "b", name = "KSEB").copy(notes = "consumer no. in the vault"))
        assertEquals(listOf("a"), BillMath.search(bills, "ENTERTAIN", 10).map { it.id })
        assertEquals(listOf("b"), BillMath.search(bills, "vault", 10).map { it.id })
        assertTrue(BillMath.search(bills, "  ", 10).isEmpty())
        assertTrue(BillMath.search(bills, "e", 0).isEmpty())
    }

    // ── Form ──

    @Test fun formRejectsBadInput() {
        val e = BillForm.validate(BillInput(name = " ", amount = "abc", cycle = Cycle.CUSTOM, customDays = "0", nextDue = null, remind = true, remindDays = "999"))
        assertNotNull(e.name); assertNotNull(e.amount); assertNotNull(e.customDays); assertNotNull(e.nextDue); assertNotNull(e.remindDays)
        assertFalse(e.ok)
        assertNotNull(BillForm.validate(BillInput(name = "x".repeat(61), amount = "1", nextDue = 1)).name)
        assertNotNull(BillForm.validate(BillInput(name = "Rent", amount = "0", nextDue = 1)).amount)
        assertNotNull(BillForm.validate(BillInput(name = "Rent", amount = "1", nextDue = -5)).nextDue)
        assertNotNull(BillForm.validate(BillInput(name = "Rent", amount = "1", nextDue = Long.MAX_VALUE)).nextDue)
        assertNull(BillForm.build(BillInput(name = "", amount = "1", nextDue = 1), null, "id", 0))
    }

    @Test fun formBuildsABillAndSetsItsDayOfTheMonth() {
        val b = BillForm.build(
            BillInput(name = "  LIC premium ", amount = "12,500.50", cycle = Cycle.YEARLY, nextDue = day(2027, 3, 31), remind = false), null, "new-id", 77,
        )!!
        assertEquals("LIC premium", b.name)
        assertEquals(12_500_50L, b.amountMinor)
        assertEquals(31, b.anchorDay)
        assertEquals(-1, b.remindDays)
        assertEquals("new-id", b.id)
        assertEquals(77L, b.createdAt)
    }

    @Test fun editingWithoutTouchingTheDateKeepsTheDayOfTheMonth() {
        val onFeb28 = bill(due = day(2026, 2, 28), anchor = 31).copy(createdAt = 3)
        val same = BillForm.build(BillForm.inputOf(onFeb28), onFeb28, "ignored", 9)!!
        assertEquals(31, same.anchorDay)
        assertEquals("b1", same.id)
        assertEquals(3L, same.createdAt)
        val moved = BillForm.build(BillForm.inputOf(onFeb28).copy(nextDue = day(2026, 3, 5)), onFeb28, "ignored", 9)!!
        assertEquals(5, moved.anchorDay)
    }

    // ── File format ──

    @Test fun encodeThenDecodeGivesTheSameData() {
        val b = Bill(
            id = "0f9c2a1e-aaaa-bbbb-cccc-1234567890ab", name = "Jio Fiber ₹", amountMinor = 1_178_82, category = "Internet", cycle = Cycle.CUSTOM,
            customDays = 84, nextDue = day(2026, 12, 4), anchorDay = 4, method = "UPI", autoPay = true, notes = "line 1\nline 2", active = false,
            remindDays = 0, createdAt = 11, updatedAt = 22,
        )
        val data = BillsData(listOf(b), listOf(BillPayment("p-1", b.id, day(2026, 9, 11), day(2026, 9, 10), 1_178_82, true)))
        assertEquals(data, BillJson.decode(BillJson.encode(data)))
        assertEquals(BillsData(), BillJson.decode(BillJson.encode(BillsData())))
    }

    @Test fun decodeRejectsWhatIsNotABillsFile() {
        assertNull(BillJson.decode(""))
        assertNull(BillJson.decode("   "))
        assertNull(BillJson.decode("not json at all"))
        assertNull(BillJson.decode("[]"))
        assertNull(BillJson.decode("{\"bills\":[]}"))
        assertNull(BillJson.decode("{\"v\":99,\"bills\":[]}"))
        assertNull(BillJson.decode("{\"v\":1,\"bills\":[" + "[".repeat(5000)))
        assertNull(BillJson.decode("{\"v\":1,\"bills\":" + "[".repeat(100) + "]".repeat(100) + "}"))
    }

    @Test fun decodeDropsBrokenRowsAndClampsValues() {
        val text = """
            {"v":1,"bills":[
              {"id":"ok","name":"Rent","amount":-500,"cycle":"HOURLY","customDays":-3,"nextDue":20000,"anchorDay":99,"remindDays":100000},
              {"id":"big","name":"Huge","amount":1e30,"nextDue":20000},
              {"id":"ok","name":"Duplicate id","amount":1,"nextDue":20000},
              {"id":"../../etc/passwd","name":"Bad id","amount":1,"nextDue":20000},
              {"id":"noname","name":"   ","amount":1,"nextDue":20000},
              {"id":"nodate","name":"No date","amount":1},
              {"id":"baddate","name":"Bad date","amount":1,"nextDue":99999999999},
              {"id":"long","name":"${"x".repeat(500)}","amount":1,"nextDue":1,"notes":"${"n".repeat(5000)}"},
              "a string", 42, null, [1,2,3]
            ],"payments":[
              {"id":"p1","billId":"ok","dueDate":20000,"paidOn":20001,"amount":100},
              {"id":"p1","billId":"ok","dueDate":20000,"paidOn":20001,"amount":100},
              {"id":"p2","billId":"gone","dueDate":20000,"paidOn":20001,"amount":100},
              {"id":"p3","billId":"ok","dueDate":-1,"paidOn":20001,"amount":100},
              {"id":"p4","billId":"ok","paidOn":20001,"amount":100},
              "junk"
            ]}
        """.trimIndent()
        val data = BillJson.decode(text)!!
        assertEquals(listOf("ok", "big", "long"), data.bills.map { it.id })
        val ok = data.bills[0]
        assertEquals(0L, ok.amountMinor)
        assertEquals(Cycle.MONTHLY, ok.cycle)
        assertEquals(1, ok.customDays)
        assertEquals(31, ok.anchorDay)
        assertEquals(BillMath.MAX_REMIND_DAYS, ok.remindDays)
        assertTrue(data.bills[1].amountMinor in 0..Money.MAX_MINOR)
        assertEquals(BillMath.MAX_NAME, data.bills[2].name.length)
        assertEquals(BillMath.MAX_NOTES, data.bills[2].notes.length)
        assertEquals(listOf("p1"), data.payments.map { it.id })
    }

    @Test fun decodeToleratesWrongTypesEverywhere() {
        assertEquals(BillsData(), BillJson.decode("{\"v\":1,\"bills\":\"oops\",\"payments\":7}"))
        assertEquals(BillsData(), BillJson.decode("{\"v\":1}"))
        val odd = BillJson.decode("{\"v\":1,\"bills\":[{\"id\":\"a\",\"name\":\"N\",\"amount\":\"twelve\",\"nextDue\":\"100\",\"autoPay\":\"yes\",\"active\":null}]}")!!
        assertEquals(0L, odd.bills.single().amountMinor)
        assertEquals(100L, odd.bills.single().nextDue)
    }

    @Test fun decodeKeepsAtMostTheLimitOfBills() {
        val rows = (0 until BillMath.MAX_BILLS + 100).joinToString(",") { "{\"id\":\"b$it\",\"name\":\"B\",\"amount\":1,\"nextDue\":1}" }
        assertEquals(BillMath.MAX_BILLS, BillJson.decode("{\"v\":1,\"bills\":[$rows]}")!!.bills.size)
    }

    // ── The file itself ──

    private fun newStore() = JsonFileStore(
        folder = "bills", fileName = "bills.json", empty = BillsData(), maxBytes = 64L * 1024,
        decode = BillJson::decode, encode = BillJson::encode,
    )

    private fun tempDir(): File = Files.createTempDirectory("adone-bills").toFile()

    @Test fun storeSavesAndReadsBack() = runBlocking {
        val dir = File(tempDir(), "bills")
        val store = newStore()
        assertEquals(BillsData(), store.readIn(dir))
        store.updateIn(dir) { BillMath.upsert(it, bill()) }
        assertEquals(listOf("b1"), store.observeIn(dir).first().bills.map { it.id })
        assertFalse(File(dir, "bills.json.tmp").exists())
        // A second store on the same folder (the app after a restart) reads what the first one wrote.
        assertEquals(listOf("b1"), newStore().readIn(dir).bills.map { it.id })
        dir.parentFile?.deleteRecursively()
        Unit
    }

    @Test fun storeMovesACorruptFileAsideAndStartsEmpty() = runBlocking {
        val dir = tempDir()
        File(dir, "bills.json").writeText("{\"v\":1,\"bills\":[{{{{ definitely not json")
        val store = newStore()
        assertEquals(BillsData(), store.readIn(dir))
        assertFalse(File(dir, "bills.json").exists())
        assertTrue(File(dir, "bills.json.corrupt").exists())
        // Saving afterwards works and does not touch the copy that was set aside.
        store.updateIn(dir) { BillMath.upsert(it, bill()) }
        assertEquals(1, newStore().readIn(dir).bills.size)
        assertTrue(File(dir, "bills.json.corrupt").exists())
        dir.deleteRecursively()
        Unit
    }

    @Test fun storeTreatsAnOversizedOrEmptyFileAsEmpty() = runBlocking {
        val dir = tempDir()
        File(dir, "bills.json").writeText(" ".repeat(100 * 1024))
        assertEquals(BillsData(), newStore().readIn(dir))
        assertTrue(File(dir, "bills.json.corrupt").exists())
        val dir2 = tempDir()
        File(dir2, "bills.json").writeText("")
        assertEquals(BillsData(), newStore().readIn(dir2))
        dir.deleteRecursively(); dir2.deleteRecursively()
        Unit
    }

    @Test fun storeForgetErasesEverything() = runBlocking {
        val dir = File(tempDir(), "bills")
        val store = newStore()
        store.updateIn(dir) { BillMath.upsert(it, bill()) }
        store.forgetIn(dir)
        assertFalse(dir.exists())
        assertEquals(BillsData(), store.readIn(dir))
        assertEquals(BillsData(), newStore().readIn(dir))
        // Forgetting a folder that is not there is fine too.
        newStore().forgetIn(File(dir, "missing"))
        dir.parentFile?.deleteRecursively()
        Unit
    }

    @Test fun storeReloadPicksUpAFileReplacedFromOutside() = runBlocking {
        val dir = tempDir()
        val store = newStore()
        store.updateIn(dir) { BillMath.upsert(it, bill(id = "old")) }
        File(dir, "bills.json").writeText(BillJson.encode(BillsData(listOf(bill(id = "restored")))))
        assertEquals(listOf("old"), store.readIn(dir).bills.map { it.id })
        assertEquals(listOf("restored"), store.reloadIn(dir).bills.map { it.id })
        dir.deleteRecursively()
        Unit
    }

    @Test fun anUnchangedUpdateWritesNothing() = runBlocking {
        val dir = File(tempDir(), "bills")
        val store = newStore()
        store.updateIn(dir) { it }
        assertFalse(File(dir, "bills.json").exists())
        dir.parentFile?.deleteRecursively()
        Unit
    }
}
