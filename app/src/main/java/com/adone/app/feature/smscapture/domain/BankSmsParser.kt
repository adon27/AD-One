package com.adone.app.feature.smscapture.domain

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class SmsDirection { DEBIT, CREDIT }
enum class SmsInstrument { ACCOUNT, CARD, UPI, WALLET }
enum class SmsConfidence { LOW, MEDIUM, HIGH }

enum class SenderKind {
    /** A registered sender header that names a known bank, card or wallet ("VM-HDFCBK"). */
    BANK_HEADER,
    /** A registered sender header of some other business ("AD-SWIGGY"). */
    HEADER,
    /** A short numeric code ("56161"). */
    SHORT_CODE,
    /** An ordinary phone number. Banks never send alerts from one; fraudsters do. */
    PERSONAL_NUMBER,
    UNKNOWN,
}

data class SenderInfo(val kind: SenderKind, val bank: String?)

/** What one bank message says. Amounts are minor units (paise) of [currency]. */
data class ParsedSms(
    val direction: SmsDirection,
    val amountMinor: Long,
    /** ISO code; "INR" unless the message names another currency (then [confidence] is LOW). */
    val currency: String,
    /** Last 2 to 4 digits of the account or card, digits only. */
    val accountHint: String?,
    val instrument: SmsInstrument,
    /** Merchant, UPI id or person, cleaned; null when the message does not name one. */
    val counterparty: String?,
    /** UPI reference / transaction id / UTR, upper case. */
    val reference: String?,
    val balanceMinor: Long?,
    /** The date written in the message, else the day it was received. */
    val dateEpochDay: Long,
    val confidence: SmsConfidence,
    val fromPersonalNumber: Boolean,
    /** Bank or wallet name for display, from the sender header or the text. */
    val bank: String?,
    /** A [SmsCategories] key such as "food" or "salary", or null. */
    val categoryKey: String?,
)

/** Collapses every run of white space and control characters into one space, so line breaks never matter. */
internal fun squash(s: String): String {
    val sb = StringBuilder(s.length)
    var gap = false
    for (c in s) {
        if (c.isWhitespace() || c.isISOControl() || c == '​' || c == '﻿') { gap = true; continue }
        if (gap && sb.isNotEmpty()) sb.append(' ')
        gap = false
        sb.append(c)
    }
    return sb.toString()
}

object SmsSender {
    // "VM-HDFCBK", "JD-SBIUPI", newer "VM-HDFCBK-S" (S/T/P/G = service, transactional, promotional, government),
    // and the bare header some phones show ("HDFCBK").
    private val HEADER = Regex("""^(?:[A-Z]{2}-)?([A-Z][A-Z0-9]{2,10})(?:-[STPG])?$""")

    /** Matched anywhere in the header. */
    private val LONG_TOKENS = listOf(
        "SBICRD" to "SBI Card", "HDFC" to "HDFC Bank", "ICICI" to "ICICI Bank", "AXIS" to "Axis Bank", "KOTAK" to "Kotak Bank",
        "IDFC" to "IDFC FIRST Bank", "YESB" to "Yes Bank", "INDUS" to "IndusInd Bank", "FEDB" to "Federal Bank",
        "CANB" to "Canara Bank", "CANARA" to "Canara Bank", "UNION" to "Union Bank", "UBOI" to "Union Bank",
        "AUBANK" to "AU Bank", "AUBNK" to "AU Bank", "AUSFB" to "AU Bank", "PAYTM" to "Paytm", "APAY" to "Amazon Pay",
        "AMZNPY" to "Amazon Pay", "IDBI" to "IDBI Bank", "HSBC" to "HSBC", "CITI" to "Citibank", "INDBNK" to "Indian Bank",
        "CENTBK" to "Central Bank", "MAHABK" to "Bank of Maharashtra", "BANDHN" to "Bandhan Bank", "AIRBNK" to "Airtel Payments Bank",
        "PHONPE" to "PhonePe", "MOBIKW" to "MobiKwik", "ONECRD" to "OneCard", "AMEX" to "American Express", "RBLB" to "RBL Bank",
        "RBLCRD" to "RBL Bank", "DBSB" to "DBS Bank", "SCBANK" to "Standard Chartered", "KVBANK" to "Karur Vysya Bank",
    )

    /** Three letters are too short to match anywhere in a header: only at its start or end ("SBIUPI", "ATMSBI"). */
    private val EDGE_TOKENS = listOf(
        "SBI" to "SBI", "PNB" to "PNB", "BOB" to "Bank of Baroda", "BOI" to "Bank of India", "IOB" to "Indian Overseas Bank",
        "UCO" to "UCO Bank", "RBL" to "RBL Bank", "DBS" to "DBS Bank", "SCB" to "Standard Chartered", "KVB" to "Karur Vysya Bank",
    )

