package com.adone.app.feature.receipts.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/** How sure the parser is about a value, so the review screen can point at what needs checking. */
enum class Confidence { FOUND, GUESSED, MISSING }

data class Field<T>(val value: T, val confidence: Confidence)

data class ParsedItem(
    val name: String,
    val quantity: Double,
    val unitPriceMinor: Long,
    val amountMinor: Long,
    val confidence: Confidence,
)

data class TaxLine(val label: String, val amountMinor: Long)

data class ParsedReceipt(
    val merchant: Field<String>,
    val address: Field<String>,
    val phone: Field<String>,
    val gstin: Field<String>,
    /** False when a GSTIN was read but its check digit does not validate (probably a misread character). */
    val gstinValid: Boolean,
    val receiptNumber: Field<String>,
    val date: Field<Long?>,
    val minuteOfDay: Field<Int?>,
    val items: List<ParsedItem>,
    val subtotalMinor: Field<Long>,
    val taxes: List<TaxLine>,
    val taxMinor: Field<Long>,
    val discountMinor: Field<Long>,
    /** Signed: negative when the bill was rounded down. */
    val roundOffMinor: Field<Long>,
    val totalMinor: Field<Long>,
    val paymentMethod: Field<String>,
    /** The item prices already contain the tax lines printed on the receipt. */
    val taxIncludedInPrices: Boolean,
) {
    companion object {
        val EMPTY = ParsedReceipt(
            merchant = Field("", Confidence.MISSING), address = Field("", Confidence.MISSING), phone = Field("", Confidence.MISSING),
            gstin = Field("", Confidence.MISSING), gstinValid = true, receiptNumber = Field("", Confidence.MISSING),
            date = Field(null, Confidence.MISSING), minuteOfDay = Field(null, Confidence.MISSING), items = emptyList(),
            subtotalMinor = Field(0L, Confidence.MISSING), taxes = emptyList(), taxMinor = Field(0L, Confidence.MISSING),
            discountMinor = Field(0L, Confidence.MISSING), roundOffMinor = Field(0L, Confidence.MISSING),
            totalMinor = Field(0L, Confidence.MISSING), paymentMethod = Field("", Confidence.MISSING), taxIncludedInPrices = false,
        )
    }
}

object PaymentMethods {
    const val CASH = "Cash"
    const val CARD = "Card"
    const val UPI = "UPI"
    const val OTHER = "Other"
    val all = listOf(CASH, CARD, UPI, OTHER)
}

/**
 * Turns the text rows of a printed Indian receipt into structured data.
 * Plain deterministic rules (no machine learning); never throws, whatever the input.
 */
object ReceiptParser {
    private const val MAX_LINES = 400
    private const val MAX_LINE = 300
    private const val NAME_MAX = 80

    fun parseText(text: String, today: Long): ParsedReceipt = parse(text.split('\n'), today)

    fun parse(rows: List<String>, today: Long): ParsedReceipt = try {
        doParse(rows, today)
    } catch (e: Throwable) {
        // Throwable keeps the "never throws" promise for Errors too (regex backtracking overflow, no memory).
        ParsedReceipt.EMPTY
    }

    // ───────────────────────── numbers ─────────────────────────

    private class Num(val minor: Long, val value: Double, val decimals: Int, val negative: Boolean, val start: Int, val end: Int) {
        var tokIdx = -1
        /** 0 = bare number, 1 = count unit (pcs, nos), 2 = measure unit (kg, ml). */
        var unit = 0
        /** Looks like an amount of money: two (or one) decimals, or a short whole number. */
        fun priceLike(allowInteger: Boolean = true) = decimals in 1..2 || (allowInteger && decimals == 0 && minor < 1_000_000_00L)
    }

    private val CURRENCY = Regex("""(?<![a-z])(?:rs|inr)\.?(?![a-z])""", RegexOption.IGNORE_CASE)
    private val OCR_ZERO = Regex("""(\d[\d,]*\.)([0-9oO]{2})(?!\w)""")
    private val PCT = Regex("""\d+(?:\.\d+)?\s*%""")
    private val NUM = Regex("""(?<![\w.,/:])(?<!\d-)(\(?-?\s?)((?:\d{1,3}(?:,\d{2,3})+|\d+)(?:\.\d{1,3})?)(?!\w|[.,/:\-]\d)""")

    /** Blanks out percentages ("2.5%") keeping every other character at its position. */
    private fun stripPct(s: String): String = PCT.replace(s) { " ".repeat(it.value.length) }

