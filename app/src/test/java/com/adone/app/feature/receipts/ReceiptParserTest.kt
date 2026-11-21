package com.adone.app.feature.receipts

import com.adone.app.feature.receipts.domain.Confidence
import com.adone.app.feature.receipts.domain.ParsedReceipt
import com.adone.app.feature.receipts.domain.PaymentMethods
import com.adone.app.feature.receipts.domain.ReceiptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Receipt text fixtures are written the way TextReader.rows returns them: one printed row per line. */
class ReceiptParserTest {
    private val today = LocalDate.of(2026, 11, 21).toEpochDay()
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun parse(text: String): ParsedReceipt = ReceiptParser.parseText(text.trimIndent(), today)

    private fun ParsedReceipt.itemSummary() = items.map { "${it.name}|${it.quantity}|${it.unitPriceMinor}|${it.amountMinor}" }

    // ───────────────────────── fixtures ─────────────────────────

    private val supermarket = """
        FRESHMART SUPERMARKET
        No. 14, 80 Feet Road, Koramangala
        Bengaluru - 560034
        Ph: 080-41234567
        GSTIN: 29AABCR1718E1ZL
        TAX INVOICE
        Bill No: FM/2526/004512   Date: 14/11/2026
        Cashier: Lakshmi   Time: 19:42
        Item   Qty   Rate   Amount
        AASHIRVAAD ATTA 5KG   1   265.00   265.00
        AMUL BUTTER 100G   2   58.00   116.00
        TATA SALT 1KG   1   28.00   28.00
        ONION LOOSE   1.250   40.00   50.00
        MAGGI NOODLES 70G   6   14.00   84.00
        Total Items: 5   Total Qty: 11.25
        Sub Total   543.00
        Round Off   0.00
        TOTAL   543.00
        GST%   Taxable   CGST   SGST
        5.00   355.24   8.88   8.88
        12.00   103.57   6.21   6.21
        You Saved Rs. 32.00
        Paid by UPI   543.00
        Thank you! Visit again
    """

    @Test fun supermarketReceipt() {
        val r = parse(supermarket)
        assertEquals("FRESHMART SUPERMARKET", r.merchant.value)
        assertEquals(Confidence.FOUND, r.merchant.confidence)
        assertEquals("No. 14, 80 Feet Road, Koramangala, Bengaluru - 560034", r.address.value)
        assertEquals("080-41234567", r.phone.value)
        assertEquals("29AABCR1718E1ZL", r.gstin.value)
        assertTrue(r.gstinValid)
        assertEquals(Confidence.FOUND, r.gstin.confidence)
        assertEquals("FM/2526/004512", r.receiptNumber.value)
        assertEquals(day(2026, 11, 14), r.date.value)
        assertEquals(19 * 60 + 42, r.minuteOfDay.value)
        assertEquals(
            listOf(
                "AASHIRVAAD ATTA 5KG|1.0|26500|26500",
                "AMUL BUTTER 100G|2.0|5800|11600",
                "TATA SALT 1KG|1.0|2800|2800",
                "ONION LOOSE|1.25|4000|5000",
                "MAGGI NOODLES 70G|6.0|1400|8400",
            ),
            r.itemSummary(),
        )
        assertEquals(54300L, r.subtotalMinor.value)
        assertEquals(54300L, r.totalMinor.value)
        assertEquals(Confidence.FOUND, r.totalMinor.confidence)
        assertEquals(0L, r.taxMinor.value)
        assertEquals(Confidence.MISSING, r.taxMinor.confidence)
        assertEquals(0L, r.discountMinor.value)
        assertEquals(PaymentMethods.UPI, r.paymentMethod.value)
    }