    fun bankOf(header: String): String? {
        LONG_TOKENS.firstOrNull { header.contains(it.first) }?.let { return it.second }
        return EDGE_TOKENS.firstOrNull { header.startsWith(it.first) || header.endsWith(it.first) }?.second
    }

    fun classify(sender: String?): SenderInfo {
        val s = sender?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (s.isEmpty() || s.length > 40) return SenderInfo(SenderKind.UNKNOWN, null)
        if (s.all { it in '0'..'9' || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' }) {
            val digits = s.count { it in '0'..'9' }
            return SenderInfo(
                when {
                    digits >= 10 -> SenderKind.PERSONAL_NUMBER
                    digits in 3..9 -> SenderKind.SHORT_CODE
                    else -> SenderKind.UNKNOWN
                },
                null,
            )
        }
        val core = HEADER.matchEntire(s)?.groupValues?.get(1) ?: return SenderInfo(SenderKind.UNKNOWN, null)
        val bank = bankOf(core)
        return SenderInfo(if (bank != null) SenderKind.BANK_HEADER else SenderKind.HEADER, bank)
    }
}

object SmsKey {
    private val WS = Regex("""\s+""")

    /**
     * Identity of one message for "already added": the same sender, text and minute always give the same key,
     * so a message can be offered and added once however often the inbox is scanned. Only this hash is stored.
     */
    fun of(sender: String?, body: String?, receivedMillis: Long): String {
        val s = WS.replace(sender.orEmpty().trim().uppercase(Locale.ROOT), "")
        val b = WS.replace(body.orEmpty().trim(), " ").lowercase(Locale.ROOT)
        val minute = Math.floorDiv(receivedMillis, 60_000L)
        val digest = MessageDigest.getInstance("SHA-256").digest("$s\n$b\n$minute".toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(64)
        for (byte in digest) hex.append((byte.toInt() and 0xff).toString(16).padStart(2, '0'))
        return "sms:" + hex.substring(0, 24)
    }
}

/**
 * Turns one Indian bank / card / UPI / wallet alert into a [ParsedSms], or null when the message is not a
 * completed transaction. Plain rules only: nothing here learns, guesses from history or touches Android.
 *
 * The order matters. A message is thrown out first (one-time codes, promotions, things that have not happened
 * yet, failures) and only then read, because scam and marketing texts are written to look like alerts.
 * When in doubt the answer is null: a missed message costs the user one manual entry, a wrong one costs trust.
 */
object BankSmsParser {
    /** Bank alerts are well under 500 characters; anything much longer is not one (and long input is where regexes get slow). */
    const val MAX_BODY = 1200
    private const val MAX_MINOR = 99_999_999_999_99L
    private val I = RegexOption.IGNORE_CASE

    private fun any(vararg parts: String) = Regex(parts.joinToString("|"), I)

    // ── Messages that are never transactions ──

    private val OTP = any(
        """\botps?\b""", """\bo\.t\.p\b""", """\bone[\s-]?time\s+(?:password|passcode|pin|code)\b""",
        """\bverification\s+code\b""", """\bsecurity\s+code\b""", """\bauth(?:entication|orization|orisation)?\s+code\b""",
        """\bpasscode\b""", """\blogin\s+code\b""", """\bcode\s*(?:is|:)\s*\d{4,8}\b""",
        """\b\d{4,8}\s+is\s+(?:your|the)\s+(?:code|password|pin)\b""",
    )

    private val PROMO = any(
        """\bpre[\s-]?approved\b""", """\bpre[\s-]?qualified\b""", """\bcashback\s+(?:of\s+)?up\s?to\b""",
        """\bup\s?to\s+(?:rs|inr|₹)""", """\bupto\b""", """\bwin\b""", """\bwon\b""", """\bwinner\b""", """\boffers?\b""",
        """\bloan\s+(?:offer|of\s+up|up\s?to|approved|sanction|eligib|available|is\s+ready|@)""",
        """\b(?:personal|instant|home|gold|car|business)\s+loan\b(?!\s+(?:emi|a/c|ac|account))""",
        """\bapply\s+now\b""", """\bclick\s+here\b""", """\bcongrat""", """\beligible\b""", """\bt\s?&\s?c\b""", """\btnc\b""",
        """\blimited\s+(?:period|time)\b""", """\bhurry\b""", """\bdiscount\b""", """%\s*off\b""", """\bflat\s+(?:rs|inr|₹|\d)""",
        """\blucky\b""", """\bprize\b""", """\blottery\b""", """\bjackpot\b""", """\bvoucher\b""", """\bcoupon\b""",
        """\bget\s+(?:up\s?to|flat|extra|instant|rs|inr|₹|a\s+loan|loan)""", """\bearn\s+(?:up\s?to|rs|inr|₹|\d)""",
        """\bkyc\b""", """\bbuy\s+now\b""", """\bshop\s+now\b""",
    )

