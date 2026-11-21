package com.adone.app.feature.receipts

import com.adone.app.feature.receipts.domain.Confidence
import com.adone.app.feature.receipts.domain.Gstin
import com.adone.app.feature.receipts.domain.ItemDraft
import com.adone.app.feature.receipts.domain.ReceiptDraft
import com.adone.app.feature.receipts.domain.ReceiptFields
import com.adone.app.feature.receipts.domain.ReceiptForm
import com.adone.app.feature.receipts.domain.ReceiptMath
import com.adone.app.feature.receipts.domain.ReceiptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReceiptFormTest {
    private val today = LocalDate.of(2026, 11, 21).toEpochDay()

    // ── GSTIN ──

    @Test fun gstinCheckDigit() {
        assertEquals('V', Gstin.checkChar("27AAPFU0939F1Z"))
        assertTrue(Gstin.isValid("27AAPFU0939F1ZV"))
        assertTrue(Gstin.isValid("29AABCR1718E1ZL"))
        assertFalse(Gstin.isValid("27AAPFU0939F1ZX"))
        assertFalse(Gstin.isValid("27AAPFU0939F1Z"))
        assertFalse(Gstin.isValid(""))
        assertNull(Gstin.checkChar("27aapfu0939f1z"))
        assertNull(Gstin.checkChar("short"))
    }

    @Test fun gstinFormat() {
        assertTrue(Gstin.isWellFormed("27AAPFU0939F1ZX"))
        assertFalse(Gstin.isWellFormed("27AAPFU0939F1YV"))
        assertFalse(Gstin.isWellFormed("2AAAPFU0939F1ZV"))
        assertFalse(Gstin.isWellFormed("27AAPFU0939F1ZVV"))
    }

    @Test fun gstinOcrRepairInTheRightPositions() {
        // O for 0 and S for 5 where digits belong, 0 for O and 1 for I where letters belong.
        assertEquals(Gstin.Match("27AAPFU0939F1ZV", true), Gstin.normalize("27AAPFUO939F1ZV"))
        assertEquals(Gstin.Match("27AAPFU0939F1ZV", true), Gstin.normalize("Z7AAPFU0939F1ZV"))
        assertEquals(Gstin.Match("29AABCR1718E1ZL", true), Gstin.normalize("29AABCRI7I8E1ZL"))
        assertEquals(Gstin.Match("19AAACH7409R1ZY", true), Gstin.normalize("I9AAACH74O9R1ZY"))
        assertEquals(Gstin.Match("24AAKCS9876P2Z6", true), Gstin.normalize("24AAKC59876P2Z6"))
        assertEquals(Gstin.Match("27AAPFU0939F1ZV", true), Gstin.normalize("27AAPFU0939F12V"))
        // Entity code misread (I for 1): only accepted because the check digit then validates.
        assertEquals(Gstin.Match("27AAPFU0939F1ZV", true), Gstin.normalize("27AAPFU0939FIZV"))
    }

    @Test fun gstinThatCannotBeRepaired() {
        assertNull(Gstin.normalize("CONGRATULATIONS"))
        assertNull(Gstin.normalize("123456789012345"))
        assertNull(Gstin.normalize("27AAPFU0939F1Z"))
        assertEquals(Gstin.Match("27AAPFU0939F1ZX", false), Gstin.normalize("27AAPFU0939F1ZX"))
    }

    @Test fun gstinFindInLine() {
        assertEquals("27AAPFU0939F1ZV", Gstin.find("GSTIN : 27AAPFU0939F1ZV")?.value)
        assertEquals("27AAPFU0939F1ZV", Gstin.find("gst no 27aapfu 0939f 1zv")?.value)
        assertEquals("27AAPFU0939F1ZV", Gstin.find("Our GST 27AAPFU0939F1ZV, thanks")?.value)
        assertNull(Gstin.find("Phone 9876543210"))
        assertNull(Gstin.find("CGST 2.5% 12.50"))
        assertNull(Gstin.find(""))
    }

    // ── Arithmetic ──

    @Test fun balanceWhenItemsTaxAndDiscountAddUp() {
        assertEquals(ReceiptMath.Balance.Balanced(105000), ReceiptMath.check(100000, 0, 10000, 5000, 105000))
        // Within one rupee: round-off.
        assertEquals(ReceiptMath.Balance.Balanced(82137), ReceiptMath.check(74500, 74500, 7637, 0, 82100))
        assertEquals(ReceiptMath.Balance.Balanced(10000), ReceiptMath.check(10000, 0, 0, 0, 10100))
    }

    @Test fun balanceMismatch() {
        assertEquals(ReceiptMath.Balance.Mismatch(10000, 101), ReceiptMath.check(10000, 0, 0, 0, 10101))
        assertEquals(ReceiptMath.Balance.Mismatch(11000, -3000), ReceiptMath.check(10000, 0, 1000, 0, 8000))
    }

    @Test fun balanceWhenTaxIsIncludedInPrices() {
        assertEquals(ReceiptMath.Balance.TaxIncluded(100100), ReceiptMath.check(100100, 0, 4770, 0, 100100))
    }

    @Test fun balanceUsesSubtotalWhenThereAreNoItems() {
        assertEquals(ReceiptMath.Balance.Balanced(11800), ReceiptMath.check(null, 10000, 1800, 0, 11800))
        assertEquals(ReceiptMath.Balance.NothingToCheck, ReceiptMath.check(null, 0, 1800, 0, 11800))
        assertEquals(ReceiptMath.Balance.NothingToCheck, ReceiptMath.check(0, 0, 0, 0, 0))
    }

    @Test fun lineAmountRounds() {
        assertEquals(5000L, ReceiptMath.lineAmount(1.25, 4000))
        assertEquals(10040L, ReceiptMath.lineAmount(1.255, 8000))
        assertEquals(0L, ReceiptMath.lineAmount(3.0, 0))
        assertEquals(33L, ReceiptMath.lineAmount(0.333, 100))
    }

    // ── Form validation ──

    private val valid = ReceiptDraft(
        merchant = "Freshmart", date = today, total = "543.00",
        items = listOf(ItemDraft("a", "Atta", "1", "265.00", "265.00"), ItemDraft("b", "Butter", "2", "", "278")),
    )

    @Test fun validDraftPasses() {
        assertTrue(ReceiptForm.validate(valid, today).ok)
        assertTrue(ReceiptForm.validate(valid.copy(items = emptyList(), gstin = "27aapfu0939f1zv", phone = "080-41234567"), today).ok)
    }

    @Test fun requiredFields() {
        val e = ReceiptForm.validate(ReceiptDraft(), today)
        assertNotNull(e.merchant)
        assertNotNull(e.date)
        assertNotNull(e.total)
        assertFalse(e.ok)
        assertNotNull(ReceiptForm.validate(valid.copy(merchant = "   "), today).merchant)
        assertNotNull(ReceiptForm.validate(valid.copy(total = "0"), today).total)
        assertNotNull(ReceiptForm.validate(valid.copy(total = "12.345"), today).total)
    }

    @Test fun dateCannotBeInTheFuture() {
        assertNull(ReceiptForm.validate(valid.copy(date = today), today).date)
        assertNotNull(ReceiptForm.validate(valid.copy(date = today + 1), today).date)
    }

    @Test fun optionalFieldsAreCheckedWhenFilled() {
        val e = ReceiptForm.validate(
            valid.copy(gstin = "27AAPFU0939", phone = "abc", subtotal = "x", tax = "1.234", discount = "-", merchant = "m".repeat(81),
                address = "a".repeat(201), receiptNumber = "n".repeat(41), note = "n".repeat(301)),
            today,
        )
        assertNotNull(e.gstin)
        assertNotNull(e.phone)
        assertNotNull(e.subtotal)
        assertNotNull(e.tax)
        assertNotNull(e.discount)
        assertNotNull(e.merchant)
        assertNotNull(e.address)
        assertNotNull(e.receiptNumber)
        assertNotNull(e.note)
    }

    @Test fun gstinCheckDigitIsAWarningNotAnError() {
        assertNull(ReceiptForm.validate(valid.copy(gstin = "27AAPFU0939F1ZX"), today).gstin)
        assertNotNull(ReceiptForm.gstinWarning("27AAPFU0939F1ZX"))
        assertNull(ReceiptForm.gstinWarning("27aapfu0939f1zv"))
        assertNull(ReceiptForm.gstinWarning(""))
        assertNull(ReceiptForm.gstinWarning("not a gstin"))
    }

    @Test fun itemValidation() {
        assertTrue(ReceiptForm.validateItem("Tea", "2", "10", "20").ok)
        assertTrue(ReceiptForm.validateItem("Free sample", "1", "", "0").ok)
        assertNotNull(ReceiptForm.validateItem("", "1", "", "5").name)
        assertNotNull(ReceiptForm.validateItem("x".repeat(81), "1", "", "5").name)
        assertNotNull(ReceiptForm.validateItem("Tea", "0", "", "5").quantity)
        assertNotNull(ReceiptForm.validateItem("Tea", "", "", "5").quantity)
        assertNotNull(ReceiptForm.validateItem("Tea", "1.2345", "", "5").quantity)
        assertNotNull(ReceiptForm.validateItem("Tea", "1", "abc", "5").unitPrice)
        assertNotNull(ReceiptForm.validateItem("Tea", "1", "", "").amount)
        assertNotNull(ReceiptForm.validate(valid.copy(items = listOf(ItemDraft("a", "", "1", "", "5"))), today).items)
    }

    @Test fun quantityTextAndParsing() {
        assertEquals("1", ReceiptForm.quantityText(1.0))
        assertEquals("1.25", ReceiptForm.quantityText(1.25))
        assertEquals("0.333", ReceiptForm.quantityText(1.0 / 3))
        assertEquals("1", ReceiptForm.quantityText(0.0))
        assertEquals("1", ReceiptForm.quantityText(Double.NaN))
        assertEquals(1.25, ReceiptForm.parseQuantity(" 1.25 ")!!, 0.0)
        assertEquals(0.5, ReceiptForm.parseQuantity(".5")!!, 0.0)
        assertNull(ReceiptForm.parseQuantity("0"))
        assertNull(ReceiptForm.parseQuantity("-1"))
        assertNull(ReceiptForm.parseQuantity("1e5"))
        assertNull(ReceiptForm.parseQuantity("9999999"))
    }

    @Test fun balanceOfADraft() {
        assertEquals(ReceiptMath.Balance.Balanced(54300), ReceiptForm.balance(valid))
        assertTrue(ReceiptForm.balance(valid.copy(total = "600")) is ReceiptMath.Balance.Mismatch)
        assertEquals(ReceiptMath.Balance.NothingToCheck, ReceiptForm.balance(ReceiptDraft(total = "100")))
        assertEquals(54300L, ReceiptForm.itemsTotal(valid.items))
    }

    @Test fun draftFromParsedReceiptFlagsWhatNeedsChecking() {
        val parsed = ReceiptParser.parseText("KIRANA\nSugar 1kg   45.00\nTea   2   60.00   120.00\nDate: 25/12/2026", today)
        var n = 0
        val (draft, flags) = ReceiptForm.fromParsed(parsed, today) { "k${n++}" }
        assertEquals("KIRANA", draft.merchant)
        assertEquals(listOf("k0", "k1"), draft.items.map { it.key })
        assertEquals(listOf("45.00", "120.00"), draft.items.map { it.amount })
        assertEquals(listOf("1", "2"), draft.items.map { it.quantity })
        assertEquals("165.00", draft.total)
        // Future date falls back to today and is flagged.
        assertEquals(today, draft.date)
        assertEquals(Confidence.GUESSED, flags[ReceiptFields.DATE])
        assertEquals(Confidence.GUESSED, flags[ReceiptFields.TOTAL])
        assertEquals(Confidence.MISSING, flags[ReceiptFields.GSTIN])
        assertFalse(flags.containsKey(ReceiptFields.MERCHANT))
        assertTrue(ReceiptForm.validate(draft, today).ok)
    }

    @Test fun draftFromEmptyParseIsEmptyAndFlagged() {
        val (draft, flags) = ReceiptForm.fromParsed(ReceiptParser.parseText("", today), today) { "k" }
        assertEquals("", draft.merchant)
        assertEquals("", draft.total)
        assertEquals(today, draft.date)
        assertTrue(draft.items.isEmpty())
        assertEquals(Confidence.MISSING, flags[ReceiptFields.MERCHANT])
        assertEquals(Confidence.MISSING, flags[ReceiptFields.TOTAL])
    }

    // ── Search ──

    @Test fun searchMatchesMerchantItemsAndGstin() {
        val items = listOf("Amul Butter 100g", "Tata Salt")
        assertTrue(ReceiptForm.matches("", "Freshmart", "", "", items))
        assertTrue(ReceiptForm.matches("fresh", "Freshmart", "", "", items))
        assertTrue(ReceiptForm.matches("BUTTER", "Freshmart", "", "", items))
        assertTrue(ReceiptForm.matches("29aab", "Freshmart", "29AABCR1718E1ZL", "", items))
        assertTrue(ReceiptForm.matches("fresh salt", "Freshmart", "", "", items))
        assertTrue(ReceiptForm.matches("4512", "Freshmart", "", "FM/004512", items))
        assertFalse(ReceiptForm.matches("fresh ghee", "Freshmart", "", "", items))
        assertFalse(ReceiptForm.matches("zzz", "Freshmart", "", "", emptyList()))
    }
}