    private val restaurant = """
        SREE ANNAPOORNA RESTAURANT
        Pure Vegetarian
        12, Gandhi Road, T Nagar, Chennai 600017
        Tel : 044-28150000
        GSTIN 33AACCM5678K1Z4
        FSSAI No 12416002001234
        Bill No : 8841        Table : 12
        Date : 08-Nov-2026 1:15 PM   Waiter : Kumar
        Particulars   Qty   Rate   Amount
        Masala Dosa   2   90.00   180.00
        Idli Vada Combo   1   75.00   75.00
        Filter Coffee   3   30.00   90.00
        Paneer Butter Masala   1   220.00   220.00
        Butter Naan   4   45.00   180.00
        Sub Total   745.00
        Service Charge 5%   37.25
        CGST @ 2.5%   19.56
        SGST @ 2.5%   19.56
        Round Off   (-) 0.37
        Grand Total   821.00
        Payment Mode : Card
        Thank You Visit Again
    """

    @Test fun restaurantWithCgstSgstAndServiceCharge() {
        val r = parse(restaurant)
        assertEquals("SREE ANNAPOORNA RESTAURANT", r.merchant.value)
        assertTrue(r.address.value.contains("12, Gandhi Road, T Nagar, Chennai 600017"))
        assertEquals("044-28150000", r.phone.value)
        assertEquals("33AACCM5678K1Z4", r.gstin.value)
        assertTrue(r.gstinValid)
        assertEquals("8841", r.receiptNumber.value)
        assertEquals(day(2026, 11, 8), r.date.value)
        assertEquals(13 * 60 + 15, r.minuteOfDay.value)
        assertEquals(
            listOf(
                "Masala Dosa|2.0|9000|18000",
                "Idli Vada Combo|1.0|7500|7500",
                "Filter Coffee|3.0|3000|9000",
                "Paneer Butter Masala|1.0|22000|22000",
                "Butter Naan|4.0|4500|18000",
            ),
            r.itemSummary(),
        )
        assertEquals(74500L, r.subtotalMinor.value)
        assertEquals(listOf("Service charge 5%" to 3725L, "CGST 2.5%" to 1956L, "SGST 2.5%" to 1956L), r.taxes.map { it.label to it.amountMinor })
        assertEquals(7637L, r.taxMinor.value)
        assertEquals(-37L, r.roundOffMinor.value)
        assertEquals(82100L, r.totalMinor.value)
        assertEquals(Confidence.FOUND, r.totalMinor.confidence)
        assertEquals(PaymentMethods.CARD, r.paymentMethod.value)
        assertFalse(r.taxIncludedInPrices)
    }

    private val fuel = """
        SRI BALAJI FUEL STATION
        HPCL DEALER
        NH-48, Tumkur Road, Bengaluru 560022
        GSTIN: 29AABCI1234F1ZX
        Tel: 080-23456789
        Receipt No: 004512
        Date: 14/11/2026   Time: 18:42
        Pump: 03   Nozzle: 02
        Product: PETROL
        Rate/Ltr: Rs.102.86
        Volume: 9.72 L
        Amount: Rs.1000.00
        Vehicle No: KA01AB1234
        Mode: CASH
        THANK YOU! VISIT AGAIN
    """

    @Test fun fuelPumpSlip() {
        val r = parse(fuel)
        assertEquals("SRI BALAJI FUEL STATION", r.merchant.value)
        assertTrue(r.address.value.contains("Tumkur Road"))
        assertEquals("29AABCI1234F1ZX", r.gstin.value)
        assertTrue(r.gstinValid)
        assertEquals("080-23456789", r.phone.value)
        assertEquals("004512", r.receiptNumber.value)
        assertEquals(day(2026, 11, 14), r.date.value)
        assertEquals(18 * 60 + 42, r.minuteOfDay.value)
        assertEquals(listOf("PETROL|9.72|10286|100000"), r.itemSummary())
        assertEquals(100000L, r.totalMinor.value)
        assertEquals(PaymentMethods.CASH, r.paymentMethod.value)
        assertEquals(Confidence.FOUND, r.paymentMethod.confidence)
    }