    /** Announced, asked for or owed, but not done. */
    private val FUTURE = any(
        """\bwill\s+be\s+(?:auto[\s-]?)?(?:debited|deducted|charged|presented|processed|reversed|refunded|levied|recovered|due|credited(?!\s+to\s+(?:the\s+)?(?:beneficiary|payee|recipient|receiver)))""",
        """\b(?:would|shall|to)\s+be\s+(?:auto[\s-]?)?(?:debited|deducted|charged|credited|paid)\b""",
        """\bis\s+due\b""", """\bare\s+due\b""", """\bdue\s+(?:on|by|date|dt|for|amount|amt|of|is|in|today|tomorrow)\b""",
        """\b(?:payment|amount|amt|total|min(?:imum)?\.?|emi|bill|premium|instal?lment)\s+(?:amt\.?\s+|amount\s+)?due\b""",
        """\boverdue\b""", """\bdues\b""", """\brequest(?:ed|s)?\b""", """\bscheduled\b""", """\bupcoming\b""", """\breminder\b""",
        """\bbill\s+(?:is\s+|has\s+been\s+)?generated\b""", """\bstatement\b""",
        """\b(?:make|complete|clear)\s+(?:the\s+|your\s+)?payment\b""", """\bplease\s+pay\b""",
        """\bpay\s+(?:now|by|before|rs\.?|inr|₹|your|the|via|using|online|immediately)\b""", """\bto\s+pay\b""",
        """\brefund[^.]{0,40}\binitiated\b""", """\bpending\b""",
    )

    /** Setting up or announcing a mandate is not a payment; a mandate that was actually charged says "debited". */
    private val MANDATE = any("""\be-?mandate\b""", """\bmandate\b""", """\bauto[\s-]?pay\b""", """\bauto[\s-]?debit\b""", """\bstanding\s+instruction\b""")
    private val EXECUTED = any("""\bdebited\b""", """\bdeducted\b""")

    private val FAILED = any(
        """\bfail(?:ed|ure)?\b""", """\bdeclined\b""", """\bunsuccessful\b""", """\bnot\s+successful\b""", """\bunable\s+to\s+process\b""",
        """\bcould\s*n[o']t\s+be\s+(?:processed|completed)\b""", """\bnot\s+(?:been\s+)?(?:processed|completed)\b""", """\brejected\b""",
        """\btimed\s+out\b""", """\binsufficient\s+(?:funds?|balance|bal)\b""", """\b(?:incorrect|wrong)\s+pin\b""",
        """\b(?:txn|transaction|payment|transfer)[^.]{0,40}\bcancel(?:l)?ed\b""",
    )

    /** Money that came back. Wins over "debited", which such messages quote from the original payment. */
    private val REVERSAL = any("""\brefund(?:ed)?\b""", """\breversed\b""", """\breversal\b""", """\bcredited\s+back\b""")

    // ── Amounts ──

    private const val NUM = """([0-9]+(?:,[0-9]+)*(?:\.[0-9]{1,2})?)(?![0-9])"""
    private val AMOUNT = Regex(
        """(?:(?<![A-Za-z0-9])(rs|inr|usd|eur|gbp|aed|sgd|aud|cad|jpy|thb|myr|sar|qar|chf)|(₹|\$|€|£))\s*[.:]?\s*""" + NUM, I,
    )

    /** SBI writes "debited by 500.0" with no currency at all. */
    private val BARE_AMOUNT = Regex("""\b(?:debited|credited)\s+(?:by|with|for)\s+""" + NUM, I)

    // The text just before an amount decides whether it is the balance, a limit, or the transaction itself.
    private const val NO_VERB = """(?:(?!debit|credit|spent|paid|withdr|sent|receiv)[^0-9])"""
    private val BALANCE_BEFORE = Regex(
        """(?<![a-z])(?:avl|avbl|aval|avail|available|clr|clear|closing|total|tot|net|new|updated|ledger)?\.?\s?bal(?:ance)?(?![a-z])$NO_VERB{0,26}$""", I,
    )
    private val LIMIT_BEFORE = Regex("""(?<![a-z])(?:lmt|limit|outstanding|o/s|dues?|overdue)(?![a-z])$NO_VERB{0,22}$""", I)