    private fun clean(raw: String): String {
        var s = raw.take(MAX_LINE).replace('\t', ' ').replace('|', ' ').replace("₹", " ").replace("/-", " ")
        s = CURRENCY.replace(s, " ")
        s = OCR_ZERO.replace(s) { m -> m.groupValues[1] + m.groupValues[2].replace('o', '0').replace('O', '0') }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    private fun toNum(digits: String, negative: Boolean, start: Int, end: Int): Num? {
        val plain = digits.replace(",", "")
        val dot = plain.indexOf('.')
        val whole = if (dot < 0) plain else plain.substring(0, dot)
        if (whole.length > 9) return null
        val decimals = if (dot < 0) 0 else plain.length - dot - 1
        val bd = plain.toBigDecimalOrNull() ?: return null
        return Num(bd.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong(), bd.toDouble(), decimals, negative, start, end)
    }

    private fun scanNums(text: String): List<Num> = NUM.findAll(text).mapNotNull { m ->
        toNum(m.groupValues[2], m.groupValues[1].contains('-'), m.range.first, m.range.last + 1)
    }.toList()

    private class Line(val raw: String) {
        val lower = raw.lowercase()
        val letters = raw.count { it.isLetter() }
        val noPct: String = stripPct(raw)
        val nums: List<Num> by lazy { scanNums(noPct) }
        val prices: List<Num> by lazy { nums.filter { it.priceLike() } }
        var gstin: Gstin.Match? = null
    }

    // ───────────────────────── summary lines ─────────────────────────

    private enum class Kind { COUNT, ROUND, SUBTOTAL, SAVINGS, TAX_TOTAL, DISCOUNT, DISCOUNT_TOTAL, TOTAL, TAX, OTHER }

    private class Summary(val kind: Kind, val amountMinor: Long = 0, val rank: Int = 0, val negative: Boolean = false, val taxes: List<TaxLine> = emptyList())

    private val COUNT = Regex("""total\s*(?:no\.?\s*of\s*)?(?:items?|qty|quantity|pcs|pieces|units|lines|articles|products)\b\W*\d*(?:\.\d+)?|(?:no\.?|number)\s*of\s*(?:items?|pcs|pieces|products)\W*\d*|\bitems?\s*(?:count|sold)\W*\d*""")
    private val ROUND = Regex("""round(?:ed|ing)?\s*-?\s*off|\brounding\b|\br\.?\s*/?\s*off\b|\brnd\.?\s*off""")
    private val SUBTOTAL = Regex("""sub\s*-?\s*total|taxable\s*(?:value|amount|amt)|gross\s*(?:amount|amt|total|value)|basic\s*(?:amount|amt)|(?:total|amount)\s*before""")
    private val SAVINGS = Regex("""you\s*(?:have\s*)?sav|total\s*sav|\bsavings?\b|\bsaved\b|total\s*mrp|mrp\s*total""")
    private val TAX_TOTAL = Regex("""total\s*(?:tax|gst|vat)|\btax\s*(?:total|amount|amt)|\bgst\s*(?:total|amount|amt)""")
    private val DISCOUNT_TOTAL = Regex("""total\s*disc""")
    private val DISCOUNT = Regex("""\b(?:discount|disc)\b""")
    private val DISCOUNT_WEAK = Regex("""\b(?:coupon|promo|offer|less)\b""")
    private val TOTAL3 = Regex("""grand\s*total|\bnet\s*(?:amount|amt|payable|total|pay|value)|(?:amount|amt|total)\s*payable|payable\s*(?:amount|amt)|(?:total|amount|amt)\s*due|(?:bill|invoice)\s*(?:total|amount|amt|value)|total\s*(?:amount|amt|value|bill)|\bto\s*pay\b|total\s*(?:rs|inr)""")
    private val TOTAL2 = Regex("""\btotal\b""")
    private val TOTAL1 = Regex("""^(?:sale )?(?:amount|amt|value)$|^sale$|^net$|^payable$""")
    private val INCL = Regex("""\(?\s*\b(?:incl|inclusive|including)\b""")
    private val TAX_KW = Regex("""\b(?:c\.?\s?gst|s\.?\s?gst|i\.?\s?gst|ut\.?\s?gst|vat|cess|service\s*(?:charge|chg|chrg|tax)s?|serv\.?\s*ch(?:ar)?ge?s?|s\.?\s?chg|gst)\b""")
    private val TAX_ID = Regex("""\b(?:tin|regn?|registration|no|number|num)\b|gstin|#""")
    private val CHARGES = Regex("""\b(?:packing|parcel|delivery|container|handling|convenience|packaging)\b.*\b(?:charges?|chg|fees?)\b""")

    private fun taxLabel(keyword: String): String {
        val k = keyword.filter { it.isLetter() }.uppercase()
        return when {
            k.startsWith("SERV") || k == "SCHG" -> "Service charge"
            else -> k
        }
    }

    private fun classify(line: Line, weakDiscount: Boolean): Summary {
        var t = line.lower
        val counted = COUNT.replace(t, " ")
        if (counted != t) {
            if (!TOTAL2.containsMatchIn(counted) || scanNums(stripPct(counted)).none { it.priceLike() }) return Summary(Kind.COUNT)
            t = counted
        }
        val nums = if (t === line.lower) line.prices else scanNums(stripPct(t)).filter { it.priceLike() }
        fun last() = nums.lastOrNull()
        if (ROUND.containsMatchIn(t)) {
            val n = last() ?: return Summary(Kind.OTHER)
            val negative = n.negative || t.contains("(-)") || Regex("""-\s*\(?\d""").containsMatchIn(t)
            return Summary(Kind.ROUND, n.minor, negative = negative)
        }
        if (SUBTOTAL.containsMatchIn(t)) return last()?.let { Summary(Kind.SUBTOTAL, it.minor) } ?: Summary(Kind.OTHER)
        if (SAVINGS.containsMatchIn(t)) return Summary(Kind.SAVINGS)
        if (TAX_TOTAL.containsMatchIn(t) && !INCL.containsMatchIn(t)) return last()?.let { Summary(Kind.TAX_TOTAL, it.minor) } ?: Summary(Kind.OTHER)
        if (DISCOUNT_TOTAL.containsMatchIn(t)) return last()?.let { Summary(Kind.DISCOUNT_TOTAL, it.minor) } ?: Summary(Kind.OTHER)
        if (DISCOUNT.containsMatchIn(t)) return last()?.let { Summary(Kind.DISCOUNT, it.minor) } ?: Summary(Kind.OTHER)
        val rank = when {
            TOTAL3.containsMatchIn(t) -> 3
            TOTAL2.containsMatchIn(t) -> 2
            else -> 0
        }
        if (rank > 0) {
            // "Total 450.00 (incl. GST 21.43)": the amount is the one before the bracket.
            val cut = INCL.find(t)?.range?.first ?: -1
            val n = (if (cut > 0) nums.lastOrNull { it.end <= cut } else null) ?: last() ?: return Summary(Kind.OTHER)
            return Summary(Kind.TOTAL, n.minor, rank)
        }
        val taxMatches = TAX_KW.findAll(t).toList()
        if (taxMatches.isNotEmpty() && line.gstin == null && !TAX_ID.containsMatchIn(t)) {
            val found = ArrayList<TaxLine>()
            for ((i, m) in taxMatches.withIndex()) {
                val end = if (i + 1 < taxMatches.size) taxMatches[i + 1].range.first else t.length
                val segment = t.substring(m.range.last + 1, end)
                val pct = PCT.find(segment)?.value?.replace(" ", "")
                val n = scanNums(stripPct(segment)).lastOrNull { it.priceLike() } ?: continue
                found.add(TaxLine(taxLabel(m.value) + (pct?.let { " $it" } ?: ""), n.minor))
            }
            if (found.isNotEmpty()) return Summary(Kind.TAX, found.sumOf { it.amountMinor }, taxes = found)
        }
        if (DISCOUNT_WEAK.containsMatchIn(t)) {
            val n = last()
            if (n != null && (weakDiscount || n.negative)) return Summary(Kind.DISCOUNT, n.minor)
        }
        val label = t.replace(Regex("""[^a-z ]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (TOTAL1.matches(label)) return last()?.let { Summary(Kind.TOTAL, it.minor, 1) } ?: Summary(Kind.OTHER)
        return Summary(Kind.OTHER)
    }

    private val ANY_SUMMARY = listOf(ROUND, SUBTOTAL, TAX_TOTAL, DISCOUNT_TOTAL, DISCOUNT, TOTAL3, TOTAL2, TAX_KW)

    private fun isBareLabel(line: Line): Boolean =
        line.prices.isEmpty() && line.letters >= 3 && line.gstin == null && ANY_SUMMARY.any { it.containsMatchIn(line.lower) }

    private fun isBareAmount(line: Line): Boolean = line.letters == 0 && line.nums.size == 1 && line.nums[0].decimals == 2

    /**
     * The recogniser sometimes returns a column of labels followed by the column of their amounts.
     * A run of k labels directly followed by exactly k bare amounts is joined pair by pair.
     */
    private fun joinSplitColumns(lines: List<Line>): List<Line> {
        val out = ArrayList<Line>(lines.size)
        var i = 0
        while (i < lines.size) {
            if (isBareLabel(lines[i])) {
                var j = i
                while (j < lines.size && isBareLabel(lines[j])) j++
                var m = j
                while (m < lines.size && isBareAmount(lines[m])) m++
                val k = j - i
                if (m - j == k) {
                    for (t in 0 until k) out.add(Line(lines[i + t].raw + "   " + lines[j + t].raw))
                    i = m
                    continue
                }
            }
            out.add(lines[i])
            i++
        }
        return out
    }

    // ───────────────────────── header fields ─────────────────────────

    private val TITLE_NOISE = Regex("""^\W*(?:tax\s*invoice|retail\s*invoice|gst\s*invoice|cash\s*(?:memo|bill|receipt)|invoice|bill\s*of\s*supply|original|duplicate|customer\s*copy|merchant\s*copy|welcome|estimate|receipt|bill|credit\s*memo|\(?original)\b""")
    private val META_STRICT = Regex("""^\W*(?:gst|fssai|cin\b|pan\b|tin\b|ph\b|phone|tel\b|mob\b|mobile|contact|email|e-mail|www|http|bill\b|invoice|inv\b|receipt|rcpt|cashier|kot\b|waiter|steward|captain|customer|cust\b|pax\b|covers|terminal|tid\b|mid\b|rrn\b|auth|approval|tender|payment|paid\b|thank|welcome|pump|nozzle|vehicle|density|volume|preset|txn|hsn|doctor|patient|terms|subject|rate\s*/|dl\s*no|d\.l)""")
    private val META_COLON = Regex("""^\W*[a-z][a-z ./]{0,18}\s*[:#]\s*\S""")
    private val ADDRESS_HINT = Regex("""\b\d{6}\b|\b(?:road|rd|street|st|nagar|floor|near|opp|plot|shop|sector|main|cross|lane|colony|layout|market|bazaar|bazar|chowk|complex|mall|building|bldg|phase|block|marg|salai|circle|junction|highway|nh|dist|taluk|post|village|city|town|pin)\b""")
    private val PHONE_LABEL = Regex("""\b(?:ph|phone|tel|mob|mobile|contact|call|cell|helpline)\b[\s.:#\-()a-z]{0,10}?(\+?\d[\d \-()]{6,16}\d)""")
    private val MOBILE = Regex("""(?<!\d)(?:\+?91[\s-]?)?[6-9]\d{9}(?!\d)""")
    private val BILL_STRONG = Regex("""\b(?:bill|invoice|inv|receipt|rcpt|memo|voucher)\b\.?\s*(?:no|num|number|id|#)?\s*[.:#\-]*\s*([a-z0-9][a-z0-9/\-]{0,23})""")
    private val BILL_WEAK = Regex("""\b(?:txn|order|kot|token|ref)\b\.?\s*(?:no|num|number|id|#)?\s*[.:#\-]*\s*([a-z0-9][a-z0-9/\-]{0,23})""")
    private val BILL_BARE = Regex("""^\W*(?:no|#)\s*[.:#\-]*\s*([a-z0-9/\-]*\d[a-z0-9/\-]*)""")
    private val HEADER_WORDS = Regex("""\b(?:items?|description|particulars|product|qty|quantity|rate|price|mrp|amount|amt|total|value|hsn|sl|sno|s\.no|sr|name|batch|exp)\b""")

    private val HEADER_CORE = Regex("""\b(?:items?|description|particulars|product|qty|quantity|rate|price|mrp|hsn|name)\b""")

    private val DATE_DMY =Regex("""(?<![\d/.\-])(\d{1,2})([/.\-])(\d{1,2})\2(\d{4}|\d{2})(?![\d/\-]|\.\d)""")
    private val DATE_YMD = Regex("""(?<![\d/.\-])(\d{4})([/.\-])(\d{1,2})\2(\d{1,2})(?![\d/\-]|\.\d)""")
    private val DATE_DMON = Regex("""(?<![\d/.\-])(\d{1,2})(?:st|nd|rd|th)?[\s\-./,]{0,2}([a-z]{3,9})[\s\-./,']{0,3}(\d{4}|\d{2})(?!\d)""")
    private val DATE_MOND = Regex("""\b([a-z]{3,9})[\s.]{1,2}(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})(?!\d)""")
    private val TIME_12 = Regex("""(?<![\d:.])(\d{1,2})[:.](\d{2})(?::\d{2})?\s*([ap])\.?\s?m\b""")
    private val TIME_24 = Regex("""(?<![\d:.])(\d{1,2}):(\d{2})(?::\d{2})?(?![\d:])""")
    private val MONTHS = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")

    private fun monthOf(word: String): Int? {
        val w = word.lowercase()
        if (w.length < 3) return null
        if (w == "sept") return 9
        val i = MONTHS.indexOfFirst { it.startsWith(w) }
        return if (i >= 0) i + 1 else null
    }

    private fun dateOf(year: Int, month: Int, day: Int): LocalDate? {
        val y = if (year < 100) 2000 + year else year
        if (y !in 2000..2099 || month !in 1..12 || day !in 1..31) return null
        return try { LocalDate.of(y, month, day) } catch (e: Exception) { null }
    }

    private fun datesIn(lower: String): List<LocalDate> {
        val out = ArrayList<LocalDate>()
        DATE_YMD.findAll(lower).forEach { m -> dateOf(m.groupValues[1].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt())?.let(out::add) }
        DATE_DMY.findAll(lower).forEach { m -> dateOf(m.groupValues[4].toInt(), m.groupValues[3].toInt(), m.groupValues[1].toInt())?.let(out::add) }
        DATE_DMON.findAll(lower).forEach { m ->
            monthOf(m.groupValues[2])?.let { mon -> dateOf(m.groupValues[3].toInt(), mon, m.groupValues[1].toInt())?.let(out::add) }
        }
        DATE_MOND.findAll(lower).forEach { m ->
            monthOf(m.groupValues[1])?.let { mon -> dateOf(m.groupValues[3].toInt(), mon, m.groupValues[2].toInt())?.let(out::add) }
        }
        return out
    }

    private fun timeIn(lower: String): Int? {
        TIME_12.find(lower)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h in 1..12 && min in 0..59) return (h % 12 + if (m.groupValues[3] == "p") 12 else 0) * 60 + min
        }
        TIME_24.find(lower)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h in 0..23 && min in 0..59) return h * 60 + min
        }
        return null
    }

    private val PAY_UPI = Regex("""\b(?:upi|gpay|g\s?pay|google\s?pay|phonepe|phone\s?pe|paytm|bhim|bharatpe|qr\s*pay)\b""")
    private val PAY_CARD = Regex("""\b(?:card|visa|master\s?card|rupay|amex|credit|debit|swipe)\b""")
    private val PAY_CASH = Regex("""\bcash\b(?!\s*(?:memo|bill|receipt|back|\s*/\s*credit|counter))""")
    private val PAY_LABEL = Regex("""\b(?:paid|payment|pay\s*mode|mode|tender|tendered|settle|settlement|received|recd)\b""")

    private fun methodIn(lower: String): String? = when {
        PAY_UPI.containsMatchIn(lower) -> PaymentMethods.UPI
        PAY_CARD.containsMatchIn(lower) -> PaymentMethods.CARD
        PAY_CASH.containsMatchIn(lower) -> PaymentMethods.CASH
        else -> null
    }

    // ───────────────────────── items ─────────────────────────

    private val TOKEN_NUM = Regex("""\(?(-?)((?:\d{1,3}(?:,\d{2,3})+|\d+)(?:\.\d{1,3})?)\)?([a-z]{0,4})\.?""")
    private val COUNT_UNITS = setOf("pc", "pcs", "nos", "no", "ea", "pkt", "pkts", "qty", "n", "u", "unit", "units")
    private val MEASURE_UNITS = setOf("kg", "kgs", "g", "gm", "gms", "l", "lt", "ltr", "ltrs", "ml", "mtr", "m")
    private val MULTIPLY = Regex("""(?<=\d)\s*[xX×*@]\s*(?=\d)""")
    private val EXPIRY = Regex("""\d{1,2}[/\-]\d{2,4}""")
    private val FUEL = Regex("""\b(?:petrol|diesel|hsd|cng|xp\s?95|xp\s?100|xtra\s?premium|xtra\s?mile|speed\s?97|power\s?99|ms)\b""")

    private class Columns(val qtyFirst: Boolean, val serial: Boolean, val hsn: Boolean, val batch: Boolean)

    private sealed interface Parsed {
        class Item(val item: ParsedItem) : Parsed
        class NameOnly(val name: String) : Parsed
        class NumbersOnly(val nums: List<Num>, val multiply: Boolean) : Parsed
    }

    private fun tokenNum(token: String, index: Int): Num? {
        val m = TOKEN_NUM.matchEntire(token.lowercase()) ?: return null
        val suffix = m.groupValues[3]
        val unit = when {
            suffix.isEmpty() -> 0
            suffix in COUNT_UNITS -> 1
            suffix in MEASURE_UNITS -> 2
            else -> return null
        }
        return toNum(m.groupValues[2], m.groupValues[1] == "-", 0, 0)?.also { it.tokIdx = index; it.unit = unit }
    }

    private fun near(a: Double, b: Double) = abs(a - b) <= max(0.05, abs(b) * 0.005)

    private fun cleanName(tokens: List<String>): String =
        tokens.joinToString(" ").trim(' ', '-', ':', '.', '*', ',', '=', '_', '#').take(NAME_MAX)

    private fun minorOf(value: Double): Long = (value * 100).roundToLong()

    /** Decides quantity, unit price and amount from the numbers at the end of an item row. Returns the index of the first number used. */
    private fun resolve(nums: List<Num>, multiply: Boolean, allowInteger: Boolean): Pair<Int, ParsedItem>? {
        val k = nums.size
        if (k == 0) return null
        val last = nums[k - 1]
        fun item(qty: Double, unit: Long, amount: Long, c: Confidence) = ParsedItem("", qty, unit, amount, c)
        fun asQty(n: Num) = if (n.value > 0 && n.value <= 100_000) n.value else 1.0

        if (k == 2 && multiply) {
            // "2 x 45.00" with the line amount missing.
            val (q, r) = if (nums[0].decimals == 0 || nums[0].decimals == 3) nums[0] to nums[1] else nums[1] to nums[0]
            if (!r.priceLike(allowInteger) || r.minor <= 0 || q.value <= 0) return null
            return Pair(0, item(asQty(q), r.minor, minorOf(q.value * r.value), Confidence.GUESSED))
        }
        if (!last.priceLike(allowInteger) || (!allowInteger && last.decimals != 2) || last.minor <= 0) return null
        if (k >= 3) {
            // Prefer the two numbers right before the amount, then any earlier pair.
            val pairs = ArrayList<Pair<Int, Int>>()
            pairs.add(k - 3 to k - 2)
            for (j in k - 2 downTo 1) for (i in j - 1 downTo 0) if (!(i == k - 3 && j == k - 2)) pairs.add(i to j)
            for ((i, j) in pairs) {
                val a = nums[i]
                val b = nums[j]
                if (a.value <= 0 || b.value <= 0 || !near(a.value * b.value, last.value)) continue
                val aIsQty = when {
                    a.unit != 0 && b.unit == 0 -> true
                    b.unit != 0 && a.unit == 0 -> false
                    a.decimals == 0 && b.decimals != 0 -> true
                    b.decimals == 0 && a.decimals != 0 -> false
                    a.decimals == 3 -> true
                    b.decimals == 3 -> false
                    else -> true
                }
                val (q, r) = if (aIsQty) a to b else b to a
                return Pair(i, item(asQty(q), r.minor, last.minor, Confidence.FOUND))
            }
            for (q in k - 2 downTo 0) {
                val n = nums[q]
                if (n.decimals == 0 && n.unit != 2 && n.value >= 1 && n.value <= 999) {
                    val rate = nums.getOrNull(q + 1)?.takeIf { q + 1 <= k - 2 && it.decimals == 2 }
                    return Pair(q, item(n.value, rate?.minor ?: minorOf(last.value / n.value), last.minor, Confidence.GUESSED))
                }
            }
            return if (nums[k - 2].decimals == 2) Pair(k - 2, item(1.0, last.minor, last.minor, Confidence.GUESSED))
            else Pair(k - 1, item(1.0, last.minor, last.minor, Confidence.GUESSED))
        }
        if (k == 2) {
            val a = nums[0]
            return when {
                a.decimals == 2 && a.minor == last.minor -> Pair(0, item(1.0, last.minor, last.minor, Confidence.FOUND))
                (a.decimals == 0 && a.unit != 2 && a.value >= 1 && a.value <= 99) || (a.unit == 1 && a.value > 0) || (a.decimals == 3 && a.value > 0) ->
                    Pair(0, item(a.value, minorOf(last.value / a.value), last.minor, Confidence.GUESSED))
                a.decimals == 2 && a.minor > 0 && last.minor % a.minor == 0L && last.minor / a.minor in 2..99 ->
                    Pair(0, item((last.minor / a.minor).toDouble(), a.minor, last.minor, Confidence.GUESSED))
                a.decimals == 2 -> Pair(0, item(1.0, last.minor, last.minor, Confidence.GUESSED))
                else -> Pair(1, item(1.0, last.minor, last.minor, Confidence.FOUND))
            }
        }
        return Pair(0, item(1.0, last.minor, last.minor, Confidence.FOUND))
    }

    private fun parseItemLine(line: Line, allowInteger: Boolean, cols: Columns?): Parsed? {
        val tokens = MULTIPLY.replace(line.noPct, " x ").split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        var idx = tokens.lastIndex
        // A single tax-code letter printed after the amount ("45.00 A").
        if (idx >= 1 && tokens[idx].length == 1 && tokens[idx][0].isLetter() && tokenNum(tokens[idx - 1], idx - 1)?.decimals == 2) idx--
        val nums = ArrayList<Num>()
        var multiply = false
        var pendingUnit = 0
        while (idx >= 0) {
            val t = tokens[idx]
            val n = tokenNum(t, idx)
            if (n != null) {
                if (n.unit == 0) n.unit = pendingUnit
                pendingUnit = 0
                nums.add(0, n)
                idx--
                continue
            }
            val word = t.lowercase().trimEnd('.')
            val beforeText = if (idx > 0) tokens[idx - 1].lowercase().trimEnd('.') else ""
            val beforeNum = if (idx > 0) tokenNum(tokens[idx - 1], idx - 1) != null else false
            val isUnit = word in COUNT_UNITS || word in MEASURE_UNITS
            val joins = (word == "x" || word == "=") && (beforeNum || beforeText in COUNT_UNITS || beforeText in MEASURE_UNITS)
            if (nums.isNotEmpty() && (joins || (isUnit && beforeNum))) {
                if (word == "x") multiply = true
                pendingUnit = if (word in COUNT_UNITS) 1 else if (word in MEASURE_UNITS) 2 else 0
                idx--
                continue
            }
            break
        }
        var nameTokens = tokens.subList(0, idx + 1).toMutableList()
        // "Qty  Item  Amount" layouts print the quantity first.
        var lead: Num? = null
        if (cols?.qtyFirst == true && nameTokens.size >= 2) {
            val n = tokenNum(nameTokens[0], 0)
            if (n != null && n.value > 0 && n.value <= 100_000 && (n.decimals == 0 || n.decimals == 3)) {
                lead = n
                nameTokens.removeAt(0)
            }
        }
        val nameLetters = nameTokens.sumOf { t -> t.count { it.isLetter() } }
        if (nums.isEmpty()) return if (nameLetters >= 2) Parsed.NameOnly(cleanName(nameTokens)) else null
        if (nameLetters < 2) return Parsed.NumbersOnly(nums, multiply)

        var (first, item) = resolve(nums, multiply, allowInteger) ?: return Parsed.NameOnly(cleanName(tokens))
        // Numbers in front of the ones used belong to the name ("Atta 5 kg", "Milk 500").
        nameTokens = tokens.subList(if (lead != null) 1 else 0, nums[first].tokIdx.coerceAtLeast(if (lead != null) 1 else 0)).toMutableList()
        while (nameTokens.isNotEmpty() && nameTokens.last().lowercase() == "x") nameTokens.removeAt(nameTokens.lastIndex)
        if (lead != null) {
            val amount = item.amountMinor / 100.0
            item = when {
                near(lead.value * item.unitPriceMinor / 100.0, amount) -> item.copy(quantity = lead.value, confidence = Confidence.FOUND)
                item.quantity == 1.0 -> item.copy(quantity = lead.value, unitPriceMinor = minorOf(amount / lead.value), confidence = Confidence.GUESSED)
                else -> item
            }
        }
        // Serial number column, or "1." / "2)" in front of the name.
        if (nameTokens.size >= 2) {
            val head = nameTokens[0]
            val serialLike = Regex("""\d{1,3}[.)]?""").matches(head)
            if (serialLike && (cols?.serial == true || head.endsWith(".") || head.endsWith(")"))) nameTokens.removeAt(0)
        }
        if (cols?.batch == true) {
            val hadExpiry = nameTokens.size >= 2 && EXPIRY.matches(nameTokens.last())
            if (hadExpiry) nameTokens.removeAt(nameTokens.lastIndex)
            if (hadExpiry && nameTokens.size >= 2) {
                val b = nameTokens.last()
                if (b.length >= 4 && b.any { it.isDigit() } && b.any { it.isLetter() } && b == b.uppercase()) nameTokens.removeAt(nameTokens.lastIndex)
            }
        }
        if (cols?.hsn == true) {
            while (nameTokens.size >= 2 && Regex("""\d{4,8}""").matches(nameTokens.last())) nameTokens.removeAt(nameTokens.lastIndex)
        }
        val name = cleanName(nameTokens)
        if (name.count { it.isLetter() } < 2) return Parsed.NumbersOnly(nums, multiply)
        return Parsed.Item(item.copy(name = name))
    }

    // ───────────────────────── main ─────────────────────────

    private fun doParse(rows: List<String>, today: Long): ParsedReceipt {
        val base = rows.asSequence().take(MAX_LINES).map { clean(it) }.filter { it.isNotEmpty() }.map { Line(it) }.toList()
        if (base.isEmpty()) return ParsedReceipt.EMPTY
        base.forEach { it.gstin = Gstin.find(it.raw) }
        val lines = joinSplitColumns(base)
        lines.forEach { if (it.gstin == null) it.gstin = Gstin.find(it.raw) }

        // GSTIN
        val gstinLine = lines.firstOrNull { it.gstin?.checkDigitValid == true } ?: lines.firstOrNull { it.gstin != null }
        val gstinMatch = gstinLine?.gstin
        val gstin = when {
            gstinMatch == null -> Field("", Confidence.MISSING)
            gstinMatch.checkDigitValid -> Field(gstinMatch.value, Confidence.FOUND)
            else -> Field(gstinMatch.value, Confidence.GUESSED)
        }

        // Summary lines
        val firstPass = lines.map { classify(it, weakDiscount = false) }
        fun endsItems(k: Kind) = k == Kind.COUNT || k == Kind.SUBTOTAL || k == Kind.TOTAL || k == Kind.TAX || k == Kind.TAX_TOTAL || k == Kind.DISCOUNT_TOTAL

        // Column header of the item table: at least two column words, one of which names an item column.
        val headerIdx = lines.withIndex().indexOfFirst { (i, l) ->
            l.nums.none { it.decimals == 2 } && firstPass[i].kind == Kind.OTHER && l.gstin == null &&
                HEADER_WORDS.findAll(l.lower).map { it.value }.toSet().size >= 2 && HEADER_CORE.containsMatchIn(l.lower) &&
                !META_COLON.containsMatchIn(l.lower)
        }
        val cols = if (headerIdx >= 0) {
            val h = lines[headerIdx].lower
            val qtyPos = Regex("""\b(?:qty|quantity)\b""").find(h)?.range?.first ?: -1
            val namePos = Regex("""\b(?:items?|description|particulars|product|name)\b""").find(h)?.range?.first ?: -1
            Columns(
                qtyFirst = qtyPos >= 0 && namePos >= 0 && qtyPos < namePos,
                serial = Regex("""\b(?:sl|sno|s\.no|sr)\b|#""").containsMatchIn(h),
                hsn = h.contains("hsn"), batch = h.contains("batch") || Regex("""\bexp""").containsMatchIn(h),
            )
        } else null

        // Dates and times
        val today0 = LocalDate.ofEpochDay(today)
        var date: Field<Long?> = Field(null, Confidence.MISSING)
        var dateLine = -1
        run {
            var bestScore = -1
            for ((i, l) in lines.withIndex()) {
                if (l.gstin != null && !l.lower.contains("date")) continue
                for (d in datesIn(l.lower)) {
                    val future = d.isAfter(today0.plusDays(1))
                    val labelled = Regex("""\b(?:date|dated|dt)\b""").containsMatchIn(l.lower)
                    val other = Regex("""\b(?:exp|expiry|mfg|valid|due|best\s*before|dob)\b""").containsMatchIn(l.lower)
                    val score = (if (!future) 4 else 0) + (if (!other) 2 else 0) + (if (labelled) 1 else 0)
                    if (score > bestScore) {
                        bestScore = score
                        dateLine = i
                        date = Field(d.toEpochDay(), if (future || other || d.isBefore(today0.minusYears(10))) Confidence.GUESSED else Confidence.FOUND)
                    }
                }
            }
        }
        var time: Field<Int?> = Field(null, Confidence.MISSING)
        run {
            val order = ArrayList<Int>()
            if (dateLine >= 0) order.add(dateLine)
            lines.indices.filter { lines[it].lower.contains("time") }.forEach(order::add)
            if (dateLine >= 0) { order.add(dateLine + 1); order.add(dateLine - 1) }
            lines.indices.forEach(order::add)
            for (i in order) {
                val l = lines.getOrNull(i) ?: continue
                val t = timeIn(l.lower) ?: continue
                time = Field(t, Confidence.FOUND)
                break
            }
        }

        // Merchant: the first prominent line that is mostly words.
        var merchantIdx = -1
        for ((i, l) in lines.withIndex()) {
            if (i >= 8) break
            val digits = l.raw.count { it.isDigit() }
            if (l.letters < 3 || digits >= l.letters || l.gstin != null) continue
            if (TITLE_NOISE.containsMatchIn(l.lower) || META_STRICT.containsMatchIn(l.lower) || META_COLON.containsMatchIn(l.lower)) continue
            if (l.nums.any { it.decimals == 2 } || datesIn(l.lower).isNotEmpty() || firstPass[i].kind != Kind.OTHER || i == headerIdx) continue
            merchantIdx = i
            break
        }
        val merchant = if (merchantIdx < 0) Field("", Confidence.MISSING) else Field(
            lines[merchantIdx].raw.trim(' ', '*', '=', '-', '_', '#', '~', '.').take(NAME_MAX),
            if (merchantIdx <= 2) Confidence.FOUND else Confidence.GUESSED,
        )

        // Address: the wordy lines right under the merchant name.
        val addressLines = ArrayList<Int>()
        if (merchantIdx >= 0) {
            var i = merchantIdx + 1
            while (i < lines.size && addressLines.size < 4) {
                val l = lines[i]
                val stop = l.letters < 3 || l.gstin != null || i == headerIdx || firstPass[i].kind != Kind.OTHER ||
                    META_STRICT.containsMatchIn(l.lower) || TITLE_NOISE.containsMatchIn(l.lower) || l.nums.any { it.decimals == 2 } ||
                    datesIn(l.lower).isNotEmpty() || PHONE_LABEL.containsMatchIn(l.lower) ||
                    (META_COLON.containsMatchIn(l.lower) && !ADDRESS_HINT.containsMatchIn(l.lower))
                if (stop) break
                addressLines.add(i)
                i++
            }
        }
        val addressText = addressLines.joinToString(", ") { lines[it].raw.trim(' ', ',', '.') }.take(200)
        val address = when {
            addressText.isEmpty() -> Field("", Confidence.MISSING)
            ADDRESS_HINT.containsMatchIn(addressText.lowercase()) -> Field(addressText, Confidence.FOUND)
            else -> Field(addressText, Confidence.GUESSED)
        }

        // Phone
        var phone = Field("", Confidence.MISSING)
        for (l in lines) {
            val m = PHONE_LABEL.find(l.lower) ?: continue
            phone = Field(m.groupValues[1].trim().take(20), Confidence.FOUND)
            break
        }
        if (phone.confidence == Confidence.MISSING) {
            for (l in lines.take(10)) {
                if (l.gstin != null) continue
                val m = MOBILE.find(l.raw) ?: continue
                phone = Field(m.value.trim(), Confidence.GUESSED)
                break
            }
        }

        // Bill number
        var receiptNumber = Field("", Confidence.MISSING)
        fun billFrom(regex: Regex, confidence: Confidence): Boolean {
            for (l in lines) {
                if (l.gstin != null && !l.lower.contains("bill") && !l.lower.contains("inv")) continue
                for (m in regex.findAll(l.lower)) {
                    val v = m.groupValues[1]
                    val r = m.groups[1]?.range ?: continue
                    val startsDate = DATE_DMY.find(l.lower, r.first)?.range?.first == r.first || DATE_YMD.find(l.lower, r.first)?.range?.first == r.first ||
                        DATE_DMON.find(l.lower, r.first)?.range?.first == r.first
                    if (v.none { it.isDigit() } || startsDate) continue
                    val source = if (l.raw.length == l.lower.length) l.raw else l.lower.uppercase()
                    receiptNumber = Field(source.substring(r.first, r.last + 1).trim('-', '/').take(40), confidence)
                    return true
                }
            }
            return false
        }
        if (!billFrom(BILL_STRONG, Confidence.FOUND) && !billFrom(BILL_WEAK, Confidence.GUESSED)) billFrom(BILL_BARE, Confidence.GUESSED)

        // Items
        val zoneStart = if (headerIdx >= 0) headerIdx + 1 else max(merchantIdx + 1, 0)
        var zoneEnd = lines.size
        for (i in zoneStart until lines.size) if (endsItems(firstPass[i].kind)) { zoneEnd = i; break }
        val summaries = lines.mapIndexed { i, l -> if (i >= zoneEnd) classify(l, weakDiscount = true) else firstPass[i] }
        val allowInteger = headerIdx >= 0
        val items = ArrayList<ParsedItem>()
        var pending: String? = null
        for (i in zoneStart until zoneEnd) {
            val l = lines[i]
            val meta = summaries[i].kind != Kind.OTHER || l.gstin != null || i in addressLines || i == merchantIdx ||
                (i == dateLine && l.nums.none { it.decimals == 2 }) ||
                (if (allowInteger) META_STRICT.containsMatchIn(l.lower) && (l.raw.contains(':') || l.raw.contains('#'))
                else META_STRICT.containsMatchIn(l.lower) || META_COLON.containsMatchIn(l.lower)) ||
                (Regex("""^\W*(?:date|dated|dt|time)\b""").containsMatchIn(l.lower) && (datesIn(l.lower).isNotEmpty() || timeIn(l.lower) != null))
            if (meta) { pending = null; continue }
            when (val p = parseItemLine(l, allowInteger, cols)) {
                is Parsed.Item -> { items.add(p.item); pending = null }
                is Parsed.NameOnly -> pending = p.name.takeIf { it.count(Char::isLetter) >= 2 }
                is Parsed.NumbersOnly -> {
                    val name = pending
                    pending = null
                    if (name != null) resolve(p.nums, p.multiply, allowInteger)?.let { items.add(it.second.copy(name = name)) }
                }
                null -> pending = null
            }
        }
        // Extra charges printed among the totals count as lines of the bill.
        for (i in zoneEnd until lines.size) {
            val l = lines[i]
            if (summaries[i].kind == Kind.OTHER && CHARGES.containsMatchIn(l.lower)) {
                val n = l.prices.lastOrNull() ?: continue
                if (n.minor > 0) items.add(ParsedItem(l.raw.substring(0, l.nums.firstOrNull()?.start ?: l.raw.length).let { cleanName(listOf(it)) }.ifBlank { "Charges" }, 1.0, n.minor, n.minor, Confidence.FOUND))
            }
        }
        // Fuel slips print labelled values instead of an item row.
        if (items.isEmpty()) fuelItem(lines)?.let(items::add)

        // Totals
        val itemsSum = items.sumOf { it.amountMinor }
        val subtotalFound = summaries.lastOrNull { it.kind == Kind.SUBTOTAL }
        val subtotal = when {
            subtotalFound != null -> Field(subtotalFound.amountMinor, Confidence.FOUND)
            items.isNotEmpty() -> Field(itemsSum, Confidence.GUESSED)
            else -> Field(0L, Confidence.MISSING)
        }
        val taxLines = LinkedHashMap<String, TaxLine>()
        summaries.filter { it.kind == Kind.TAX }.flatMap { it.taxes }.forEach { taxLines.putIfAbsent(it.label.uppercase() + "|" + it.amountMinor, it) }
        var taxes = taxLines.values.toList()
        if (taxes.any { it.label.matches(Regex("""(?:CGST|SGST|IGST|UTGST).*""")) }) taxes = taxes.filter { !it.label.startsWith("GST") }
        val taxTotal = summaries.lastOrNull { it.kind == Kind.TAX_TOTAL }
        val tax = when {
            taxes.isNotEmpty() -> Field(taxes.sumOf { it.amountMinor }, Confidence.FOUND)
            taxTotal != null -> Field(taxTotal.amountMinor, Confidence.FOUND)
            else -> Field(0L, Confidence.MISSING)
        }
        if (taxes.isEmpty() && taxTotal != null) taxes = listOf(TaxLine("Tax", taxTotal.amountMinor))
        val discountTotal = summaries.lastOrNull { it.kind == Kind.DISCOUNT_TOTAL }
        val discountParts = summaries.filter { it.kind == Kind.DISCOUNT }
        val discount = when {
            discountTotal != null -> Field(discountTotal.amountMinor, Confidence.FOUND)
            discountParts.isNotEmpty() -> Field(discountParts.sumOf { it.amountMinor }, Confidence.FOUND)
            else -> Field(0L, Confidence.MISSING)
        }
        val round = summaries.lastOrNull { it.kind == Kind.ROUND }
        val roundOff = if (round == null) Field(0L, Confidence.MISSING) else Field(if (round.negative) -round.amountMinor else round.amountMinor, Confidence.FOUND)

        val bestRank = summaries.filter { it.kind == Kind.TOTAL }.maxOfOrNull { it.rank } ?: 0
        val totalFound = summaries.lastOrNull { it.kind == Kind.TOTAL && it.rank == bestRank }
        val total = when {
            totalFound != null -> Field(totalFound.amountMinor, if (bestRank >= 2) Confidence.FOUND else Confidence.GUESSED)
            items.isNotEmpty() -> Field(max(0L, itemsSum + tax.value - discount.value + roundOff.value), Confidence.GUESSED)
            else -> {
                val largest = lines.flatMap { l -> if (l.gstin != null) emptyList() else l.nums.filter { it.decimals == 2 } }.maxOfOrNull { it.minor }
                if (largest != null && largest > 0) Field(largest, Confidence.GUESSED) else Field(0L, Confidence.MISSING)
            }
        }
        val exclusive = itemsSum + tax.value - discount.value + roundOff.value
        val inclusive = itemsSum - discount.value + roundOff.value
        val taxIncluded = items.isNotEmpty() && tax.value > 0 && total.confidence != Confidence.MISSING &&
            abs(exclusive - total.value) > ReceiptMath.TOLERANCE_MINOR && abs(inclusive - total.value) <= ReceiptMath.TOLERANCE_MINOR

        // Payment method
        var payment = Field("", Confidence.MISSING)
        run {
            for (l in lines) if (PAY_LABEL.containsMatchIn(l.lower)) methodIn(l.lower)?.let { payment = Field(it, Confidence.FOUND); return@run }
            for (i in lines.indices.reversed()) {
                val l = lines[i]
                if (i <= merchantIdx || i in addressLines || l.prices.isEmpty()) continue
                if (i < zoneEnd && i >= zoneStart) continue
                methodIn(l.lower)?.let { payment = Field(it, Confidence.FOUND); return@run }
            }
            for (i in lines.indices.reversed()) {
                if (i <= merchantIdx || i in addressLines || (i in zoneStart until zoneEnd)) continue
                methodIn(lines[i].lower)?.let { payment = Field(it, Confidence.GUESSED); return@run }
            }
        }

        return ParsedReceipt(
            merchant = merchant, address = address, phone = phone, gstin = gstin, gstinValid = gstinMatch?.checkDigitValid ?: true,
            receiptNumber = receiptNumber, date = date, minuteOfDay = time, items = items, subtotalMinor = subtotal, taxes = taxes,
            taxMinor = tax, discountMinor = discount, roundOffMinor = roundOff, totalMinor = total, paymentMethod = payment,
            taxIncludedInPrices = taxIncluded,
        )
    }

    private fun fuelItem(lines: List<Line>): ParsedItem? {
        val productLine = lines.firstOrNull { FUEL.containsMatchIn(it.lower) } ?: return null
        val product = FUEL.find(productLine.lower)!!.value.uppercase()
        val rateRegex = Regex("""\b(?:rate|price)\b""")
        fun labelled(regex: Regex, skip: Regex? = null): Num? {
            for (l in lines) {
                if (skip != null && skip.containsMatchIn(l.lower)) continue
                val m = regex.find(l.lower) ?: continue
                if (m.range.last + 1 > l.noPct.length) continue
                scanNums(l.noPct.substring(m.range.last + 1)).firstOrNull { it.value > 0 }?.let { return it }
            }
            return null
        }
        val rate = labelled(rateRegex) ?: return null
        val volume = labelled(Regex("""\b(?:volume|vol|qty|quantity)\b|^\W*(?:litres?|liters?|ltrs?)\b"""), skip = rateRegex) ?: return null
        if (volume.value > 10_000) return null
        val amount = labelled(Regex("""\b(?:amount|amt|sale|total)\b"""), skip = rateRegex)
        val amountMinor = amount?.minor ?: minorOf(volume.value * rate.value)
        return ParsedItem(product, volume.value, rate.minor, amountMinor, if (amount != null && near(volume.value * rate.value, amount.value)) Confidence.FOUND else Confidence.GUESSED)
    }
}