    private val pharmacy = """
        JEEVAN MEDICALS
        Chemists & Druggists
        Shop 4, MG Road, Pune 411001
        Phone: 020-26123456
        DL No: 20B/MH-PZ4/123456
        GSTIN: 27AAACS8577K1ZP
        CASH MEMO
        Inv No: A-1042   Dt: 02.11.2026
        Patient: Mr. Suresh   Dr. Mehta
        Sl   Particulars   Batch   Exp   Qty   Rate   Amount
        1   DOLO 650 TAB   DOB123   08/27   2   30.90   61.80
        2   PAN 40 TAB   PN4521   11/27   1   155.00   155.00
        3   BENADRYL SYRUP 150ML   BD77K   03/28   1   128.00   128.00
        Gross Amount   344.80
        Discount 10%   34.48
        Round Off   -0.32
        Net Amount   310.00
        Paid: Cash
        Get well soon
    """

    @Test fun pharmacyBillWithBatchAndExpiryColumns() {
        val r = parse(pharmacy)
        assertEquals("JEEVAN MEDICALS", r.merchant.value)
        assertTrue(r.address.value.endsWith("Shop 4, MG Road, Pune 411001"))
        assertEquals("020-26123456", r.phone.value)
        assertEquals("27AAACS8577K1ZP", r.gstin.value)
        assertEquals("A-1042", r.receiptNumber.value)
        assertEquals(day(2026, 11, 2), r.date.value)
        assertNull(r.minuteOfDay.value)
        assertEquals(Confidence.MISSING, r.minuteOfDay.confidence)
        assertEquals(
            listOf("DOLO 650 TAB|2.0|3090|6180", "PAN 40 TAB|1.0|15500|15500", "BENADRYL SYRUP 150ML|1.0|12800|12800"),
            r.itemSummary(),
        )
        assertEquals(34480L, r.subtotalMinor.value)
        assertEquals(3448L, r.discountMinor.value)
        assertEquals(-32L, r.roundOffMinor.value)
        assertEquals(31000L, r.totalMinor.value)
        assertEquals(PaymentMethods.CASH, r.paymentMethod.value)
    }

    /** OCR damage: look-alike characters, an item split over two rows, labels and amounts returned as two columns. */
    private val noisy = """
        *** KRlSHNA SWEETS ***
        Opp Bus Stand, Mysuru
        GSTlN : 29AABCR17I8E1ZL
        Mob 98450 12345
        Dt 7/11/26
        Mysore Pak 250g       1 150.OO
        Kaju Katli 500g
        2 x 420.00   840.00
        Badam Halwa   180.00
        Total
        CGST 2.5%
        SGST 2.5%
        Net Amt
        1170.00
        29.25
        29.25
        1228.50
        Cash
    """

    @Test fun noisyPartialReceipt() {
        val r = parse(noisy)
        assertEquals("KRlSHNA SWEETS", r.merchant.value)
        assertEquals("Opp Bus Stand, Mysuru", r.address.value)
        // The misread I in a digit position is repaired and the check digit confirms it.
        assertEquals("29AABCR1718E1ZL", r.gstin.value)
        assertTrue(r.gstinValid)
        assertEquals("98450 12345", r.phone.value)
        assertEquals(day(2026, 11, 7), r.date.value)
        assertEquals("", r.receiptNumber.value)
        assertEquals(Confidence.MISSING, r.receiptNumber.confidence)
        assertEquals(
            listOf("Mysore Pak 250g|1.0|15000|15000", "Kaju Katli 500g|2.0|42000|84000", "Badam Halwa|1.0|18000|18000"),
            r.itemSummary(),
        )
        assertEquals(5850L, r.taxMinor.value)
        assertEquals(122850L, r.totalMinor.value)
        assertEquals(Confidence.FOUND, r.totalMinor.confidence)
        // Not printed as such: derived from the items, so it is only a guess.
        assertEquals(Confidence.GUESSED, r.subtotalMinor.confidence)
        assertEquals(PaymentMethods.CASH, r.paymentMethod.value)
        assertEquals(Confidence.GUESSED, r.paymentMethod.confidence)
    }