    // ── Direction ──

    private val DEBIT_WORD = any(
        """\b(?:debited|spent|withdrawn|withdrawal|withdrew|paid|sent|purchased?|deducted|transferred|charged)\b""",
        """(?<![a-z/])debit(?![a-z])(?!\s*card)(?!\s*/)""",
    )
    private val CREDIT_WORD = any(
        """\b(?:credited|received|deposited|refund(?:ed)?|reversed|reversal)\b""", """\btransferred\s+to\s+your\b""",
        """\badded\s+to\s+(?:your\s+)?(?:[a-z]+\s+){0,3}(?:wallet|balance|account|a/c)""",
        """(?<![a-z/])credit(?![a-z])(?!\s*card)(?!\s*/)(?!\s*limit)""",
    )

    /** "Txn Rs.1,299 on Card 1234 at AMAZON": a spend, said less plainly. */
    private val WEAK_DEBIT = any("""\btxn\b""", """\btrxn\b""", """\btransaction\b""")

    // ── Account, card, instrument ──

    private const val TAIL = """\.?\s*(?:(?:no|number|num)\b\.?\s*)?[:\-]?\s*(?:ending\s+(?:with\s+|in\s+)?)?"""
    private val ACCOUNT = Regex("""(?<![a-z])(?:a/c|acct?|account|ac)(?![a-wyz0-9])$TAIL((?:[x*.#]+[\s\-]?)?[0-9]{2,18})(?![0-9])""", I)
    private val CARD = Regex("""\bcard\b$TAIL((?:[x*.#]+[\s\-]?)?[0-9]{3,6})(?![0-9])""", I)
    private val ENDING = Regex("""\bending\s+(?:with\s+|in\s+)?([0-9]{3,4})(?![0-9])""", I)
    private val CARD_WORD = Regex("""\bcard\b""", I)
    private val UPI_WORD = any("""\bupi\b""", """\bvpa\b""")
    private val WALLET_WORD = any("""\bwallet\b""", """\b(?:paytm|amazon\s+pay|apay|gift\s+card)\s+balance\b""")
    private val ATM = Regex("""\batm\b""", I)
    private val CASH_OUT = any("""\bwithdr""", """\bwdl\b""", """\bcash\b""")

    // ── Counterparty ──

    // A UPI id has no dot after the "@" part, which is what tells it from an e-mail address.
    private val VPA = Regex("""(?<![a-z0-9._\-])([a-z0-9][a-z0-9._\-]{1,49}@[a-z][a-z0-9]{1,19})(?![a-z0-9])(?!\.[a-z])""", I)
    private val VPA_AFTER_TO = Regex("""\b(?:to|towards)\b[^@]{0,20}$""", I)
    private val VPA_AFTER_FROM = Regex("""\b(?:from|by)\b[^@]{0,20}$""", I)
    private val TO = Regex("""\b(?:to|towards)\s+""", I)
    private val AT = Regex("""\bat\s+""", I)
    private val FROM = Regex("""\bfrom\s+""", I)
    private val THEN_CREDITED = Regex(""";\s*([^.;]{2,40}?)\s+credited\b""", I)
    private val CARD_LIKE = any("""\bspent\b""", """\bpurchase""", """\bwithdr""", """\btxn\b""", """\bpos\b""")
    private val AFTER_IST = Regex("""\bIST\s+([A-Za-z0-9][^,;()]{1,40}?)\s+(?:avl|bal|not\s+you)""", I)

    private val SLASH = Regex("""\b(?:upi|imps|neft|rtgs|nach|ach|mmt)/""", I)
    private val SLASH_END = Regex("""\.(?=\s|$)|\s+(?:not\s+you|if\s+not|avl|aval|bal|on|sms|call|dial)\b|[,;()]""", I)
    private val RAIL_NOISE = Regex("""(?:dr|cr|d|c|p2a|p2m|p2p|p2v|upi|imps|neft|rtgs|nach|ach|mmt|cms|mob|inb|pos|atm|bil|na|null)""", I)
    private val INFO = Regex("""\binfo\s*[:\-]\s*([^.]{3,90})""", I)

