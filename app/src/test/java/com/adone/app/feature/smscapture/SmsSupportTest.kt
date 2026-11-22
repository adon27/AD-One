package com.adone.app.feature.smscapture

import com.adone.app.feature.smscapture.domain.AccountHints
import com.adone.app.feature.smscapture.domain.Candidate
import com.adone.app.feature.smscapture.domain.KnownTx
import com.adone.app.feature.smscapture.domain.KnownUpi
import com.adone.app.feature.smscapture.domain.ProposalStatus
import com.adone.app.feature.smscapture.domain.SmsCategories
import com.adone.app.feature.smscapture.domain.SmsConfidence
import com.adone.app.feature.smscapture.domain.SmsDirection.CREDIT
import com.adone.app.feature.smscapture.domain.SmsDirection.DEBIT
import com.adone.app.feature.smscapture.domain.SmsDirection
import com.adone.app.feature.smscapture.domain.SmsInstrument
import com.adone.app.feature.smscapture.domain.SmsMatcher
import com.adone.app.feature.smscapture.domain.SmsNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsSupportTest {
    // ───────────────────────── Category guess ─────────────────────────

    private fun key(who: String?, body: String = "", direction: SmsDirection = DEBIT) = SmsCategories.keyFor(direction, who, body)

    @Test fun merchantsMapToCategoryKeys() {
        assertEquals("food", key("SWIGGY"))
        assertEquals("food", key("zomato@hdfcbank"))
        assertEquals("food", key("ZOMATO LTD"))
        assertEquals("food", key("UBER EATS"))
        assertEquals("groceries", key("SWIGGY INSTAMART"))
        assertEquals("groceries", key("BLINKIT"))
        assertEquals("transport", key("UBER INDIA"))
        assertEquals("transport", key("OLA"))
        assertEquals("transport", key("IRCTC"))
        assertEquals("transport", key("irctc.cf@hdfcbank"))
        assertEquals("shopping", key("AMAZON"))
        assertEquals("shopping", key("AMAZONPAYINDIA"))
        assertEquals("shopping", key("FLIPKART INTERNET"))
        assertEquals("entertainment", key("NETFLIX.COM"))
        assertEquals("utilities", key("AIRTEL"))
        assertEquals("health", key("APOLLO PHARMACY"))
        assertEquals("travel", key("MAKEMYTRIP"))
        assertEquals("housing", key("LANDLORD RENT"))
        assertEquals("education", key("UDEMY"))
    }

    @Test fun shortTokensMustStandAlone() {
        assertNull(key("SOLAR PANELS"))       // not "ola"
        assertNull(key("CURRENT AFFAIRS"))    // not "rent"
        assertNull(key("RAJESH KUMAR"))
        assertNull(key(null))
        assertNull(key(""))
    }

    @Test fun bodyIsOnlyUsedForGenericWords() {
        // The bank's own product name must not decide the category.
        assertNull(key(null, "INR 500 spent on Amazon Pay ICICI Card XX1234"))
        assertEquals("transport", key(null, "Rs 2,000 spent on card XX1234 for FUEL"))
    }

    @Test fun moneyReceivedIsOnlyEverSalaryOrInterest() {
        assertEquals(SmsCategories.SALARY, key("ACME LTD", "credited towards SALARY OCT", CREDIT))
        assertEquals(SmsCategories.SALARY, key(null, "NEFT Cr SAL NOV26", CREDIT))
        assertEquals(SmsCategories.INVESTMENTS, key(null, "Interest of Rs 312 credited", CREDIT))
        assertNull(key("AMAZON", "Refund of Rs 499 credited", CREDIT))
        assertNull(key("SWIGGY", "", CREDIT))
    }

    private val categories = listOf(
        SmsCategories.Option("default-expense-food", "Food & Dining", false),
        SmsCategories.Option("default-expense-transport", "Transport", false),
        SmsCategories.Option("default-expense-shopping", "Shopping", false),
        SmsCategories.Option("default-income-salary", "Salary", true),
        SmsCategories.Option("default-income-other", "Other income", true),
    )

    @Test fun pickUsesOnlyExistingCategoriesOfTheRightKind() {
        assertEquals("default-expense-food", SmsCategories.pick("food", DEBIT, categories))
        assertEquals("default-expense-transport", SmsCategories.pick("transport", DEBIT, categories))
        assertEquals("default-income-salary", SmsCategories.pick(SmsCategories.SALARY, CREDIT, categories))
        // No such category: no guess, never a new one.
        assertNull(SmsCategories.pick("groceries", DEBIT, categories))
        assertNull(SmsCategories.pick("food", DEBIT, emptyList()))
        assertNull(SmsCategories.pick(null, DEBIT, categories))
        assertNull(SmsCategories.pick("no-such-key", DEBIT, categories))
        // An expense key never lands on an income category and the other way round.
        assertNull(SmsCategories.pick("food", CREDIT, categories))
        assertNull(SmsCategories.pick(SmsCategories.SALARY, DEBIT, categories))
    }

    @Test fun pickFindsRenamedCategoriesByName() {
        val mine = listOf(
            SmsCategories.Option("a", "Eating out / restaurants", false), SmsCategories.Option("b", "Monthly wages", true),
            SmsCategories.Option("c", "Bills", false), SmsCategories.Option("d", "Restaurant income", true),
        )
        assertEquals("a", SmsCategories.pick("food", DEBIT, mine))
        assertEquals("b", SmsCategories.pick(SmsCategories.SALARY, CREDIT, mine))
        assertEquals("c", SmsCategories.pick("utilities", DEBIT, mine))
        assertNull(SmsCategories.pick("shopping", DEBIT, mine))
    }

    // ───────────────────────── Account hints ─────────────────────────

    @Test fun hintKeys() {
        assertEquals("1234", AccountHints.key("1234"))
        assertEquals("1234", AccountHints.key("XX1234"))
        assertEquals("6789", AccountHints.key("123456789"))
        assertEquals("123", AccountHints.key("123"))
        assertEquals(AccountHints.NONE, AccountHints.key(null))
        assertEquals(AccountHints.NONE, AccountHints.key(""))
        assertEquals(AccountHints.NONE, AccountHints.key("XX"))
        assertEquals(AccountHints.NONE, AccountHints.key("7"))
    }

    @Test fun accountNamedAfterItsNumberIsSuggested() {
        val accounts = listOf("a1" to "HDFC Savings 1234", "a2" to "ICICI Card", "a3" to "SBI 005678")
        assertEquals("a1", AccountHints.suggest("1234", accounts))
        assertEquals("a3", AccountHints.suggest("5678", accounts))
        assertNull(AccountHints.suggest("9999", accounts))
        assertNull(AccountHints.suggest(null, accounts))
        assertNull(AccountHints.suggest("12", accounts))
        assertNull(AccountHints.suggest("1234", emptyList()))
        // Two accounts fit: no guess.
        assertNull(AccountHints.suggest("1234", accounts + ("a4" to "Old 1234")))
    }

    // ───────────────────────── Note ─────────────────────────

    @Test fun noteHoldsPartyAndReferenceOnly() {
        assertEquals("AMAZON · Ref 431234567890", SmsNote.build("AMAZON", "431234567890", DEBIT, SmsInstrument.UPI))
        assertEquals("AMAZON", SmsNote.build(" AMAZON ", null, DEBIT, SmsInstrument.CARD))
        assertEquals("Card spend", SmsNote.build(null, null, DEBIT, SmsInstrument.CARD))
        assertEquals("UPI credit · Ref 4312", SmsNote.build("", "4312", CREDIT, SmsInstrument.UPI))
        assertEquals("Bank debit", SmsNote.build("  ", " ", DEBIT, SmsInstrument.ACCOUNT))
        assertEquals("Wallet top-up", SmsNote.build(null, null, CREDIT, SmsInstrument.WALLET))
        assertEquals(200, SmsNote.build("x".repeat(500), "y".repeat(500), DEBIT, SmsInstrument.UPI).length)
    }

    // ───────────────────────── Duplicates ─────────────────────────

    private fun c(
        key: String, amount: Long = 500_00, date: Long = 100, direction: SmsDirection = DEBIT, ref: String? = null,
        confidence: SmsConfidence = SmsConfidence.HIGH, personal: Boolean = false,
    ) = Candidate(key, direction, amount, date, ref, confidence, personal)

    private fun statuses(items: List<Candidate>, added: Set<String> = emptySet(), known: List<KnownTx> = emptyList(), upi: List<KnownUpi> = emptyList()) =
        SmsMatcher.classify(items, added, known, upi).map { it.status }

    @Test fun nothingKnownMeansEverythingIsNew() {
        assertEquals(listOf(ProposalStatus.NEW, ProposalStatus.NEW), statuses(listOf(c("a"), c("b", amount = 700_00))))
        assertTrue(SmsMatcher.classify(emptyList(), emptySet(), emptyList(), emptyList()).isEmpty())
    }

    @Test fun aKeyThatWasAddedBeforeIsAlreadyAdded_alsoWhenItsTransactionWasDeleted() {
        // The repository passes the keys of live and deleted transactions alike.
        assertEquals(listOf(ProposalStatus.ADDED, ProposalStatus.NEW), statuses(listOf(c("a"), c("b", amount = 9_00)), added = setOf("a")))
    }

    @Test fun sameAmountWithinADayIsADuplicate() {
        val known = listOf(KnownTx(500_00, 101, DEBIT, fromUpi = false, smsKey = null))
        assertEquals(listOf(ProposalStatus.DUPLICATE), statuses(listOf(c("a", date = 100)), known = known))
        assertEquals(listOf(ProposalStatus.DUPLICATE), statuses(listOf(c("a", date = 102)), known = known))
        assertEquals(listOf(ProposalStatus.NEW), statuses(listOf(c("a", date = 103)), known = known))
        assertEquals(listOf(ProposalStatus.NEW), statuses(listOf(c("a", date = 101, amount = 500_01)), known = known))
    }

    @Test fun anExpenseDoesNotAnswerACredit_butATransferAnswersBoth() {
        val expense = listOf(KnownTx(500_00, 100, DEBIT, false, null))
        assertEquals(listOf(ProposalStatus.NEW), statuses(listOf(c("a", direction = CREDIT)), known = expense))
        val transfer = listOf(KnownTx(500_00, 100, null, false, null))
        assertEquals(listOf(ProposalStatus.DUPLICATE), statuses(listOf(c("a", direction = CREDIT)), known = transfer))
        assertEquals(listOf(ProposalStatus.DUPLICATE), statuses(listOf(c("a", direction = DEBIT)), known = transfer))
    }

    @Test fun oneExistingTransactionAnswersOneMessageOnly() {
        // Two Rs 20 teas on one day, one already entered by hand: one duplicate, one new.
        val known = listOf(KnownTx(20_00, 100, DEBIT, false, null))
        val result = statuses(listOf(c("a", amount = 20_00), c("b", amount = 20_00)), known = known)
        assertEquals(listOf(ProposalStatus.DUPLICATE, ProposalStatus.NEW), result)
    }

    @Test fun exactDayIsPreferredOverTheDayNextToIt() {
        val known = listOf(KnownTx(20_00, 99, DEBIT, false, null), KnownTx(20_00, 100, DEBIT, true, null))
        val m = SmsMatcher.classify(listOf(c("a", amount = 20_00, date = 100)), emptySet(), known, emptyList()).single()
        assertEquals(ProposalStatus.DUPLICATE, m.status)
        assertTrue(m.reason!!.contains("Scan & Pay"))
    }

    @Test fun scanAndPayReferenceIsADuplicateOnlyWhenThatPaymentWasLogged() {
        val item = listOf(c("a", ref = "431234567890", amount = 77_00))
        assertEquals(listOf(ProposalStatus.DUPLICATE), statuses(item, upi = listOf(KnownUpi(listOf("", "431234567890"), logged = true))))
        assertEquals(listOf(ProposalStatus.DUPLICATE), statuses(listOf(c("a", ref = "abc123def456")), upi = listOf(KnownUpi(listOf("ABC123DEF456"), true))))
        assertEquals(listOf(ProposalStatus.NEW), statuses(item, upi = listOf(KnownUpi(listOf("431234567890"), logged = false))))
        assertEquals(listOf(ProposalStatus.NEW), statuses(item, upi = listOf(KnownUpi(listOf("999999999999"), logged = true))))
    }

    @Test fun personalNumbersAreNeverNew() {
        val result = SmsMatcher.classify(listOf(c("a", personal = true, confidence = SmsConfidence.LOW)), emptySet(), emptyList(), emptyList()).single()
        assertEquals(ProposalStatus.PERSONAL, result.status)
        assertTrue(result.reason!!.contains("personal number"))
        // Already added wins: the user chose to add it.
        assertEquals(listOf(ProposalStatus.ADDED), statuses(listOf(c("a", personal = true)), added = setOf("a")))
    }

    @Test fun twoMessagesWithOneReferenceAreOneTransaction() {
        val result = statuses(listOf(c("a", ref = "431234567890"), c("b", ref = "431234567890"), c("c", ref = "431234567890", direction = CREDIT)))
        assertEquals(listOf(ProposalStatus.NEW, ProposalStatus.DUPLICATE, ProposalStatus.NEW), result)
    }

    @Test fun aMerchantCopyOfABankMessageIsTheDuplicate_whicheverCameFirst() {
        val bank = c("bank", amount = 349_00)
        val shop = c("shop", amount = 349_00, confidence = SmsConfidence.MEDIUM)
        assertEquals(listOf(ProposalStatus.DUPLICATE, ProposalStatus.NEW), statuses(listOf(shop, bank)))
        assertEquals(listOf(ProposalStatus.NEW, ProposalStatus.DUPLICATE), statuses(listOf(bank, shop)))
        // Two bank messages of the same amount on one day are two payments.
        assertEquals(listOf(ProposalStatus.NEW, ProposalStatus.NEW), statuses(listOf(bank, c("bank2", amount = 349_00))))
    }

    @Test fun afterAdding_aSecondEqualPaymentIsStillNew() {
        // "a" was added and now exists in Finance with its key; "b" is another payment of the same amount.
        val known = listOf(KnownTx(20_00, 100, DEBIT, false, smsKey = "a"))
        val result = statuses(listOf(c("a", amount = 20_00), c("b", amount = 20_00)), added = setOf("a"), known = known)
        assertEquals(listOf(ProposalStatus.ADDED, ProposalStatus.NEW), result)
    }

    @Test fun runningTwiceAddsNothingTheSecondTime() {
        val items = listOf(c("a", amount = 10_00), c("b", amount = 20_00), c("c", amount = 30_00, personal = true))
        val first = statuses(items)
        val toAdd = items.filterIndexed { i, _ -> first[i] == ProposalStatus.NEW }
        assertEquals(listOf("a", "b"), toAdd.map { it.key })
        val known = toAdd.map { KnownTx(it.amountMinor, it.date, it.direction, false, it.key) }
        val second = statuses(items, added = toAdd.map { it.key }.toSet(), known = known)
        assertEquals(listOf(ProposalStatus.ADDED, ProposalStatus.ADDED, ProposalStatus.PERSONAL), second)
        assertTrue(items.filterIndexed { i, _ -> second[i] == ProposalStatus.NEW }.isEmpty())
    }
}