    private val noGstin = """
        SHREE GANESH STATIONERS
        Station Road, Nashik
        Mob: 9822012345
        Estimate / Cash Bill
        No. 257    Date 05 Nov 2026
        Qty   Particulars   Amount
        3   Classmate Notebook 172 Pages   195
        10   Reynolds Pen Blue   100
        1   Geometry Box   85
        2   Fevicol MR 50g   60
        Total   440
        Thank You
    """

    @Test fun smallShopBillWithoutGstinAndQuantityFirst() {
        val r = parse(noGstin)
        assertEquals("SHREE GANESH STATIONERS", r.merchant.value)
        assertEquals("Station Road, Nashik", r.address.value)
        assertEquals("9822012345", r.phone.value)
        assertEquals("", r.gstin.value)
        assertEquals(Confidence.MISSING, r.gstin.confidence)
        assertTrue(r.gstinValid)
        assertEquals("257", r.receiptNumber.value)
        assertEquals(Confidence.GUESSED, r.receiptNumber.confidence)
        assertEquals(day(2026, 11, 5), r.date.value)
        assertEquals(
            listOf(
                "Classmate Notebook 172 Pages|3.0|6500|19500",
                "Reynolds Pen Blue|10.0|1000|10000",
                "Geometry Box|1.0|8500|8500",
                "Fevicol MR 50g|2.0|3000|6000",
            ),
            r.itemSummary(),
        )
        assertEquals(44000L, r.totalMinor.value)
        assertEquals("", r.paymentMethod.value)
        assertEquals(Confidence.MISSING, r.paymentMethod.confidence)
    }

    private val withDiscount = """
        TRENDZ FASHION HUB
        2nd Floor, Phoenix Mall, Lower Parel
        Mumbai 400013
        GSTIN: 27AAPFU0939F1ZV
        Tax Invoice
        Invoice No: TFH/11/00921
        Date: 15-11-2026 20:05
        Description   Qty   MRP   Amount
        Mens Casual Shirt   1   1499.00   1499.00
        Denim Jeans Slim   1   2199.00   2199.00
        Cotton Socks 3pk   2   249.00   498.00
        Sub Total   4,196.00
        Discount 20%   -839.20
        Coupon FEST100   -100.00
        CGST 2.5%   81.42
        SGST 2.5%   81.42
        Net Payable   Rs. 3,419.64
        Paid by Card ending 4421
    """

    @Test fun apparelBillWithDiscountAndCoupon() {
        val r = parse(withDiscount)
        assertEquals("TRENDZ FASHION HUB", r.merchant.value)
        assertEquals("2nd Floor, Phoenix Mall, Lower Parel, Mumbai 400013", r.address.value)
        assertEquals("", r.phone.value)
        assertEquals("27AAPFU0939F1ZV", r.gstin.value)
        assertEquals("TFH/11/00921", r.receiptNumber.value)
        assertEquals(day(2026, 11, 15), r.date.value)
        assertEquals(20 * 60 + 5, r.minuteOfDay.value)
        assertEquals(
            listOf("Mens Casual Shirt|1.0|149900|149900", "Denim Jeans Slim|1.0|219900|219900", "Cotton Socks 3pk|2.0|24900|49800"),
            r.itemSummary(),
        )
        assertEquals(419600L, r.subtotalMinor.value)
        assertEquals(93920L, r.discountMinor.value)
        assertEquals(16284L, r.taxMinor.value)
        assertEquals(341964L, r.totalMinor.value)
        assertEquals(PaymentMethods.CARD, r.paymentMethod.value)
        // items + tax − discount = total
        assertEquals(r.totalMinor.value, r.items.sumOf { it.amountMinor } + r.taxMinor.value - r.discountMinor.value)
    }