    private val PREFIX = Regex("""^(?:(?:beneficiary|payee|merchant|vpa|m/s\.?|mr\.?|mrs\.?|ms\.?|shri|smt\.?)\s+)+""", I)
    private val HARD_STOP = Regex("""[,;()\[\]|?]|\.(?=\s|$)|\.(?=(?:avl|bal|not|ref|upi|if|call|sms|info)\b)|\s-\s""", I)
    private val SOFT_STOP = Regex(
        """(?:^|\s+)(?:on|ref|refno|upi|via|using|thru|through|avl|aval|avbl|bal|balance|not|if|call|sms|dated|dt|txn|for|at|from|with|""" +
            """imps|neft|rtgs|info|is|has|was|by|to|your|in|limit|lmt|available|total|pls|please|dial|click|visit|download|a/c|ac|acct|""" +
            """account|credited|debited)(?=\s|$|[.:])""" +
            """|\s+\d{1,2}[-/.]\d{1,2}(?:[-/.]\d{2,4})?(?=\s|$)""" +
            """|\s+\d{1,2}[-\s]?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)""", I,
    )
    private val TIME_LIKE = Regex("""^\d{1,2}:\d{2}""")
    private val MASKED = Regex("""^[xX*#.\s]+\d+$""")
    private val FIRST_WORD = Regex("""[A-Za-z][A-Za-z']*(?:/[A-Za-z]+)?""")

    /** First words that show the text after "to" / "at" / "from" is an instruction or the user's own account, not a party. */
    private val NOT_A_PARTY = setOf(
        "your", "you", "a/c", "ac", "acct", "acc", "account", "the", "dispute", "block", "report", "know", "check", "view", "avail",
        "be", "card", "bank", "mobile", "mob", "this", "our", "us", "get", "call", "stop", "register", "download", "activate",
        "update", "unsubscribe", "avoid", "prevent", "verify", "login", "visit", "click", "apply", "contact", "customer", "upi",
        "his", "her", "their", "it", "a", "an", "any", "credit", "debit", "rs", "inr", "pay", "enable", "disable", "raise", "reach",
        "stay", "continue", "complete", "manage", "track", "redeem", "claim", "generate", "set", "change", "reset", "link", "add",
        "use", "make", "opt", "help", "ensure", "protect", "secure", "lodge", "file", "send", "receive", "date", "mr", "mrs", "ms",
        "http", "https", "www", "beneficiary", "payee", "self",
    )

    // ── Reference ──

    private val REF = Regex(
        """\b(?:ref(?:erence)?|refno|rrn|utr|txn\s?id|trxn\s?id|transaction\s?id|txn\s?no|txn\s?ref|transaction\s?(?:no|number|ref(?:erence)?))\b""" +
            """\s*\.?\s*(?:(?:no|number|num|id)\b\.?\s*)?[:#\-]?\s*(?:is\s+)?([A-Z0-9]{6,30})\b""", I,
    )
    private val REF_UPI = Regex("""\bupi\s*[:\-]?\s*(?:txn\s+)?([0-9]{9,14})\b""", I)
    private val REF_RAIL = Regex("""\b(?:imps|neft|rtgs)\s*[:\-]?\s*([A-Z0-9]{9,26})\b""", I)

    // ── Dates (India writes day first) ──

    private val D_NUM = Regex("""(?<![0-9/.\-])(\d{1,2})([-/.])(\d{1,2})\2(\d{4}|\d{2})(?![0-9])""")
    private val D_MON = Regex("""(?<![0-9])(\d{1,2})[-\s/.]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]{0,6}[-\s/.,']*(\d{4}|\d{2})(?![0-9])""", I)
    private val D_ISO = Regex("""(?<![0-9])(\d{4})-(\d{2})-(\d{2})(?![0-9])""")
    private val D_SHORT = Regex("""\bon\s+(\d{1,2})[-/](\d{1,2})(?![0-9]|[-/.][0-9])""", I)
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val BODY_BANKS = listOf(
        Regex("""\bhdfc\b""", I) to "HDFC Bank", Regex("""\bicici\b""", I) to "ICICI Bank", Regex("""\bsbi\b""", I) to "SBI",
        Regex("""\baxis\b""", I) to "Axis Bank", Regex("""\bkotak\b""", I) to "Kotak Bank", Regex("""\bpnb\b""", I) to "PNB",
        Regex("""\bbob\b|\bbank\s+of\s+baroda\b""", I) to "Bank of Baroda", Regex("""\bidfc\b""", I) to "IDFC FIRST Bank",
        Regex("""\byes\s+bank\b""", I) to "Yes Bank", Regex("""\bindusind\b""", I) to "IndusInd Bank",
        Regex("""\bfederal\s+bank\b""", I) to "Federal Bank", Regex("""\bcanara\b""", I) to "Canara Bank",
        Regex("""\bunion\s+bank\b""", I) to "Union Bank", Regex("""\bau\s+(?:small|bank)\b""", I) to "AU Bank",
        Regex("""\bpaytm\b""", I) to "Paytm", Regex("""\bamazon\s+pay\b""", I) to "Amazon Pay",
    )

