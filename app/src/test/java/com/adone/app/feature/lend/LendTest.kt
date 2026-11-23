package com.adone.app.feature.lend

import com.adone.app.core.util.Money
import com.adone.app.feature.lend.domain.Direction
import com.adone.app.feature.lend.domain.LendData
import com.adone.app.feature.lend.domain.LendEntry
import com.adone.app.feature.lend.domain.LendForm
import com.adone.app.feature.lend.domain.LendInput
import com.adone.app.feature.lend.domain.LendJson
import com.adone.app.feature.lend.domain.LendMath
import com.adone.app.feature.lend.domain.LendText
import com.adone.app.feature.lend.domain.Settlement
import com.adone.app.feature.lend.domain.Split
import com.adone.app.feature.lend.domain.SplitForm
import com.adone.app.feature.lend.domain.SplitInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LendTest {
    private fun entry(
        id: String, person: String, amount: Long, direction: String = Direction.OWED_TO_ME, date: Long = 20_000,
        personId: String? = null, due: Long? = null, paid: List<Long> = emptyList(),
    ) = LendEntry(
        id = id, person = person, personId = personId, amountMinor = amount, direction = direction, date = date, dueDate = due,
        settlements = paid.mapIndexed { i, a -> Settlement("$id-s$i", a, date + i) },
    )

    // ── Balances ──

    @Test fun outstandingIsAmountLessPartPayments() {
        val e = entry("a", "Ravi", 500_00, paid = listOf(100_00, 150_00))
        assertEquals(250_00L, e.settledMinor)
        assertEquals(250_00L, e.outstandingMinor)
        assertFalse(e.isSettled)
        assertTrue(entry("b", "Ravi", 500_00, paid = listOf(500_00)).isSettled)
        // Part payments above the amount (only possible in a hand-edited file) never give a negative balance.
        assertEquals(0L, entry("c", "Ravi", 500_00, paid = listOf(900_00)).outstandingMinor)
    }

    @Test fun peopleAreMatchedByIdOrByNameIgnoringCaseAndSpaces() {
        assertEquals(LendMath.personKey(null, " Ravi   Kumar "), LendMath.personKey(null, "ravi kumar"))
        assertEquals(LendMath.personKey("p1", "Ravi"), LendMath.personKey("p1", "Ravi K"))
        assertFalse(LendMath.personKey("p1", "Ravi") == LendMath.personKey(null, "Ravi"))
        assertFalse(LendMath.personKey(null, "Ravi") == LendMath.personKey(null, "Anu"))
    }

    @Test fun netBalancePerPersonAndOverallTotals() {
        val balances = LendMath.balances(
            listOf(
                entry("1", "Ravi", 500_00),
                entry("2", "ravi ", 300_00, paid = listOf(100_00)),
                entry("3", "Ravi", 150_00, direction = Direction.I_OWE),
                entry("4", "Anu", 200_00, direction = Direction.I_OWE),
                entry("5", "Meera", 80_00, paid = listOf(80_00)),
            )
        )
        assertEquals(listOf("Ravi", "Anu", "Meera"), balances.map { it.person.trim() })
        val ravi = balances[0]
        assertEquals(550_00L, ravi.netMinor)
        assertEquals(3, ravi.entries.size)
        assertEquals(3, ravi.openCount)
        assertEquals(-200_00L, balances[1].netMinor)
        assertEquals(0L, balances[2].netMinor)
        assertEquals(0, balances[2].openCount)
        val totals = LendMath.totals(balances)
        assertEquals(550_00L, totals.owedToYouMinor)
        assertEquals(200_00L, totals.youOweMinor)
    }

    @Test fun totalsOfNothingAreZero() {
        assertTrue(LendMath.balances(emptyList()).isEmpty())
        assertEquals(0L, LendMath.totals(emptyList()).owedToYouMinor)
        assertEquals(0L, LendMath.totals(emptyList()).youOweMinor)
    }

    @Test fun aPersonWhoOwesAndIsOwedTheSameIsEven() {
        val b = LendMath.balances(listOf(entry("1", "Ravi", 100_00), entry("2", "Ravi", 100_00, direction = Direction.I_OWE))).single()
        assertEquals(0L, b.netMinor)
        assertEquals(2, b.openCount)
        assertEquals(0L, LendMath.totals(listOf(b)).owedToYouMinor)
    }

    // ── Part payments ──

    @Test fun settleAddsAPartPaymentAndThenClosesTheEntry() {
        val e = entry("a", "Ravi", 500_00)
        val part = LendMath.settle(e, "s1", 200_00, 20_005, "  cash ", now = 7)!!
        assertEquals(300_00L, part.outstandingMinor)
        assertEquals("cash", part.settlements.single().note)
        assertEquals(7L, part.updatedAt)
        val done = LendMath.settle(part, "s2", 300_00, 20_006, "", now = 8)!!
        assertTrue(done.isSettled)
        assertNull(LendMath.settle(done, "s3", 1, 20_007, "", now = 9))
    }

    @Test fun settleRefusesBadAmounts() {
        val e = entry("a", "Ravi", 500_00, paid = listOf(100_00))
        assertNotNull(LendMath.settleError(e, null))
        assertNotNull(LendMath.settleError(e, 0))
        assertNotNull(LendMath.settleError(e, -5))
        assertNotNull(LendMath.settleError(e, 400_01))
        assertNull(LendMath.settleError(e, 400_00))
        assertNull(LendMath.settle(e, "s", 400_01, 1, "", 0))
    }

    @Test fun partPaymentsAreBounded() {
        var e = entry("a", "Ravi", 1_000_00)
        repeat(LendMath.MAX_SETTLEMENTS - 1) { e = LendMath.settle(e, "s$it", 1, 20_000, "", 0)!! }
        // Near the limit only the payment that closes the entry is accepted.
        assertNotNull(LendMath.settleError(e, 1))
        val closed = LendMath.settle(e, "last", e.outstandingMinor, 20_000, "", 0)!!
        assertTrue(closed.isSettled)
        assertEquals(LendMath.MAX_SETTLEMENTS, closed.settlements.size)
    }

    @Test fun removingAPartPaymentOpensTheAmountAgain() {
        val e = entry("a", "Ravi", 500_00, paid = listOf(500_00))
        val reopened = LendMath.removeSettlement(e, "a-s0", 3)
        assertEquals(500_00L, reopened.outstandingMinor)
        assertSame(e, LendMath.removeSettlement(e, "missing", 3))
    }

    @Test fun theListOfEntriesIsBounded() {
        var data = LendData(List(LendMath.MAX_ENTRIES - 1) { entry("e$it", "P$it", 1) })
        data = LendMath.upsert(data, listOf(entry("x1", "A", 1), entry("x2", "B", 1), entry("e0", "Renamed", 2)))
        assertEquals(LendMath.MAX_ENTRIES, data.entries.size)
        assertTrue(data.entries.any { it.id == "x1" })
        assertFalse(data.entries.any { it.id == "x2" })
        assertEquals("Renamed", data.entries.first { it.id == "e0" }.person)
        assertSame(data, LendMath.upsert(data, listOf(entry("x3", "C", 1))))
        assertSame(data, LendMath.delete(data, "missing"))
        assertEquals(LendMath.MAX_ENTRIES - 1, LendMath.delete(data, "x1").entries.size)
    }

    // ── Splitting ──

    @Test fun equalSplitGivesTheExtraPaiseToTheFirstShares() {
        assertEquals(listOf(334L, 333L, 333L), Split.equal(1000, 3))
        assertEquals(listOf(1L, 1L, 0L), Split.equal(2, 3))
        assertEquals(listOf(500L), Split.equal(500, 1))
        assertEquals(listOf(0L, 0L), Split.equal(0, 2))
    }

    @Test fun equalSharesAlwaysSumExactlyToTheTotal() {
        val totals = (0L..300L) + listOf(999L, 1000L, 1001L, 99_999L, 123_456_789L, Money.MAX_MINOR)
        for (total in totals) for (people in 1..Split.MAX_PEOPLE) {
            val shares = Split.equal(total, people)
            assertEquals(people, shares.size)
            assertEquals("total $total between $people", total, shares.sum())
            assertTrue(shares.max() - shares.min() <= 1)
            assertTrue(shares.all { it >= 0 })
            assertEquals(shares.sortedDescending(), shares)
        }
    }

    @Test fun equalSplitRefusesImpossibleInput() {
        assertTrue(Split.equal(100, 0).isEmpty())
        assertTrue(Split.equal(100, -2).isEmpty())
        assertTrue(Split.equal(100, Split.MAX_PEOPLE + 1).isEmpty())
        assertTrue(Split.equal(-1, 2).isEmpty())
    }

    @Test fun yourShareIsWhatTheOthersLeave() {
        assertEquals(400L, Split.yourShare(1000, listOf(300, 300)))
        assertEquals(0L, Split.yourShare(1000, listOf(1000)))
        assertEquals(1000L, Split.yourShare(1000, emptyList()))
        assertNull(Split.yourShare(1000, listOf(600, 600)))
        assertNull(Split.yourShare(1000, listOf(-1)))
        assertNull(Split.yourShare(-1, emptyList()))
        // Amounts near the largest value must not wrap around.
        assertNull(Split.yourShare(Money.MAX_MINOR, listOf(Money.MAX_MINOR, Money.MAX_MINOR, Money.MAX_MINOR)))
    }

    @Test fun namesAreSplitTrimmedAndWithoutRepeats() {
        assertEquals(listOf("Ravi", "anu", "Meera K"), Split.names("Ravi, anu\nRAVI; ,  Meera   K "))
        assertTrue(Split.names(" , ;\n").isEmpty())
        assertEquals(Split.MAX_PEOPLE - 1, Split.names((1..200).joinToString(",") { "P$it" }).size)
        assertEquals(LendMath.MAX_PERSON, Split.names("x".repeat(500)).single().length)
    }

    @Test fun equalSplitFormSharesSumToTheTotal() {
        val r = SplitForm.compute(SplitInput(total = "100", names = "A, B", date = 20_000))
        assertNull(r.error)
        assertEquals(listOf("A" to 3333L, "B" to 3333L), r.others)
        assertEquals(3334L, r.yourShareMinor)
        assertEquals(100_00L, r.yourShareMinor + r.others.sumOf { it.second })
    }

    @Test fun customSplitFormLeavesTheRestToYou() {
        val input = SplitInput(total = "100", names = "A, B", custom = true, shares = mapOf("a" to "30", "b" to "20.50"), date = 20_000)
        val r = SplitForm.compute(input)
        assertNull(r.error)
        assertEquals(listOf("A" to 30_00L, "B" to 20_50L), r.others)
        assertEquals(49_50L, r.yourShareMinor)
        assertEquals(100_00L, r.yourShareMinor + r.others.sumOf { it.second })
    }

    @Test fun splitFormReportsWhatIsWrong() {
        val ok = SplitInput(total = "100", names = "A, B", date = 20_000)
        assertNotNull(SplitForm.compute(ok.copy(total = "")).error)
        assertNotNull(SplitForm.compute(ok.copy(total = "abc")).error)
        assertNotNull(SplitForm.compute(ok.copy(total = "0")).error)
        assertNotNull(SplitForm.compute(ok.copy(names = " , ")).error)
        assertNotNull(SplitForm.compute(ok.copy(date = null)).error)
        assertNotNull(SplitForm.compute(ok.copy(date = -4)).error)
        // One paisa cannot be shared between three people.
        assertNotNull(SplitForm.compute(ok.copy(total = "0.01")).error)
        val custom = ok.copy(custom = true)
        assertNotNull(SplitForm.compute(custom).error)
        assertNotNull(SplitForm.compute(custom.copy(shares = mapOf("a" to "80", "b" to "30"))).error)
        assertNotNull(SplitForm.compute(custom.copy(shares = mapOf("a" to "x", "b" to "30"))).error)
        assertNotNull(SplitForm.compute(custom.copy(shares = mapOf("a" to "0", "b" to "0"))).error)
        assertTrue(SplitForm.entries(custom, { "id" }, 0).isEmpty())
    }

    @Test fun splitCreatesOneEntryForEachOtherPerson() {
        var n = 0
        val entries = SplitForm.entries(SplitInput(total = "1000", what = " Dinner ", names = "Ravi, Anu, Meera", date = 20_100), { "id${n++}" }, now = 5)
        assertEquals(listOf("Ravi", "Anu", "Meera"), entries.map { it.person })
        assertEquals(listOf("id0", "id1", "id2"), entries.map { it.id })
        assertTrue(entries.all { it.amountMinor == 250_00L && it.direction == Direction.OWED_TO_ME && it.date == 20_100L && it.note == "Split: Dinner" })
        // A custom share of zero creates no entry for that person.
        val custom = SplitForm.entries(
            SplitInput(total = "90", names = "Ravi, Anu", custom = true, shares = mapOf("ravi" to "40", "anu" to "0"), date = 20_100), { "x" }, 0,
        )
        assertEquals(listOf("Ravi"), custom.map { it.person })
        assertEquals("Split bill", custom.single().note)
    }

    // ── Form ──

    @Test fun formRejectsBadInput() {
        val e = LendForm.validate(LendInput(person = "", amount = "", date = null), null)
        assertNotNull(e.person); assertNotNull(e.amount); assertNotNull(e.date)
        assertNotNull(LendForm.validate(LendInput(person = "Ravi", amount = "0", date = 1), null).amount)
        assertNotNull(LendForm.validate(LendInput(person = "Ravi", amount = "1,2,3", date = 1), null).amount)
        assertNotNull(LendForm.validate(LendInput(person = "x".repeat(61), amount = "1", date = 1), null).person)
        assertNotNull(LendForm.validate(LendInput(person = "Ravi", amount = "1", date = 10, dueDate = 9), null).dueDate)
        assertNotNull(LendForm.validate(LendInput(person = "Ravi", amount = "1", date = 10, dueDate = Long.MAX_VALUE), null).dueDate)
        assertNotNull(LendForm.validate(LendInput(person = "Ravi", amount = "1", date = -1), null).date)
        assertTrue(LendForm.validate(LendInput(person = "Ravi", amount = "1", date = 10, dueDate = 10), null).ok)
        assertNull(LendForm.build(LendInput(person = "Ravi", amount = "", date = 10), null, "id", 0))
    }

    @Test fun editingKeepsPartPaymentsAndCannotGoBelowThem() {
        val existing = entry("a", "Ravi", 500_00, paid = listOf(200_00)).copy(createdAt = 4)
        assertNotNull(LendForm.validate(LendInput(person = "Ravi", amount = "150", date = 20_000), existing).amount)
        val edited = LendForm.build(LendInput(person = "  Ravi   Kumar ", personId = "p-1", amount = "250", direction = Direction.I_OWE, date = 20_000, note = " n "), existing, "new", 9)!!
        assertEquals("a", edited.id)
        assertEquals("Ravi Kumar", edited.person)
        assertEquals("p-1", edited.personId)
        assertEquals(50_00L, edited.outstandingMinor)
        assertEquals(Direction.I_OWE, edited.direction)
        assertEquals("n", edited.note)
        assertEquals(4L, edited.createdAt)
        // An id that is not one of ours is dropped rather than stored.
        assertNull(LendForm.build(LendInput(person = "Ravi", personId = "../x", amount = "1", date = 1), null, "id", 0)!!.personId)
    }

    // ── File format ──

    @Test fun encodeThenDecodeGivesTheSameData() {
        val data = LendData(
            listOf(
                LendEntry(
                    id = "e-1", person = "Ravi Kumar", personId = "person-1", amountMinor = 1_500_00, direction = Direction.I_OWE, date = 20_000,
                    note = "Rent share\nNovember", dueDate = 20_030, settlements = listOf(Settlement("s-1", 500_00, 20_010, "UPI"), Settlement("s-2", 250_00, 20_012)),
                    createdAt = 1, updatedAt = 2,
                ),
                LendEntry(id = "e-2", person = "Anu", amountMinor = 1, date = 0),
            )
        )
        assertEquals(data, LendJson.decode(LendJson.encode(data)))
        assertEquals(LendData(), LendJson.decode(LendJson.encode(LendData())))
    }

    @Test fun decodeRejectsWhatIsNotALendFile() {
        assertNull(LendJson.decode(""))
        assertNull(LendJson.decode("garbage"))
        assertNull(LendJson.decode("[1,2,3]"))
        assertNull(LendJson.decode("{\"entries\":[]}"))
        assertNull(LendJson.decode("{\"v\":2,\"entries\":[]}"))
        assertNull(LendJson.decode("{\"v\":1,\"entries\":" + "[".repeat(10_000)))
    }

    @Test fun decodeDropsBrokenRowsAndClampsValues() {
        val text = """
            {"v":1,"entries":[
              {"id":"ok","person":"Ravi","amount":1000,"direction":"SIDEWAYS","date":20000,"dueDate":-7,"personId":"bad id!",
               "settlements":[
                 {"id":"s1","amount":400,"date":20001},
                 {"id":"s1","amount":100,"date":20001},
                 {"id":"s2","amount":700,"date":20002},
                 {"id":"s3","amount":-50,"date":20002},
                 {"id":"s4","amount":100},
                 {"id":"s5","amount":600,"date":20003,"note":"${"z".repeat(900)}"},
                 "junk"
               ]},
              {"id":"zero","person":"Nobody","amount":0,"date":20000},
              {"id":"neg","person":"Nobody","amount":-10,"date":20000},
              {"id":"ok","person":"Duplicate","amount":5,"date":20000},
              {"id":"noperson","person":"","amount":5,"date":20000},
              {"id":"nodate","person":"X","amount":5},
              {"person":"No id","amount":5,"date":20000},
              {"id":"huge","person":"Big","amount":99999999999999999,"date":20000,"settlements":"oops"},
              7, null, "x"
            ]}
        """.trimIndent()
        val data = LendJson.decode(text)!!
        assertEquals(listOf("ok", "huge"), data.entries.map { it.id })
        val ok = data.entries[0]
        assertEquals(Direction.OWED_TO_ME, ok.direction)
        assertNull(ok.dueDate)
        assertNull(ok.personId)
        // s1 (400) and s5 (600) fit inside the 1000; the repeat, the one that is too large and the broken ones are dropped.
        assertEquals(listOf("s1", "s5"), ok.settlements.map { it.id })
        assertEquals(LendMath.MAX_NOTE, ok.settlements[1].note.length)
        assertTrue(ok.isSettled)
        assertEquals(Money.MAX_MINOR, data.entries[1].amountMinor)
        assertTrue(data.entries[1].settlements.isEmpty())
    }

    @Test fun decodeKeepsAtMostTheLimitOfEntriesAndPartPayments() {
        val rows = (0 until LendMath.MAX_ENTRIES + 50).joinToString(",") { "{\"id\":\"e$it\",\"person\":\"P\",\"amount\":1,\"date\":1}" }
        assertEquals(LendMath.MAX_ENTRIES, LendJson.decode("{\"v\":1,\"entries\":[$rows]}")!!.entries.size)
        val parts = (0 until 500).joinToString(",") { "{\"id\":\"s$it\",\"amount\":1,\"date\":1}" }
        val one = LendJson.decode("{\"v\":1,\"entries\":[{\"id\":\"a\",\"person\":\"P\",\"amount\":100000,\"date\":1,\"settlements\":[$parts]}]}")!!
        assertEquals(LendMath.MAX_SETTLEMENTS, one.entries.single().settlements.size)
    }

    // ── Search and share text ──

    @Test fun searchLooksAtNamesAndNotes() {
        val list = listOf(entry("1", "Ravi", 1), entry("2", "Anu", 1).copy(note = "Goa trip"))
        assertEquals(listOf("1"), LendMath.search(list, "rav", 5).map { it.id })
        assertEquals(listOf("2"), LendMath.search(list, "GOA", 5).map { it.id })
        assertTrue(LendMath.search(list, "", 5).isEmpty())
    }

    @Test fun reminderMessageNamesThePersonAndTheAmount() {
        val ask = LendText.reminder("Ravi Kumar", 1_250_50, "₹", listOf("₹1,250.50 · 12 Nov 2026 · Dinner"))
        assertTrue(ask.startsWith("Hi Ravi,"))
        assertTrue(ask.contains("₹1,250.50 is pending"))
        assertTrue(ask.contains("• ₹1,250.50 · 12 Nov 2026 · Dinner"))
        assertTrue(ask.endsWith("Thank you!"))
        val owe = LendText.reminder("Anu", -300_00, "₹", emptyList())
        assertTrue(owe.contains("I owe you ₹300.00"))
        assertFalse(owe.contains("pending"))
        assertTrue(LendText.reminder("  ", 100, "₹", emptyList()).startsWith("Hi there,"))
        // At most ten lines are listed however many are passed.
        assertEquals(10, LendText.reminder("A", 1, "₹", List(40) { "line" }).lines().count { it.startsWith("• ") })
    }
}