    private val quantities = """
        GREEN VALLEY ORGANICS
        Plot 8, Jubilee Hills, Hyderabad 500033
        GSTIN:36AADCB2230M1ZU
        Bill: 20261109-0042
        09/11/2026 11:07 AM
        Brown Rice 1kg   2 x 95.00   190.00
        Cold Pressed Oil 1L   1 x 410.00   410.00
        Farm Eggs 6pc   3 @ 72.00   216.00
        Tomato   0.750 kg x 60.00   45.00
        Jaggery Powder 500g   140.00
        Items: 5
        Total Rs.   1001.00
        Incl. GST   CGST 23.85   SGST 23.85
        UPI Ref 631412345678
        GPay
    """

    @Test fun quantitiesAndUnitPricesWithTaxIncludedInPrices() {
        val r = parse(quantities)
        assertEquals("GREEN VALLEY ORGANICS", r.merchant.value)
        assertEquals("36AADCB2230M1ZU", r.gstin.value)
        assertEquals("20261109-0042", r.receiptNumber.value)
        assertEquals(day(2026, 11, 9), r.date.value)
        assertEquals(11 * 60 + 7, r.minuteOfDay.value)
        assertEquals(
            listOf(
                "Brown Rice 1kg|2.0|9500|19000",
                "Cold Pressed Oil 1L|1.0|41000|41000",
                "Farm Eggs 6pc|3.0|7200|21600",
                "Tomato|0.75|6000|4500",
                "Jaggery Powder 500g|1.0|14000|14000",
            ),
            r.itemSummary(),
        )
        assertEquals(100100L, r.totalMinor.value)
        assertEquals(4770L, r.taxMinor.value)
        assertTrue(r.taxIncludedInPrices)
        assertEquals(PaymentMethods.UPI, r.paymentMethod.value)
    }

    private val barVat = """
        THE COPPER MUG
        Bar & Kitchen
        MG Road, Kochi 682016
        TIN 32AABCK4455D1ZZ
        Invoice 2231
        21/11/2026 22:40
        Description   Qty   Amount
        Draught Beer 500ml   2   560
        Chicken Wings   1   320
        Lime Soda   2   160
        Subtotal   1040.00
        VAT 22% on liquor   123.20
        GST 5% on food   24.00
        S.Chg 10%   104.00
        Total   1,291.20
        Round Off   -0.20
        Grand Total (incl. of all taxes)   1,291.00
        VISA ****4421   1,291.00
    """

    @Test fun barBillWithVatGenericGstAndWholeRupeeAmounts() {
        val r = parse(barVat)
        assertEquals("THE COPPER MUG", r.merchant.value)
        assertEquals("32AABCK4455D1ZZ", r.gstin.value)
        assertEquals("2231", r.receiptNumber.value)
        assertEquals(day(2026, 11, 21), r.date.value)
        assertEquals(22 * 60 + 40, r.minuteOfDay.value)
        assertEquals(
            listOf("Draught Beer 500ml|2.0|28000|56000", "Chicken Wings|1.0|32000|32000", "Lime Soda|2.0|8000|16000"),
            r.itemSummary(),
        )
        assertEquals(104000L, r.subtotalMinor.value)
        assertEquals(12320L + 2400L + 10400L, r.taxMinor.value)
        assertEquals(129100L, r.totalMinor.value)
        assertEquals(PaymentMethods.CARD, r.paymentMethod.value)
    }

    // ───────────────────────── totals ─────────────────────────

    @Test fun neverPicksTotalItemsOrTotalQty() {
        val r = parse(
            """
            CORNER STORE
            Soap   45.00
            Rice   120.00
            Total Items  2
            Total Qty   2
            Total   165.00
            """
        )
        assertEquals(16500L, r.totalMinor.value)
        assertEquals(2, r.items.size)
    }