    /** Never throws: any input the rules cannot handle is simply "not a transaction". */
    fun parse(sender: String?, body: String?, receivedMillis: Long, zone: ZoneId = ZoneId.systemDefault()): ParsedSms? = try {
        read(sender, body, receivedMillis, zone)
    } catch (t: Throwable) {
        // Throwable: a regex on hostile text fails with StackOverflowError, which is an Error.
        null
    }

    private fun read(sender: String?, body: String?, receivedMillis: Long, zone: ZoneId): ParsedSms? {
        if (body == null || body.length < 12 || body.length > MAX_BODY) return null
        val t = squash(body)
        if (t.length < 12 || t.none { it in '0'..'9' }) return null
        // Most messages in an inbox name no amount at all: finding that out first keeps a 5,000-message scan quick.
        val amounts = amounts(t) ?: return null

        if (OTP.containsMatchIn(t) || PROMO.containsMatchIn(t) || FUTURE.containsMatchIn(t)) return null
        if (MANDATE.containsMatchIn(t) && !EXECUTED.containsMatchIn(t)) return null
        val reversal = REVERSAL.containsMatchIn(t)
        val failed = FAILED.containsMatchIn(t)
        // "Your failed payment of Rs 500 has been reversed" is money coming back; a failure alone moved nothing.
        if (failed && !reversal) return null

        val dir = direction(t, reversal) ?: return null
        val direction = dir.first
        val weak = dir.second

        val account = hint(ACCOUNT, t, 2)
        val hasCardWord = CARD_WORD.containsMatchIn(t)
        val card = hint(CARD, t, 3) ?: if (hasCardWord) hint(ENDING, t, 3) else null
        val upi = UPI_WORD.containsMatchIn(t) || VPA.containsMatchIn(t)
        val instrument = when {
            account != null -> if (upi) SmsInstrument.UPI else SmsInstrument.ACCOUNT
            card != null -> SmsInstrument.CARD
            WALLET_WORD.containsMatchIn(t) -> SmsInstrument.WALLET
            upi -> SmsInstrument.UPI
            else -> SmsInstrument.ACCOUNT
        }
        val accountHint = account ?: card ?: if (!hasCardWord) hint(ENDING, t, 3) else null

        val slashRail = slash(t)
        val infoRail = info(t)
        val atm = direction == SmsDirection.DEBIT && ATM.containsMatchIn(t) && CASH_OUT.containsMatchIn(t)
        val counterparty = counterparty(t, direction, atm, card != null, slashRail, infoRail)
        val categoryKey = SmsCategories.keyFor(direction, counterparty, t)

        val from = SmsSender.classify(sender)
        val personal = from.kind == SenderKind.PERSONAL_NUMBER
        val confidence = when {
            personal || from.kind == SenderKind.UNKNOWN || amounts.currency != "INR" -> SmsConfidence.LOW
            weak || failed -> SmsConfidence.MEDIUM
            from.kind == SenderKind.BANK_HEADER && (accountHint != null || instrument == SmsInstrument.WALLET) -> SmsConfidence.HIGH
            else -> SmsConfidence.MEDIUM
        }

        val received = Instant.ofEpochMilli(receivedMillis).atZone(zone).toLocalDate()
        return ParsedSms(
            direction = direction, amountMinor = amounts.minor, currency = amounts.currency, accountHint = accountHint,
            instrument = instrument,
            counterparty = counterparty ?: if (direction == SmsDirection.CREDIT && categoryKey == SmsCategories.SALARY) "Salary" else null,
            reference = reference(t, slashRail, infoRail), balanceMinor = amounts.balanceMinor, dateEpochDay = date(t, received),
            confidence = confidence, fromPersonalNumber = personal,
            bank = from.bank ?: BODY_BANKS.firstOrNull { it.first.containsMatchIn(t) }?.second, categoryKey = categoryKey,
        )
    }

    // ── Amount ──

    private class Amounts(val minor: Long, val currency: String, val balanceMinor: Long?)

    private fun toMinor(raw: String): Long? {
        val s = raw.replace(",", "")
        val whole = s.substringBefore('.').length
        if (whole == 0 || whole > 13) return null
        return try {
            BigDecimal(s).movePointRight(2).longValueExact().takeIf { it in 0..MAX_MINOR }
        } catch (e: ArithmeticException) {
            null
        } catch (e: NumberFormatException) {
            null
        }
    }

