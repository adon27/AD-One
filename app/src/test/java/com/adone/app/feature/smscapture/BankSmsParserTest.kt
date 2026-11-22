package com.adone.app.feature.smscapture

import com.adone.app.feature.smscapture.domain.BankSmsParser
import com.adone.app.feature.smscapture.domain.ParsedSms
import com.adone.app.feature.smscapture.domain.SenderKind
import com.adone.app.feature.smscapture.domain.SmsCategories
import com.adone.app.feature.smscapture.domain.SmsConfidence
import com.adone.app.feature.smscapture.domain.SmsDirection.CREDIT
import com.adone.app.feature.smscapture.domain.SmsDirection.DEBIT
import com.adone.app.feature.smscapture.domain.SmsDirection
import com.adone.app.feature.smscapture.domain.SmsInstrument
import com.adone.app.feature.smscapture.domain.SmsKey
import com.adone.app.feature.smscapture.domain.SmsSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random

/**
 * Sample messages are written in the layouts Indian banks use, with invented names, numbers and references.
 * Every message is "received" on 12 Nov 2026, 10:20 IST unless a test says otherwise.
 */
class BankSmsParserTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun millis(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atTime(10, 20).atZone(zone).toInstant().toEpochMilli()
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private val received = millis(2026, 11, 12)
    private val today = day(2026, 11, 12)

    private fun parse(sender: String?, body: String?): ParsedSms? = BankSmsParser.parse(sender, body, received, zone)

    /** Parses and checks the fields every sample states; returns the result for further checks. */
    private fun check(
        sender: String, body: String, direction: SmsDirection, amountMinor: Long, hint: String?, party: String?, reference: String?,
        date: Long = today,
    ): ParsedSms {
        val p = parse(sender, body)
        assertNotNull("not recognised: $body", p)
        p!!
        assertEquals("direction: $body", direction, p.direction)
        assertEquals("amount: $body", amountMinor, p.amountMinor)
        assertEquals("currency: $body", "INR", p.currency)
        assertEquals("account hint: $body", hint, p.accountHint)
        assertEquals("counterparty: $body", party, p.counterparty)
        assertEquals("reference: $body", reference, p.reference)
        assertEquals("date: $body", date, p.dateEpochDay)
        assertFalse(p.fromPersonalNumber)
        return p
    }

    private fun rejected(body: String, sender: String = "VM-HDFCBK") = assertNull("should not be a transaction: $body", parse(sender, body))

    // ───────────────────────── HDFC ─────────────────────────

    @Test fun hdfc_upiDebitToVpa() {
        val p = check("VM-HDFCBK", "Rs.500.00 debited from A/c XX1234 on 12Nov26 to VPA abc@okbank (UPI Ref No 412345678901)",
            DEBIT, 500_00, "1234", "abc@okbank", "412345678901")
        assertEquals(SmsInstrument.UPI, p.instrument)
        assertEquals(SmsConfidence.HIGH, p.confidence)
        assertEquals("HDFC Bank", p.bank)
    }

    @Test fun hdfc_sentToName() {
        check("JD-HDFCBK-S", "Sent Rs.250 from HDFC Bank A/C x1234 to RAVI KUMAR on 12/11/26. Ref 412345678902",
            DEBIT, 250_00, "1234", "RAVI KUMAR", "412345678902")
    }

    @Test fun hdfc_amtSent_dateWithoutYear() {
        val p = check("VM-HDFCBK", "Amt Sent Rs.500.00 From HDFC Bank A/C *1234 To RAJESH KUMAR On 12/11 Ref 431234567890 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
            DEBIT, 500_00, "1234", "RAJESH KUMAR", "431234567890")
        assertEquals(SmsInstrument.UPI, p.instrument)
    }

    @Test fun hdfc_upiCredit() {
        check("VM-HDFCBK", "Rs.1500.00 credited to a/c XXXXXX1234 on 12-11-26 by a/c linked to VPA rajesh@okaxis (UPI Ref No 431234567891).",
            CREDIT, 1500_00, "1234", "rajesh@okaxis", "431234567891")
    }

    @Test fun hdfc_creditCardSpend_isoDate() {
        val p = check("AD-HDFCBK", "Rs.1,299.00 spent on HDFC Bank Card x1234 at AMAZON on 2026-11-12:10:15:22. Not you? To Block+Reissue Call 18002586161/SMS BLOCK CC 1234 to 7308080808",
            DEBIT, 1299_00, "1234", "AMAZON", null)
        assertEquals(SmsInstrument.CARD, p.instrument)
        assertEquals("shopping", p.categoryKey)
    }

    @Test fun hdfc_cardTxnWording_isMediumConfidence() {
        val p = check("VM-HDFCBK", "Txn Rs.2,450.00 On HDFC Bank Card 1234 At RELIANCE DIGITAL by UPI 431234567892 On 12-11",
            DEBIT, 2450_00, "1234", "RELIANCE DIGITAL", "431234567892")
        assertEquals(SmsConfidence.MEDIUM, p.confidence)
        assertEquals("shopping", p.categoryKey)
    }

    @Test fun hdfc_debitCardSpend() {
        val p = check("VM-HDFCBK", "Rs.640.00 spent on HDFC Bank Debit Card xx4321 at BIG BASKET on 12-11-26. Not you? Call 18002586161",
            DEBIT, 640_00, "4321", "BIG BASKET", null)
        assertEquals("groceries", p.categoryKey)
    }

    @Test fun hdfc_atmWithdrawal() {
        val p = check("VM-HDFCBK", "Rs.5,000 withdrawn from HDFC Bank A/c XX1234 at ATM on 12-11-26. Avl bal Rs.20,000.00. Not you? Call 18002586161",
            DEBIT, 5000_00, "1234", "ATM withdrawal", null)
        assertEquals(20_000_00L, p.balanceMinor)
        assertNull(p.categoryKey)
    }

    @Test fun hdfc_salaryCredit() {
        val p = check("VM-HDFCBK", "Update! INR 85,000.00 deposited in HDFC Bank A/c XX1234 on 30-OCT-26 for Salary OCT26. Avl bal INR 1,05,000.00. Cheque deposits in A/C are subject to clearing",
            CREDIT, 85_000_00, "1234", "Salary", null, date = day(2026, 10, 30))
        assertEquals(SmsCategories.SALARY, p.categoryKey)
        assertEquals(1_05_000_00L, p.balanceMinor)
    }

    @Test fun hdfc_impsCredit() {
        check("VM-HDFCBK", "IMPS Credit: Rs 10,000.00 credited to A/c XX1234 from MEENA SHARMA. IMPS Ref no 631234567890. -HDFC Bank",
            CREDIT, 10_000_00, "1234", "MEENA SHARMA", "631234567890")
    }

    @Test fun hdfc_rtgsCredit() {
        check("VM-HDFCBK", "RTGS credit of Rs 2,50,000.00 to your A/c XX1234 from ACME CORP on 12-11-26. UTR HDFCR52026111212345678",
            CREDIT, 2_50_000_00, "1234", "ACME CORP", "HDFCR52026111212345678")
    }

    @Test fun hdfc_loanEmiDebit_isNotMistakenForALoanOffer() {
        check("VM-HDFCBK", "Rs.8,450.00 debited from A/c XX1234 on 05-11-26 towards Loan EMI for Loan A/c XX9876. Avl Bal Rs.14,200.00 -HDFC Bank",
            DEBIT, 8450_00, "1234", "Loan EMI", null, date = day(2026, 11, 5))
    }

    @Test fun hdfc_executedMandateIsADebit() {
        check("VM-HDFCBK", "Rs.499.00 debited from A/c XX1234 on 12-11-26 for UPI Mandate NETFLIX. UPI Ref 431234567812 -HDFC Bank",
            DEBIT, 499_00, "1234", null, "431234567812")
    }

    // ───────────────────────── ICICI ─────────────────────────

    @Test fun icici_creditCardSpend_limitIsNotTheAmount() {
        val p = check("AD-ICICIB", "INR 1,299.00 spent on ICICI Bank Card XX1234 on 12-Nov-26 at AMAZON. Avl Lmt: INR 1,00,000.00. To dispute call 18002662/SMS BLOCK 1234 to 9215676766",
            DEBIT, 1299_00, "1234", "AMAZON", null)
        assertNull(p.balanceMinor)
        assertEquals(SmsInstrument.CARD, p.instrument)
    }

    @Test fun icici_upiDebit_payeeNamedAfterSemicolon() {
        check("AD-ICICIB", "ICICI Bank Acct XX123 debited for Rs 500.00 on 12-Nov-26; RAJESH KUMAR credited. UPI:431234567893. Call 18002662 for dispute. SMS BLOCK 123 to 9215676766.",
            DEBIT, 500_00, "123", "RAJESH KUMAR", "431234567893")
    }

    @Test fun icici_upiCredit() {
        check("CP-ICICIT-T", "Dear Customer, Acct XX123 is credited with Rs 2,000.00 on 12-Nov-26 from RAJESH KUMAR. UPI:431234567894-ICICI Bank.",
            CREDIT, 2000_00, "123", "RAJESH KUMAR", "431234567894")
    }

    @Test fun icici_neftCredit() {
        val p = check("AD-ICICIB", "INR 25,000.00 credited to your A/c XX1234 on 12-11-26 by NEFT from ACME CORP (Ref HDFCN26316123456). Avl Bal INR 50,000.00 - ICICI Bank",
            CREDIT, 25_000_00, "1234", "ACME CORP", "HDFCN26316123456")
        assertEquals(50_000_00L, p.balanceMinor)
    }

    @Test fun icici_neftCredit_infoField() {
        check("AD-ICICIB", "ICICI Bank Acct XX123 credited with Rs 40,000.00 on 12-Nov-26. Info: NEFT-CITIN26316123457-GLOBEX LTD. Avl Bal Rs 90,000.00",
            CREDIT, 40_000_00, "123", "GLOBEX LTD", "CITIN26316123457")
    }

    @Test fun icici_cardBillPaidOnCard() {
        val p = check("AD-ICICIB", "Rs 1,180.00 spent on ICICI Bank Card XX1234 on 12-Nov-26 at AIRTEL. Avl Lmt: Rs 98,820.00.",
            DEBIT, 1180_00, "1234", "AIRTEL", null)
        assertEquals("utilities", p.categoryKey)
    }

    // ───────────────────────── SBI ─────────────────────────

    @Test fun sbi_upiDebit_amountWithoutCurrency() {
        val p = check("JD-SBIUPI", "Dear UPI user A/C X1234 debited by 500.0 on date 12Nov26 trf to RAMESH STORES Refno 431234567895. If not u? call 1800111109. -SBI",
            DEBIT, 500_00, "1234", "RAMESH STORES", "431234567895")
        assertEquals(SmsConfidence.HIGH, p.confidence)
        assertEquals("SBI", p.bank)
    }

    @Test fun sbi_credit() {
        check("VM-SBIINB", "Dear SBI User, your A/c X1234-credited by Rs.5000 on 12Nov26 transfer from SURESH PATEL Ref No 431234567896 -SBI",
            CREDIT, 5000_00, "1234", "SURESH PATEL", "431234567896")
    }

    @Test fun sbi_upiCredit_noSpaces() {
        check("JD-SBIUPI", "Dear SBI UPI User, ur A/cX1234 credited by Rs300 on 12Nov26 (Ref no 431234567813)",
            CREDIT, 300_00, "1234", null, "431234567813")
    }

    @Test fun sbi_atm() {
        val p = check("AD-ATMSBI", "Dear Customer, Rs.2000 withdrawn at SBI ATM S1AB000123 from A/cX1234 on 12Nov26 Transaction Number 1234. Available balance Rs.10,500.00",
            DEBIT, 2000_00, "1234", "ATM withdrawal", null)
        assertEquals(10_500_00L, p.balanceMinor)
    }

    @Test fun sbi_cardSpend() {
        val p = check("VM-SBICRD", "Rs.1,299.00 spent on your SBI Credit Card ending 1234 at AMAZON PAY INDIA on 12/11/26. Trxn. not done by you? Report at https://sbicard.com/Dispute",
            DEBIT, 1299_00, "1234", "AMAZON PAY INDIA", null)
        assertEquals(SmsInstrument.CARD, p.instrument)
        assertEquals("SBI Card", p.bank)
    }

    @Test fun sbi_cardPaymentReceived_isACreditOnTheCard() {
        val p = check("VM-SBICRD", "Payment of Rs.15,000.00 received towards your SBI Credit Card ending 1234 on 12-11-26. Thank you.",
            CREDIT, 15_000_00, "1234", null, null)
        assertEquals(SmsInstrument.CARD, p.instrument)
    }

    @Test fun sbi_reversal_isACreditEvenThoughItSaysDebited() {
        check("VM-SBIBNK", "Dear Customer, Rs.500.00 debited from A/c XX1234 on 11-11-26 towards UPI Ref 431234567808 has been reversed and credited back on 12-11-26. - SBI",
            CREDIT, 500_00, "1234", null, "431234567808", date = day(2026, 11, 11))
    }

    @Test fun sbi_interestCredit() {
        val p = check("VM-SBIBNK", "Interest of Rs.312.00 credited to your A/c XX1234 on 12-11-26. Avl Bal Rs.52,312.00 -SBI",
            CREDIT, 312_00, "1234", null, null)
        assertEquals(SmsCategories.INVESTMENTS, p.categoryKey)
    }

    // ───────────────────────── Axis ─────────────────────────

    @Test fun axis_upiDebit_slashFormat() {
        check("AX-AXISBK", "INR 500.00 debited A/c no. XX1234 12-11-26 10:15:22 UPI/P2M/431234567897/BIG BAZAAR Not you? SMS BLOCKUPI Cust ID to 919951860002 - Axis Bank",
            DEBIT, 500_00, "1234", "BIG BAZAAR", "431234567897")
    }

    @Test fun axis_upiCredit() {
        val p = check("AX-AXISBK", "INR 5,000.00 credited to A/c no. XX1234 on 12-11-26 at 10:15:22 IST. Info- UPI/P2A/431234567898/RAJESH KUMAR. Avl Bal- INR 12,345.67 - Axis Bank",
            CREDIT, 5000_00, "1234", "RAJESH KUMAR", "431234567898")
        assertEquals(12_345_67L, p.balanceMinor)
    }

    @Test fun axis_cardSpend_merchantAfterTime() {
        check("AX-AXISBK", "Spent INR 1299 Axis Bank Card no. XX1234 12-11-26 10:15:22 IST AMAZON PAY Avl Limit: INR 100000 Not you? SMS BLOCK 1234 to 919951860002",
            DEBIT, 1299_00, "1234", "AMAZON PAY", null)
    }

    @Test fun axis_salary() {
        val p = check("AX-AXISBK", "INR 85,000.00 credited to your A/c XX1234 on 30-10-26 towards SALARY OCT 2026 from ACME TECHNOLOGIES PVT LTD. Avl Bal INR 1,02,345.67 - Axis Bank",
            CREDIT, 85_000_00, "1234", "ACME TECHNOLOGIES PVT LTD", null, date = day(2026, 10, 30))
        assertEquals(SmsCategories.SALARY, p.categoryKey)
        assertEquals(1_02_345_67L, p.balanceMinor)
    }

    @Test fun axis_neftDebit() {
        val p = check("AX-AXISBK", "INR 12,000.00 debited from A/c no. XX1234 on 12-11-26 NEFT/AXISN26316123458/LANDLORD RENT. Avl Bal INR 3,000.00 - Axis Bank",
            DEBIT, 12_000_00, "1234", "LANDLORD RENT", "AXISN26316123458")
        assertEquals("housing", p.categoryKey)
        assertEquals(SmsInstrument.ACCOUNT, p.instrument)
    }

    // ───────────────────────── Kotak ─────────────────────────

    @Test fun kotak_upiDebit() {
        check("VM-KOTAKB", "Sent Rs.500.00 from Kotak Bank AC X1234 to rajesh@okaxis on 12-11-26.UPI Ref 431234567899. Not you, https://kotak.com/KBANKT/Fraud",
            DEBIT, 500_00, "1234", "rajesh@okaxis", "431234567899")
    }

    @Test fun kotak_upiCredit() {
        check("VM-KOTAKB", "Received Rs.750.00 in your Kotak Bank AC X1234 from priya@ybl on 12-11-26.UPI Ref:431234567800.",
            CREDIT, 750_00, "1234", "priya@ybl", "431234567800")
    }

    @Test fun kotak_cardSpend() {
        val p = check("VM-KOTAKB", "INR 899.00 spent on Kotak Credit Card x5678 on 12/11/2026 at FLIPKART. Avl limit INR 45,000.00",
            DEBIT, 899_00, "5678", "FLIPKART", null)
        assertNull(p.balanceMinor)
    }

    // ───────────────────────── PNB, BOB ─────────────────────────

    @Test fun pnb_debit() {
        val p = check("BZ-PNBSMS", "Ac XXXXXXXX1234 Debited with Rs.500.00 , 12-11-2026 10:15:22 thru UPI:431234567801. Aval Bal Rs.12,345.67 CR. Helpline 18001800 - PNB",
            DEBIT, 500_00, "1234", null, "431234567801")
        assertEquals(12_345_67L, p.balanceMinor)
        assertEquals("PNB", p.bank)
    }

    @Test fun pnb_credit() {
        check("BZ-PNBSMS", "Ac XXXXXXXX1234 Credited with Rs.2,500.00 , 12-11-2026 10:15:22 by NEFT from SHARMA TRADERS. Aval Bal Rs.14,845.67 CR -PNB",
            CREDIT, 2500_00, "1234", "SHARMA TRADERS", null)
    }

    @Test fun pnb_chequeDeposit() {
        check("BZ-PNBSMS", "Rs.20,000.00 deposited in A/c XX1234 by cheque no 123456 on 12-11-26. Avl Bal Rs.45,000.00 -PNB",
            CREDIT, 20_000_00, "1234", null, null)
    }

    @Test fun bob_debit() {
        val p = check("VD-BOBTXN", "Rs.800.00 Debited from A/c ...1234 thru UPI/431234567802 on 12-11-2026 10:15:22. Total Bal:Rs.12345.67CR. Not you? Call 18005700 -BOB",
            DEBIT, 800_00, "1234", null, "431234567802")
        assertEquals(12_345_67L, p.balanceMinor)
        assertEquals("Bank of Baroda", p.bank)
    }

    @Test fun bob_credit() {
        check("VD-BOBTXN", "Rs.3,000.00 Credited to A/c ...1234 thru UPI/431234567814 by rahul@oksbi. Total Bal:Rs.15345.67CR (12-11-2026 10:15:22) -BOB",
            CREDIT, 3000_00, "1234", "rahul@oksbi", "431234567814")
    }

    // ───────────────────────── IDFC First, Yes, IndusInd, Federal ─────────────────────────

    @Test fun idfc_debit() {
        val p = check("AD-IDFCFB", "Your A/C XXXXXXX1234 is debited by INR 500.00 on 12/11/26 17:20. New Bal :INR 12,345.67. Team IDFC FIRST Bank",
            DEBIT, 500_00, "1234", null, null)
        assertEquals(12_345_67L, p.balanceMinor)
    }

    @Test fun idfc_credit() {
        check("AD-IDFCFB", "Your A/C XXXXXXX1234 is credited by INR 5,000.00 on 12/11/26 17:20. New bal :INR 17,345.67. Team IDFC FIRST Bank",
            CREDIT, 5000_00, "1234", null, null)
    }

    @Test fun yes_debit() {
        val p = check("VM-YESBNK", "INR 500.00 debited from A/c no. XX1234 on 12-11-26 for UPI/431234567803/SWIGGY. Bal INR 1,234.56. SMS BLK 1234 to 9840909000 if not you - YES BANK",
            DEBIT, 500_00, "1234", "SWIGGY", "431234567803")
        assertEquals("food", p.categoryKey)
        assertEquals(1234_56L, p.balanceMinor)
    }

    @Test fun yes_credit() {
        check("VM-YESBNK", "INR 6,000.00 credited to A/c no. XX1234 on 12-11-26 by IMPS/631234567891/KIRAN RAO. Bal INR 7,234.56 - YES BANK",
            CREDIT, 6000_00, "1234", "KIRAN RAO", "631234567891")
    }

    @Test fun indusind_debit() {
        val p = check("AD-INDUSB", "Your IndusInd Bank A/c XX1234 has been debited by INR 500.00 towards UPI/431234567804/ZOMATO on 12/11/26. Avl Bal INR 1,234.56",
            DEBIT, 500_00, "1234", "ZOMATO", "431234567804")
        assertEquals("food", p.categoryKey)
    }

    @Test fun indusind_credit() {
        check("AD-INDUSB", "Your IndusInd Bank A/c XX1234 has been credited by INR 4,000.00 on 12/11/26 from SUNIL MEHTA. Ref No 431234567818. Avl Bal INR 5,234.56",
            CREDIT, 4000_00, "1234", "SUNIL MEHTA", "431234567818")
    }

    @Test fun federal_debit_withoutAccountNumber_isMediumConfidence() {
        val p = check("VM-FEDBNK", "Rs 500.00 debited from your A/c using UPI on 12-11-2026 10:15:22 to VPA zomato@hdfcbank - (UPI Ref No 431234567805)-Federal Bank",
            DEBIT, 500_00, null, "zomato@hdfcbank", "431234567805")
        assertEquals(SmsConfidence.MEDIUM, p.confidence)
        assertEquals(SmsInstrument.UPI, p.instrument)
        assertEquals("food", p.categoryKey)
    }

    @Test fun federal_credit() {
        check("VM-FEDBNK", "Rs 900.00 credited to your A/c XX1234 via UPI on 12-11-2026 from VPA anita@okhdfcbank (UPI Ref No 431234567816)-Federal Bank",
            CREDIT, 900_00, "1234", "anita@okhdfcbank", "431234567816")
    }

    // ───────────────────────── Canara, Union, AU ─────────────────────────

    @Test fun canara_debit_threeDigitAccount() {
        val p = check("AD-CANBNK", "An amount of INR 500.00 has been DEBITED to your account XXX123 on 12/11/2026. Total Avail.bal INR 1,234.00.- Canara Bank",
            DEBIT, 500_00, "123", null, null)
        assertEquals(1234_00L, p.balanceMinor)
    }

    @Test fun canara_credit() {
        check("AD-CANBNK", "An amount of INR 7,500.00 has been CREDITED to your account XXX123 on 12/11/2026 towards IMPS from VIKRAM SINGH. Total Avail.bal INR 8,734.00",
            CREDIT, 7500_00, "123", "VIKRAM SINGH", null)
    }

    @Test fun union_debit() {
        val p = check("VM-UNIONB", "A/c *1234 Debited for Rs:500.00 on 12-11-2026 10:15:22 by Mob Bk ref no 431234567806 Avl Bal Rs:12345.67.If not you, Call 1800222243 -Union Bank of India",
            DEBIT, 500_00, "1234", null, "431234567806")
        assertEquals(12_345_67L, p.balanceMinor)
    }

    @Test fun union_credit() {
        check("VM-UNIONB", "A/c *1234 Credited for Rs:1500.00 on 12-11-2026 10:15:22 by Mob Bk ref no 431234567815 Avl Bal Rs:13845.67 -Union Bank of India",
            CREDIT, 1500_00, "1234", null, "431234567815")
    }

    @Test fun au_debit() {
        val p = check("VM-AUBANK", "Debited INR 500.00 from A/c XX1234 on 12-NOV-2026 10:15:22. UPI/DR/431234567807/RAJESH KUMAR. Bal INR 12,345.67 - AU Small Finance Bank",
            DEBIT, 500_00, "1234", "RAJESH KUMAR", "431234567807")
        assertEquals("AU Bank", p.bank)
    }

    @Test fun au_credit() {
        check("VM-AUBANK", "Credited INR 2,200.00 to A/c XX1234 on 12-NOV-2026 10:15:22. UPI/CR/431234567817/ANITA DESAI. Bal INR 14,545.67 - AU Small Finance Bank",
            CREDIT, 2200_00, "1234", "ANITA DESAI", "431234567817")
    }

    // ───────────────────────── Refunds, wallets ─────────────────────────

    @Test fun refundToCard_isACreditWithoutCategory() {
        val p = check("VM-HDFCBK", "Refund of Rs.499.00 from AMAZON has been credited to your HDFC Bank Credit Card ending 1234 on 12-11-26.",
            CREDIT, 499_00, "1234", "AMAZON", null)
        assertEquals(SmsInstrument.CARD, p.instrument)
        assertNull(p.categoryKey)
    }

    @Test fun failedPaymentThatWasReversed_isACredit_mediumConfidence() {
        val p = check("VM-HDFCBK", "Your failed UPI transaction of Rs 300.00 has been reversed to A/c XX1234 on 12-11-26. UPI Ref 431234567809",
            CREDIT, 300_00, "1234", null, "431234567809")
        assertEquals(SmsConfidence.MEDIUM, p.confidence)
    }

    @Test fun paytmWalletPayment() {
        val p = check("VM-IPAYTM", "Paid Rs.250 to ZOMATO from Paytm Wallet. Txn ID: 20261112111213800110. Bal: Rs.1,750.00 -Paytm",
            DEBIT, 250_00, null, "ZOMATO", "20261112111213800110")
        assertEquals(SmsInstrument.WALLET, p.instrument)
        assertEquals(SmsConfidence.HIGH, p.confidence)
        assertEquals(1750_00L, p.balanceMinor)
    }

    @Test fun paytmWalletTopUp() {
        val p = check("VM-IPAYTM", "Rs.1000 added to your Paytm Wallet from HDFC Bank. Updated Balance: Rs.2,750.00",
            CREDIT, 1000_00, null, "HDFC Bank", null)
        assertEquals(SmsInstrument.WALLET, p.instrument)
        assertEquals(2750_00L, p.balanceMinor)
    }

    @Test fun amazonPayBalance() {
        val p = check("AD-APAY", "Rs.349.00 paid to SWIGGY using Amazon Pay balance. Updated balance is Rs.651.00. Txn Ref 431234567810",
            DEBIT, 349_00, null, "SWIGGY", "431234567810")
        assertEquals(SmsInstrument.WALLET, p.instrument)
        assertEquals(651_00L, p.balanceMinor)
        assertEquals("food", p.categoryKey)
    }

    @Test fun rupeeSymbolAndIndianGrouping() {
        check("VM-HDFCBK", "₹1,23,456.78 credited to A/c XX1234 on 12-11-26 by NEFT from INFOSYS LTD (Ref HDFCN26316999999)",
            CREDIT, 1_23_456_78, "1234", "INFOSYS LTD", "HDFCN26316999999")
    }

    // ───────────────────────── Amount forms ─────────────────────────

    @Test fun amountForms() {
        val cases = listOf(
            "Rs.1,00,000.00" to 1_00_000_00L, "Rs 0.50" to 50L, "Rs 500" to 500_00L, "INR500" to 500_00L, "INR 500.5" to 500_50L,
            "Rs.500/-" to 500_00L, "₹ 2,500" to 2500_00L, "₹2500.75" to 2500_75L, "Rs.12,34,567.89" to 12_34_567_89L, "Rs:75.00" to 75_00L,
            "rs. 1,250" to 1250_00L, "INR 99,99,99,999.99" to 99_99_99_999_99L,
        )
        for ((text, minor) in cases) {
            val p = parse("VM-HDFCBK", "$text debited from A/c XX1234 on 12-11-26")
            assertNotNull(text, p)
            assertEquals(text, minor, p!!.amountMinor)
            assertEquals(text, DEBIT, p.direction)
        }
    }

    @Test fun amountAtTheEndOfASentence() {
        assertEquals(500_00L, parse("VM-HDFCBK", "Your A/c XX1234 is debited with Rs 500. Call 18001234 if not you")!!.amountMinor)
        assertEquals(500_00L, parse("VM-HDFCBK", "Your A/c XX1234 is debited with Rs.500.On 12-11-26")!!.amountMinor)
    }

    @Test fun zeroAndAbsurdAmountsAreNotTransactions() {
        rejected("Rs 0.00 debited from A/c XX1234 on 12-11-26")
        rejected("Rs 99999999999999999999 debited from A/c XX1234 on 12-11-26")
    }

    @Test fun foreignCurrencyIsKeptAndMarkedLow() {
        val p = parse("VM-HDFCBK", "USD 25.00 spent on HDFC Bank Card x1234 at NETFLIX.COM on 12-11-26. Not you? Call 18002586161")!!
        assertEquals("USD", p.currency)
        assertEquals(25_00L, p.amountMinor)
        assertEquals(SmsConfidence.LOW, p.confidence)
        assertEquals("NETFLIX.COM", p.counterparty)
        assertEquals("entertainment", p.categoryKey)
    }

    // ───────────────────────── Dates ─────────────────────────

    @Test fun noDateInTheMessageUsesTheDayItArrived() {
        assertEquals(today, parse("VM-HDFCBK", "Rs 120.00 debited from A/c XX1234 to VPA tea@ybl")!!.dateEpochDay)
    }

    @Test fun aDateFarFromArrivalIsIgnored() {
        assertEquals(today, parse("VM-HDFCBK", "Rs 120.00 debited from A/c XX1234 on 01-01-25 to VPA tea@ybl")!!.dateEpochDay)
        assertEquals(today, parse("VM-HDFCBK", "Rs 120.00 debited from A/c XX1234 on 25-12-26 to VPA tea@ybl")!!.dateEpochDay)
    }

    @Test fun dayAndMonthWithoutYear_acrossNewYear() {
        val p = BankSmsParser.parse("VM-HDFCBK", "Amt Sent Rs.90.00 From HDFC Bank A/C *1234 To TEA STALL On 31/12 Ref 431234567890", millis(2027, 1, 2), zone)!!
        assertEquals(day(2026, 12, 31), p.dateEpochDay)
    }

    @Test fun dateForms() {
        val forms = listOf("12-11-26", "12/11/2026", "12.11.2026", "12Nov26", "12-Nov-26", "12 Nov 2026", "12-NOV-2026", "2026-11-12")
        val late = millis(2026, 11, 14)
        for (f in forms) {
            val p = BankSmsParser.parse("VM-HDFCBK", "Rs 120.00 debited from A/c XX1234 on $f to VPA tea@ybl", late, zone)
            assertEquals(f, day(2026, 11, 12), p!!.dateEpochDay)
        }
    }

    // ───────────────────────── Must be rejected ─────────────────────────

    @Test fun otpMessagesAreRejected_evenWithAnAmount() {
        rejected("OTP for txn of Rs 500 is 123456. Do not share it with anyone. -HDFC Bank")
        rejected("123456 is your One Time Password for payment of Rs.1,299.00 at AMAZON on HDFC Bank Card 1234")
        rejected("Your verification code for UPI registration is 482913. Rs 1.00 debited from A/c XX1234")
        rejected("Use security code 4821 to complete the purchase of INR 2,000.00 on card XX1234")
        rejected("Rs.500.00 debited from A/c XX1234 on 12Nov26 to VPA abc@okbank. Never share your OTP with anyone")
        rejected("482913 is the OTP for your transaction of INR 4,999.00 at FLIPKART. Valid for 5 mins")
    }

    @Test fun futureAndConditionalMessagesAreRejected() {
        rejected("Rs.499.00 will be debited from A/c XX1234 on 15-11-26 towards NETFLIX mandate.")
        rejected("Your HDFC Bank Credit Card XX1234 payment of Rs.12,500.00 is due on 20-11-26.")
        rejected("EMI due: Rs 8,450.00 for Loan A/c XX9876 on 05-12-26. Maintain balance.")
        rejected("Payment due for your card XX1234: Rs 4,200.00. Ignore if paid.")
        rejected("rahul@oksbi has requested Rs 750.00 from you. Open your UPI app to approve.")
        rejected("Collect request of Rs 300 received from shop@ybl on UPI")
        rejected("UPI mandate created successfully for Rs.499 towards NETFLIX from A/c XX1234")
        rejected("AutoPay scheduled: Rs 649 for SPOTIFY on 18-11-26 from Card XX1234")
        rejected("Bill generated for card XX1234: Total Rs 12,500.00, payable by 20-11-26")
        rejected("Statement for HDFC Bank Card XX1234: Total due Rs 12,500.00, Minimum due Rs 625.00. Paid already? Ignore")
        rejected("Premium of Rs 12,000 for policy 1234567 is due on 30-11-26")
        rejected("Reminder: your credit card payment of Rs 4,200 is pending")
        rejected("Please pay Rs 250 to complete your order 1234")
        rejected("Refund of Rs 499.00 initiated for your order. It will be credited to your account in 5-7 days")
        rejected("Dear Customer, a standing instruction of Rs 2,000.00 has been registered on your Card XX1234")
    }

    @Test fun limitOnlyAndBalanceOnlyAlertsAreRejected() {
        rejected("Available limit on your ICICI Bank Card XX1234 is Rs 98,820.00")
        rejected("Avl Lmt on your card ending 1234: INR 50,000.00")
        rejected("Your A/c XX1234 balance is Rs.12,345.67 as on 12-11-26. -SBI")
        rejected("Avl Bal in A/c XX1234 as of 12-11-26 is INR 9,876.54")
    }

    @Test fun promotionsOffersAndLoansAreRejected() {
        rejected("Get cashback up to Rs.500 on your next recharge with HDFC Bank Card. T&C apply")
        rejected("Congratulations! You are pre-approved for a personal loan of Rs 5,00,000. Amount credited in 10 mins. Apply now")
        rejected("You have won Rs 25,00,000 in the lucky draw. Rs 5,000 processing fee paid gets it credited")
        rejected("Special offer: Flat Rs 200 off on orders above Rs 999. Shop now")
        rejected("Win an iPhone! Rs 5,000 spent on your card this week enters you")
        rejected("Instant loan of Rs 2,00,000 credited to your account in minutes. Click here")
        rejected("Dear customer your SBI account will be blocked today. Update KYC now, Rs 10 debited for verification: http://bit.ly/xyz")
    }

    @Test fun failedAndDeclinedTransactionsAreRejected() {
        rejected("Your UPI transaction of Rs 500.00 to zomato@hdfcbank has failed. Any amount debited will be reversed within 3 working days")
        rejected("Transaction of INR 2,499.00 on HDFC Bank Card 1234 at CROMA was declined due to incorrect PIN")
        rejected("Payment of Rs 899 to FLIPKART was unsuccessful. No money was debited from A/c XX1234")
        rejected("Txn of Rs 3,000 from A/c XX1234 could not be processed due to insufficient balance")
        rejected("Your transfer of Rs 1,000 from A/c XX1234 was rejected by the beneficiary bank")
    }

    @Test fun messagesWithoutAnAmountOrWithoutAMovementAreRejected() {
        rejected("Your A/c XX1234 has been debited. Call 18001234 for details")
        rejected("Dear Customer, your debit card XX1234 has been dispatched via courier AWB 123456789")
        rejected("You have logged in to NetBanking at 10:15 on 12-11-26. Not you? Call 18002586161")
        rejected("Your order of Rs 1,499 has been shipped and arrives by 14 Nov")
        rejected("Hi, are we still on for lunch at 1? I owe you Rs 200 from last week")
    }

    // ───────────────────────── Senders ─────────────────────────

    @Test fun senderHeaders() {
        fun kind(s: String?) = SmsSender.classify(s).kind
        for (s in listOf("VM-HDFCBK", "AD-ICICIB", "JD-SBIUPI", "AX-AXISBK", "VK-HDFCBK-S", "CP-ICICIT-T", "BP-KOTAKB-P", "HDFCBK", "vm-hdfcbk", "BZ-PNBSMS", "VD-BOBTXN", "AD-ATMSBI")) {
            assertEquals(s, SenderKind.BANK_HEADER, kind(s))
        }
        assertEquals("HDFC Bank", SmsSender.classify("VK-HDFCBK-S").bank)
        assertEquals("ICICI Bank", SmsSender.classify("AD-ICICIB").bank)
        assertEquals("SBI", SmsSender.classify("JD-SBIUPI").bank)
        assertEquals("Axis Bank", SmsSender.classify("AX-AXISBK").bank)
        assertEquals(SenderKind.HEADER, kind("AD-SWIGGY"))
        // "BOB" in the middle of a header is not Bank of Baroda.
        assertEquals(SenderKind.HEADER, kind("JM-ABOBAX"))
        assertEquals(SenderKind.PERSONAL_NUMBER, kind("9876543210"))
        assertEquals(SenderKind.PERSONAL_NUMBER, kind("+919876543210"))
        assertEquals(SenderKind.PERSONAL_NUMBER, kind("+91 98765 43210"))
        assertEquals(SenderKind.PERSONAL_NUMBER, kind("09876543210"))
        assertEquals(SenderKind.SHORT_CODE, kind("56161"))
        assertEquals(SenderKind.UNKNOWN, kind(""))
        assertEquals(SenderKind.UNKNOWN, kind(null))
        assertEquals(SenderKind.UNKNOWN, kind("Hello there"))
        assertEquals(SenderKind.UNKNOWN, kind("X".repeat(500)))
    }

    @Test fun aBankLookingMessageFromAPersonalNumberIsFlaggedAndLow() {
        for (sender in listOf("+919876543210", "9876543210")) {
            val p = parse(sender, "Your A/c XX1234 is debited with Rs 49,999.00 on 12-11-26. If not done by you call 9876543210 immediately")!!
            assertTrue(p.fromPersonalNumber)
            assertEquals(SmsConfidence.LOW, p.confidence)
            assertEquals(49_999_00L, p.amountMinor)
        }
        val credit = parse("9876543210", "Rs 5000 credited to your a/c XX1234 by UPI. Ref 431234567811")!!
        assertTrue(credit.fromPersonalNumber)
        assertEquals(CREDIT, credit.direction)
    }

    @Test fun confidenceBySender() {
        val body = "Rs 250.00 debited from A/c XX1234 on 12-11-26 to VPA shop@ybl"
        assertEquals(SmsConfidence.HIGH, parse("VM-HDFCBK", body)!!.confidence)
        assertEquals(SmsConfidence.MEDIUM, parse("AD-SWIGGY", body)!!.confidence)
        assertEquals(SmsConfidence.MEDIUM, parse("56161", body)!!.confidence)
        assertEquals(SmsConfidence.LOW, parse(null, body)!!.confidence)
        assertEquals(SmsConfidence.LOW, parse("", body)!!.confidence)
        assertFalse(parse(null, body)!!.fromPersonalNumber)
    }

    // ───────────────────────── Dedupe key ─────────────────────────

    @Test fun keyIsStableAndWellFormed() {
        val body = "Rs.500.00 debited from A/c XX1234 on 12Nov26 to VPA abc@okbank (UPI Ref No 412345678901)"
        val key = SmsKey.of("VM-HDFCBK", body, received)
        assertTrue(key, Regex("sms:[0-9a-f]{24}").matches(key))
        assertEquals(key, SmsKey.of("VM-HDFCBK", body, received))
        // Same minute, other second; other case and spacing: still the same message.
        assertEquals(key, SmsKey.of("VM-HDFCBK", body, received + 59_000 - (received % 60_000)))
        assertEquals(key, SmsKey.of(" vm-hdfcbk ", "  " + body.replace(" ", "  ").uppercase() + "\n", received))
    }

    @Test fun keyChangesWithSenderTextOrMinute() {
        val body = "Rs.500.00 debited from A/c XX1234 on 12Nov26 to VPA abc@okbank (UPI Ref No 412345678901)"
        val key = SmsKey.of("VM-HDFCBK", body, received)
        assertNotEquals(key, SmsKey.of("AD-HDFCBK", body, received))
        assertNotEquals(key, SmsKey.of("VM-HDFCBK", body.replace("500", "501"), received))
        assertNotEquals(key, SmsKey.of("VM-HDFCBK", body, received + 60_000))
        assertNotEquals(key, SmsKey.of("VM-HDFCBK", body, received - 60_000))
    }

    @Test fun keyNeverThrows() {
        assertTrue(SmsKey.of(null, null, Long.MIN_VALUE).startsWith("sms:"))
        assertTrue(SmsKey.of("", "", -1).startsWith("sms:"))
        assertTrue(SmsKey.of("😀", "😀".repeat(5000), Long.MAX_VALUE).startsWith("sms:"))
    }

    // ───────────────────────── Garbage ─────────────────────────

    @Test fun garbageNeverThrowsAndIsNeverATransaction() {
        val garbage = listOf(
            null, "", " ", "\n\n\n", "12345678901234567890", "0", "Rs", "debited", "Rs Rs Rs Rs Rs Rs", "₹₹₹₹₹₹₹₹₹₹₹₹₹₹",
            "😀😀😀 Rs 😀 debited 😀😀😀", "😀".repeat(400), "Rs 500 debited from A/c XX1234 ".repeat(700), "a".repeat(10_000),
            "9".repeat(10_000), "Rs." + "9".repeat(900) + " debited from A/c XX1234", "((((((((((((((((((((", "Rs ,,,,, debited",
            "\u0000\u0001\u0002 Rs 5 \u0000", "@@@@@@@@@@@@@@@@@@@@@@ debited Rs", "A/c A/c A/c A/c A/c A/c A/c 1", "/".repeat(600),
            "UPI/".repeat(200), "to to to to to to to to to to to to to to", "Rs.-500 debited", "debited by by by by 5",
        )
        for (g in garbage) {
            for (sender in listOf("VM-HDFCBK", null, "", "9876543210", "😀", "X".repeat(5000))) {
                assertNull(g?.take(40), BankSmsParser.parse(sender, g, received, zone))
            }
        }
    }

    @Test fun oddTimesNeverThrow() {
        val body = "Rs 250.00 debited from A/c XX1234 to VPA shop@ybl"
        for (t in listOf(0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, 1L shl 50)) BankSmsParser.parse("VM-HDFCBK", body, t, zone)
    }

    @Test fun randomTextNeverThrows() {
        val pool = "Rs.INR₹ 0123456789,.-/:;()@*xXA/cdebited credited spent to from at on UPI Ref OTP \n\t😀é".toCharArray()
        val random = Random(42)
        repeat(3000) {
            val sb = StringBuilder()
            repeat(random.nextInt(300)) { sb.append(pool[random.nextInt(pool.size)]) }
            BankSmsParser.parse("VM-HDFCBK", sb.toString(), received, zone)
            SmsKey.of(sb.toString(), sb.toString(), random.nextLong())
            SmsSender.classify(sb.toString())
        }
    }

    @Test fun lineBreaksInsideAMessageDoNotMatter() {
        val p = parse("VM-HDFCBK", "Rs.500.00 debited from\nA/c XX1234 on 12Nov26\r\nto VPA abc@okbank\n(UPI Ref No 412345678901)")!!
        assertEquals(500_00L, p.amountMinor)
        assertEquals("abc@okbank", p.counterparty)
        assertEquals("412345678901", p.reference)
    }
}