    @Test fun totalItemsAloneIsNotATotal() {
        val r = parse(
            """
            CORNER STORE
            Soap   45.00
            Rice   120.00
            Total Items  2
            No of items: 2
            """
        )
        // No labelled total: guessed from the items.
        assertEquals(16500L, r.totalMinor.value)
        assertEquals(Confidence.GUESSED, r.totalMinor.confidence)
    }

    @Test fun prefersGrandTotalOverTotalAndSubtotal() {
        val r = parse(
            """
            CAFE
            Coffee   100.00
            Sub Total   100.00
            Total   100.00
            CGST   2.50
            SGST   2.50
            Grand Total   105.00
            Cash Tendered   200.00
            Change   95.00
            """
        )
        assertEquals(10500L, r.totalMinor.value)
        assertEquals(10000L, r.subtotalMinor.value)
        assertEquals(500L, r.taxMinor.value)
        assertEquals(PaymentMethods.CASH, r.paymentMethod.value)
    }

    @Test fun amountPayableAndNetAmountAreTotals() {
        assertEquals(45050L, parse("SHOP\nTea   450.50\nAmount Payable : 450.50").totalMinor.value)
        assertEquals(99900L, parse("SHOP\nShoes   999.00\nNet Amount   Rs 999.00").totalMinor.value)
        assertEquals(120000L, parse("SHOP\nBag   1,200.00\nTOTAL DUE  ₹1,200.00").totalMinor.value)
    }

    @Test fun totalBeforeInclusiveBracketIsUsed() {
        val r = parse("SHOP\nCake   450.00\nTotal 450.00 (incl. GST 21.43)")
        assertEquals(45000L, r.totalMinor.value)
    }

    @Test fun amountsWithRupeeSignRsAndCommas() {
        val r = parse(
            """
            GOLD PALACE JEWELLERS
            Silver Coin 10g   ₹1,250.00
            Gold Ring   Rs.1,25,000.50
            Grand Total   Rs 1,26,250.50/-
            """
        )
        assertEquals(listOf(125000L, 12500050L), r.items.map { it.amountMinor })
        assertEquals(12625050L, r.totalMinor.value)
    }

    @Test fun totalTaxLineIsUsedWhenNoComponentsArePrinted() {
        val r = parse("SHOP\nPen   100.00\nTotal Tax   18.00\nTotal   118.00")
        assertEquals(1800L, r.taxMinor.value)
        assertEquals(11800L, r.totalMinor.value)
    }

    @Test fun igstAndDuplicateTaxSummaryAreNotDoubleCounted() {
        val r = parse(
            """
            ONLINE TRADERS
            Item   Qty   Rate   Amount
            Router   1   2000.00   2000.00
            IGST 18%   360.00
            Total   2360.00
            Tax Summary
            IGST 18%   360.00
            """
        )
        assertEquals(36000L, r.taxMinor.value)
        assertEquals(1, r.taxes.size)
    }

    @Test fun roundOffSign() {
        assertEquals(40L, parse("SHOP\nTea   99.60\nRound Off   0.40\nTotal   100.00").roundOffMinor.value)
        assertEquals(-40L, parse("SHOP\nTea   100.40\nRound Off   -0.40\nTotal   100.00").roundOffMinor.value)
        assertEquals(Confidence.MISSING, parse("SHOP\nTea   100.00\nTotal   100.00").roundOffMinor.confidence)
    }

    @Test fun savingsLinesAreNotDiscounts() {
        val r = parse("SHOP\nTea   100.00\nTotal Savings   25.00\nYou saved 25.00\nTotal   100.00")
        assertEquals(0L, r.discountMinor.value)
        assertEquals(10000L, r.totalMinor.value)
    }

    @Test fun largestAmountIsGuessedWhenNothingIsLabelled() {
        val r = parse("12.00\n380.00\n45.50")
        assertEquals(38000L, r.totalMinor.value)
        assertEquals(Confidence.GUESSED, r.totalMinor.confidence)
        assertEquals(Confidence.MISSING, r.merchant.confidence)
    }

    // ───────────────────────── dates and times ─────────────────────────