    private fun currencyOf(code: String, symbol: String): String = when {
        code.isNotEmpty() -> code.lowercase(Locale.ROOT).let { if (it == "rs" || it == "inr") "INR" else it.uppercase(Locale.ROOT) }
        symbol == "$" -> "USD"
        symbol == "€" -> "EUR"
        symbol == "£" -> "GBP"
        else -> "INR"
    }

    /** The first amount that is neither a balance nor a limit is the transaction. */
    private fun amounts(t: String): Amounts? {
        var txn: Long? = null
        var currency = "INR"
        var balance: Long? = null
        for (m in AMOUNT.findAll(t)) {
            val minor = toMinor(m.groupValues[3]) ?: continue
            val before = t.substring(maxOf(0, m.range.first - 40), m.range.first)
            if (BALANCE_BEFORE.containsMatchIn(before)) {
                if (balance == null) balance = minor
            } else if (LIMIT_BEFORE.containsMatchIn(before)) {
                continue
            } else if (txn == null && minor > 0) {
                txn = minor
                currency = currencyOf(m.groupValues[1], m.groupValues[2])
            }
        }
        val found = txn ?: BARE_AMOUNT.find(t)?.let { toMinor(it.groupValues[1]) }?.takeIf { it > 0 } ?: return null
        return Amounts(found, currency, balance)
    }

    // ── Direction ──

    /** Direction and whether it rests on a weak word only. The first verb wins: "debited ...; NAME credited" is a debit. */
    private fun direction(t: String, reversal: Boolean): Pair<SmsDirection, Boolean>? {
        if (reversal) return SmsDirection.CREDIT to false
        val debit = DEBIT_WORD.find(t)?.range?.first
        val credit = CREDIT_WORD.find(t)?.range?.first
        if (debit == null && credit == null) return if (WEAK_DEBIT.containsMatchIn(t)) SmsDirection.DEBIT to true else null
        if (credit == null) return SmsDirection.DEBIT to false
        if (debit == null) return SmsDirection.CREDIT to false
        // A tie is "transferred to your account", which both patterns start at.
        return (if (credit <= debit) SmsDirection.CREDIT else SmsDirection.DEBIT) to false
    }

    // ── Account ──

    private fun hint(regex: Regex, t: String, min: Int): String? {
        for (m in regex.findAll(t)) {
            val digits = m.groupValues[1].filter { it in '0'..'9' }
            if (digits.length >= min) return digits.takeLast(4)
        }
        return null
    }

    // ── Counterparty ──

    private fun counterparty(t: String, direction: SmsDirection, atm: Boolean, hasCard: Boolean, slash: Rail, info: Rail): String? {
        if (atm) return "ATM withdrawal"
        vpa(t, direction)?.let { return it }
        slash.party?.let { return it }
        if (direction == SmsDirection.DEBIT) {
            THEN_CREDITED.find(t)?.let { m -> clean(m.groupValues[1])?.let { return it } }
            val atFirst = hasCard || CARD_LIKE.containsMatchIn(t)
            (if (atFirst) after(AT, t) else after(TO, t))?.let { return it }
            (if (atFirst) after(TO, t) else after(AT, t))?.let { return it }
            AFTER_IST.find(t)?.let { m -> clean(m.groupValues[1])?.let { return it } }
        } else {
            after(FROM, t)?.let { return it }
        }
        return info.party
    }

    private fun vpa(t: String, direction: SmsDirection): String? {
        val all = VPA.findAll(t).toList()
        if (all.isEmpty()) return null
        // A message can carry both ends ("from you@ybl to shop@okaxis"): take the one on the other side.
        val lead = if (direction == SmsDirection.DEBIT) VPA_AFTER_TO else VPA_AFTER_FROM
        val best = all.firstOrNull { m -> lead.containsMatchIn(t.substring(maxOf(0, m.range.first - 24), m.range.first)) } ?: all.first()
        return best.value.lowercase(Locale.ROOT)
    }

    private fun after(lead: Regex, t: String): String? {
        for (m in lead.findAll(t)) {
            val start = m.range.last + 1
            clean(t.substring(start, minOf(t.length, start + 64)))?.let { return it }
        }
        return null
    }