    private fun dateOf(line: String) = parse("SHOP\n$line\nTotal 10.00").date

    @Test fun dateFormats() {
        val expected = day(2026, 3, 9)
        assertEquals(expected, dateOf("Date: 09/03/2026").value)
        assertEquals(expected, dateOf("Date: 9-3-26").value)
        assertEquals(expected, dateOf("Dt 09.03.2026").value)
        assertEquals(expected, dateOf("09 Mar 2026").value)
        assertEquals(expected, dateOf("9-MAR-26").value)
        assertEquals(expected, dateOf("9th March, 2026").value)
        assertEquals(expected, dateOf("March 9, 2026").value)
        assertEquals(expected, dateOf("2026-03-09 14:20").value)
        assertEquals(Confidence.FOUND, dateOf("Date: 09/03/2026").confidence)
    }

    @Test fun impossibleDatesAreRejected() {
        assertNull(dateOf("Date: 31/02/2026").value)
        assertNull(dateOf("Date: 32/01/2026").value)
        assertNull(dateOf("Date: 12/13/2026").value)
        assertNull(dateOf("Date: 00/00/0000").value)
        assertNull(dateOf("30 Feb 2026").value)
        assertEquals(Confidence.MISSING, dateOf("Date: 31/02/2026").confidence)
    }

    @Test fun futureDateIsOnlyAGuess() {
        val d = dateOf("Date: 25/12/2026")
        assertEquals(day(2026, 12, 25), d.value)
        assertEquals(Confidence.GUESSED, d.confidence)
    }

    @Test fun billDateIsPreferredOverExpiryDate() {
        val r = parse("MEDICALS\nExp: 01/10/2026\nBill Date: 20/11/2026\nTotal 10.00")
        assertEquals(day(2026, 11, 20), r.date.value)
    }

    @Test fun timeFormats() {
        fun time(line: String) = parse("SHOP\n$line\nTotal 10.00").minuteOfDay.value
        assertEquals(14 * 60 + 5, time("Time: 14:05"))
        assertEquals(14 * 60 + 5, time("Time: 14:05:59"))
        assertEquals(14 * 60 + 5, time("02:05 PM"))
        assertEquals(5, time("12:05 am"))
        assertEquals(12 * 60 + 5, time("12.05 PM"))
        assertNull(time("Time: 25:70"))
        assertNull(time("no time here"))
    }

    // ───────────────────────── other fields ─────────────────────────

    @Test fun gstinWithBadCheckDigitIsFlagged() {
        val r = parse("SHOP\nGSTIN: 27AAPFU0939F1ZX\nTotal 10.00")
        assertEquals("27AAPFU0939F1ZX", r.gstin.value)
        assertFalse(r.gstinValid)
        assertEquals(Confidence.GUESSED, r.gstin.confidence)
    }

    @Test fun gstinWithSpacesAndLowercase() {
        val r = parse("SHOP\ngst no. 27 aapfu 0939 f1zv\nTotal 10.00")
        assertEquals("27AAPFU0939F1ZV", r.gstin.value)
        assertTrue(r.gstinValid)
    }

    @Test fun paymentMethods() {
        fun method(line: String) = parse("SHOP\nTea   10.00\nTotal   10.00\n$line").paymentMethod.value
        assertEquals(PaymentMethods.UPI, method("Paid via PhonePe"))
        assertEquals(PaymentMethods.UPI, method("UPI   10.00"))
        assertEquals(PaymentMethods.CARD, method("Payment: Credit Card"))
        assertEquals(PaymentMethods.CARD, method("RUPAY DEBIT   10.00"))
        assertEquals(PaymentMethods.CASH, method("Cash   10.00"))
        assertEquals("", method("Thank you"))
        assertEquals("", parse("SHOP\nCASH MEMO\nTea   10.00\nTotal   10.00").paymentMethod.value)
    }