    /** Cuts a name out of the text that follows it; null when what follows is not a name. */
    internal fun clean(raw: String): String? {
        var s = PREFIX.replace(raw.trimStart(), "")
        HARD_STOP.find(s)?.let { s = s.substring(0, it.range.first) }
        SOFT_STOP.find(s)?.let { s = s.substring(0, it.range.first) }
        s = s.trim(' ', '.', '-', ':', '*', '/', '\'', '"', '_', '!', '+', '&')
        if (s.length < 2 || s.none { it.isLetter() }) return null
        if (TIME_LIKE.containsMatchIn(s) || MASKED.matches(s)) return null
        val first = FIRST_WORD.find(s)?.value?.lowercase(Locale.ROOT) ?: return null
        if (first in NOT_A_PARTY) return null
        return s.take(40).trim()
    }

    /** Reference and party carried in "UPI/P2M/431234567890/NAME" or "Info: NEFT-REF-NAME". */
    private class Rail(val reference: String?, val party: String?)
    private val NO_RAIL = Rail(null, null)

    private fun refLike(s: String): Boolean = s.length in 9..26 && s.all { it.isLetterOrDigit() } && s.count { it in '0'..'9' } >= 6

    private fun rail(segments: List<String>): Rail {
        var ref: String? = null
        var party: String? = null
        for (raw in segments.take(7)) {
            val seg = raw.trim()
            if (seg.isEmpty() || RAIL_NOISE.matches(seg)) continue
            val head = seg.substringBefore(' ').trimEnd('.', ',')
            if (ref == null && refLike(head)) { ref = head.uppercase(Locale.ROOT); continue }
            if (party == null && !seg.contains('@')) party = clean(seg)
        }
        return if (ref == null && party == null) NO_RAIL else Rail(ref, party)
    }

    private fun slash(t: String): Rail {
        val m = SLASH.find(t) ?: return NO_RAIL
        var expr = t.substring(m.range.first, minOf(t.length, m.range.first + 110))
        SLASH_END.find(expr)?.let { expr = expr.substring(0, it.range.first) }
        return rail(expr.split('/').drop(1))
    }

    private fun info(t: String): Rail {
        val m = INFO.find(t) ?: return NO_RAIL
        return rail(m.groupValues[1].split('/', '-', '*'))
    }

    // ── Reference ──

    private fun reference(t: String, slash: Rail, info: Rail): String? {
        for (m in REF.findAll(t)) {
            val v = m.groupValues[1]
            if (v.count { it in '0'..'9' } >= 6) return v.uppercase(Locale.ROOT)
        }
        REF_UPI.find(t)?.let { return it.groupValues[1] }
        for (m in REF_RAIL.findAll(t)) {
            val v = m.groupValues[1]
            if (v.count { it in '0'..'9' } >= 6) return v.uppercase(Locale.ROOT)
        }
        return slash.reference ?: info.reference
    }

    // ── Date ──

    private fun ymd(y: Int, m: Int, d: Int): LocalDate? {
        if (y !in 2000..2099 || m !in 1..12 || d !in 1..31) return null
        return try { LocalDate.of(y, m, d) } catch (e: DateTimeException) { null }
    }

    private fun year(s: String): Int = s.toInt().let { if (s.length <= 2) 2000 + it else it }

    /**
     * The first date in the text that lies within 60 days before the message arrived (or the day after, for
     * time zones). Anything else is a due date, an expiry or a misread, and the arrival day is used instead.
     */
    private fun date(t: String, received: LocalDate): Long {
        val found = ArrayList<Pair<Int, LocalDate>>()
        for (m in D_NUM.findAll(t)) {
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[3].toInt()
            val y = year(m.groupValues[4])
            (ymd(y, mo, d) ?: ymd(y, d, mo))?.let { found += m.range.first to it }
        }
        for (m in D_MON.findAll(t)) {
            val mo = MONTHS.indexOf(m.groupValues[2].lowercase(Locale.ROOT)) + 1
            ymd(year(m.groupValues[3]), mo, m.groupValues[1].toInt())?.let { found += m.range.first to it }
        }
        for (m in D_ISO.findAll(t)) {
            ymd(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { found += m.range.first to it }
        }
        val low = received.minusDays(60)
        val high = received.plusDays(1)
        for (m in D_SHORT.findAll(t)) {
            // No year given: this year, or last year for a December payment read in January.
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            val guess = ymd(received.year, mo, d)?.takeIf { !it.isAfter(high) } ?: ymd(received.year - 1, mo, d)
            guess?.let { found += m.range.first to it }
        }
        return found.sortedBy { it.first }.firstOrNull { !it.second.isBefore(low) && !it.second.isAfter(high) }?.second?.toEpochDay()
            ?: received.toEpochDay()
    }
}