    @Test fun nameOnlyWithAmountAndSerialNumbers() {
        val r = parse(
            """
            HARDWARE HOUSE
            1. Hammer   350.00
            2) Nails 1kg   120.00
            3. Paint Brush 2 inch   2   45.00   90.00
            Total   560.00
            """
        )
        assertEquals(
            listOf("Hammer|1.0|35000|35000", "Nails 1kg|1.0|12000|12000", "Paint Brush 2 inch|2.0|4500|9000"),
            r.itemSummary(),
        )
    }

    @Test fun hsnColumnAndTaxCodeLetterAreNotPartOfTheItem() {
        val r = parse(
            """
            MEGA MART
            Item   HSN   Qty   Rate   Amount
            Basmati Rice   1006   2   110.00   220.00 A
            Toor Dal   0713   1   165.00   165.00 B
            Total   385.00
            """
        )
        assertEquals(listOf("Basmati Rice|2.0|11000|22000", "Toor Dal|1.0|16500|16500"), r.itemSummary())
    }

    @Test fun packingChargesAfterTheSubtotalBecomeAnItem() {
        val r = parse(
            """
            BIRYANI POINT
            Chicken Biryani   2   180.00   360.00
            Sub Total   360.00
            Packing Charges   20.00
            Total   380.00
            """
        )
        assertEquals(listOf(36000L, 2000L), r.items.map { it.amountMinor })
        assertEquals(38000L, r.totalMinor.value)
    }

    // ───────────────────────── robustness ─────────────────────────

    @Test fun emptyInputGivesEmptyResult() {
        assertEquals(ParsedReceipt.EMPTY, ReceiptParser.parse(emptyList(), today))
        assertEquals(ParsedReceipt.EMPTY, ReceiptParser.parseText("", today))
        assertEquals(ParsedReceipt.EMPTY, ReceiptParser.parseText("   \n\t\n  ", today))
    }

    @Test fun neverThrowsOnHostileInput() {
        val inputs = listOf(
            "%%%%%%%%%%", "((((((((", "\\d+(\\.\\d+)?", "0", "-", ".", "x x x x x x", "1 x", "x 1", "2 x 3", "@ 5", "Total", "Total Total Total",
            "GSTIN", "GSTIN:", "GST " + "A".repeat(500), "9".repeat(5000), "Date: 99/99/9999", "Date: 1/1/1", "12:99", "Rs Rs Rs", "₹₹₹",
            "CGST SGST IGST VAT", "CGST % % %", "Discount", "Round Off (-)", "İstanbul Kebab 12.00", "अनाज 12.00\nकुल 12.00", "\u0000\u0001\u0002",
            "Item Qty Rate Amount\n1 1 1 1\n2 2 2 2", "Qty Item Amount\n999999999999999999 Soap 5", "a\n".repeat(2000),
            "Total 999999999999999999999.99", "1,2,3,4,5,6.789", "Bill No: ////----", "No. #", "Volume: Rate: Amount: petrol",
            "petrol\nRate 0\nVolume 0\nAmount 0", "Tomato 0.000 kg x 0.00 0.00", "5 kg 5 kg 5 kg", "pcs pcs 3 pcs 4.00",
        )
        for (input in inputs) {
            val r = ReceiptParser.parseText(input, today)
            assertTrue(r.items.all { it.amountMinor >= 0 && it.quantity > 0 })
            assertTrue(r.totalMinor.value >= 0)
        }
        // Deterministic pseudo-random noise.
        val random = java.util.Random(42)
        val alphabet = "abcXYZ 0123456789.,:/-%@x₹()#*\n\t"
        repeat(300) {
            val text = (1..random.nextInt(400)).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
            ReceiptParser.parseText(text, today)
            ReceiptParser.parseText(text, Long.MAX_VALUE / 2)
        }
    }

    @Test fun parsingIsDeterministic() {
        assertEquals(parse(supermarket), parse(supermarket))
        assertEquals(parse(noisy), parse(noisy))
    }
}
