package com.adone.app.feature.smscapture.domain

import java.util.Locale

/**
 * Guesses a Finance category from who was paid. It only ever proposes one of the categories the user already
 * has: a key ("food") is matched to the default category of that key, or to a category whose name says the same.
 */
object SmsCategories {
    const val SALARY = "salary"
    const val INVESTMENTS = "investments"

    /** A Finance category, reduced to what the guess needs. */
    data class Option(val id: String, val name: String, val income: Boolean)

    // Order matters: "swiggy instamart" is groceries and "uber eats" is food, so those lists come first.
    private val MERCHANTS: List<Pair<String, List<String>>> = listOf(
        "groceries" to listOf(
            "instamart", "bigbasket", "big basket", "blinkit", "zepto", "grofers", "dmart", "d-mart", "jiomart", "reliance fresh", "more retail",
            "spencer", "nature's basket", "supermarket", "kirana", "grocery", "groceries", "licious", "milkbasket", "country delight",
        ),
        "food" to listOf(
            "swiggy", "zomato", "uber eats", "domino", "mcdonald", "kfc", "pizza", "pizzahut", "starbucks", "restaurant", "cafe",
            "eatclub", "eatsure", "burger", "biryani", "haldiram", "barbeque", "subway", "chaayos", "faasos", "bakery", "dhaba", "sweets",
        ),
        "travel" to listOf(
            "makemytrip", "goibibo", "cleartrip", "indigo", "air india", "vistara", "spicejet", "akasa", "yatra", "oyo", "airbnb",
            "booking.com", "agoda", "ixigo", "easemytrip", "hotel",
        ),
        "transport" to listOf(
            "uber", "ola", "olacabs", "rapido", "irctc", "metro", "redbus", "fastag", "petrol", "fuel", "hpcl", "bpcl", "iocl",
            "indian oil", "indianoil", "bharat petroleum", "hindustan petroleum", "shell", "parking", "toll", "namma yatri", "blusmart",
            "dmrc", "bmtc", "ksrtc",
        ),
        "utilities" to listOf(
            "airtel", "jio", "vodafone", "bsnl", "electricity", "bescom", "tneb", "msedcl", "tata power", "adani electricity", "bses",
            "torrent power", "indane", "hp gas", "bharatgas", "mahanagar gas", "broadband", "act fibernet", "tata play", "recharge",
            "billdesk", "bbps", "postpaid", "prepaid",
        ),
        "health" to listOf(
            "apollo", "pharmeasy", "1mg", "netmeds", "medplus", "pharmacy", "hospital", "clinic", "diagnostic", "lal path", "practo",
            "medical", "chemist", "cultfit", "cult.fit",
        ),
        "entertainment" to listOf(
            "netflix", "hotstar", "prime video", "spotify", "bookmyshow", "pvr", "inox", "youtube", "sony liv", "sonyliv", "zee5",
            "jiocinema", "gaana", "steam", "playstation", "google play",
        ),
        "education" to listOf("udemy", "coursera", "byju", "unacademy", "school", "college", "university", "tuition", "vedantu", "upgrad"),
        "housing" to listOf("rent", "nobroker", "housing.com", "society", "maintenance", "magicbricks"),
        "shopping" to listOf(
            "amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "tatacliq", "snapdeal", "decathlon", "ikea", "croma",
            "reliance digital", "lifestyle", "pantaloons", "westside", "shoppers stop", "zara", "lenskart", "firstcry",
        ),
    )

    private val SALARY_WORD = Regex("""\bsalary\b|\bsal\b""", RegexOption.IGNORE_CASE)
    private val INTEREST_WORD = Regex("""\binterest\b|\bint\.?\s?pd\b|\bdividend\b""", RegexOption.IGNORE_CASE)
    private val FUEL_WORD = Regex("""\bfuel\b|\bpetrol\b|\bdiesel\b""", RegexOption.IGNORE_CASE)

    /** Names that would mean the same thing if the user renamed or replaced the default category. */
    private val NAME_HINTS = mapOf(
        "food" to listOf("food", "dining", "restaurant", "eating"), "groceries" to listOf("grocer"),
        "transport" to listOf("transport", "commute", "fuel"), "housing" to listOf("rent", "housing"),
        "utilities" to listOf("bill", "utilit", "recharge"), "health" to listOf("health", "medical"), "shopping" to listOf("shopping"),
        "entertainment" to listOf("entertainment", "subscription"), "education" to listOf("education"), "travel" to listOf("travel", "trip"),
        SALARY to listOf("salary", "wages"), INVESTMENTS to listOf("interest", "invest", "dividend"),
    )

    /** Short tokens ("ola", "kfc") must stand alone; long ones may be glued to other text ("AMAZONPAYINDIA"). */
    private fun has(text: String, token: String): Boolean {
        val loose = token.length >= 6
        var i = text.indexOf(token)
        while (i >= 0) {
            val end = i + token.length
            val startOk = loose || i == 0 || !text[i - 1].isLetterOrDigit()
            val endOk = loose || end == text.length || !text[end].isLetterOrDigit()
            if (startOk && endOk) return true
            i = text.indexOf(token, i + 1)
        }
        return false
    }

    /**
     * The category key for a message. Spending is judged by the counterparty alone, because the rest of the text
     * names the bank's own products ("Amazon Pay ICICI Card"). Money received is only ever salary or interest:
     * a refund from a shop is income without a category, not negative shopping.
     */
    fun keyFor(direction: SmsDirection, counterparty: String?, body: String): String? {
        if (direction == SmsDirection.CREDIT) {
            return when {
                SALARY_WORD.containsMatchIn(body) -> SALARY
                INTEREST_WORD.containsMatchIn(body) -> INVESTMENTS
                else -> null
            }
        }
        val who = counterparty?.lowercase(Locale.ROOT).orEmpty()
        if (who.isNotEmpty()) MERCHANTS.firstOrNull { (_, tokens) -> tokens.any { has(who, it) } }?.let { return it.first }
        return if (FUEL_WORD.containsMatchIn(body)) "transport" else null
    }

    /** The id of an existing category for [key], or null when the user has none that fits. */
    fun pick(key: String?, direction: SmsDirection, options: List<Option>): String? {
        if (key == null) return null
        val income = direction == SmsDirection.CREDIT
        val usable = options.filter { it.income == income }
        usable.firstOrNull { it.id == "default-${if (income) "income" else "expense"}-$key" }?.let { return it.id }
        val hints = NAME_HINTS[key] ?: return null
        return usable.firstOrNull { o -> o.name.lowercase(Locale.ROOT).let { n -> hints.any { n.contains(it) } } }?.id
    }
}

/** Which AD ONE account a message's account digits belong to. */
object AccountHints {
    /** Messages that name no account share this key. */
    const val NONE = "none"

    fun key(hint: String?): String = hint?.filter { it in '0'..'9' }?.takeLast(4)?.takeIf { it.length >= 2 } ?: NONE

    private val DIGITS = Regex("""[0-9]+""")

    /**
     * An account the user named after its number ("HDFC 1234") is almost certainly the one. Only a single
     * unambiguous match is offered; the user still sees and can change it.
     */
    fun suggest(hint: String?, accounts: List<Pair<String, String>>): String? {
        val k = key(hint)
        if (k == NONE || k.length < 3) return null
        val matches = accounts.filter { (_, name) -> DIGITS.findAll(name).any { it.value.endsWith(k) } }
        return matches.singleOrNull()?.first
    }
}

object SmsNote {
    /** The note of the created transaction: who and the reference, never the message itself. */
    fun build(counterparty: String?, reference: String?, direction: SmsDirection, instrument: SmsInstrument): String {
        val who = counterparty?.trim().orEmpty().ifEmpty {
            when (instrument) {
                SmsInstrument.CARD -> if (direction == SmsDirection.DEBIT) "Card spend" else "Card credit"
                SmsInstrument.UPI -> if (direction == SmsDirection.DEBIT) "UPI payment" else "UPI credit"
                SmsInstrument.WALLET -> if (direction == SmsDirection.DEBIT) "Wallet payment" else "Wallet top-up"
                SmsInstrument.ACCOUNT -> if (direction == SmsDirection.DEBIT) "Bank debit" else "Bank credit"
            }
        }
        val ref = reference?.trim().orEmpty()
        return (if (ref.isEmpty()) who else "$who · Ref $ref").take(200)
    }
}

enum class ProposalStatus { NEW, ADDED, DUPLICATE, PERSONAL }

data class SmsMatch(val status: ProposalStatus, val reason: String? = null)

/** One parsed message, as far as duplicate detection cares. */
data class Candidate(
    val key: String, val direction: SmsDirection, val amountMinor: Long, val date: Long, val reference: String?,
    val confidence: SmsConfidence, val personal: Boolean,
)

/** A transaction already in Finance. [direction] is null for a transfer, which can answer either kind of message. */
data class KnownTx(val amountMinor: Long, val date: Long, val direction: SmsDirection?, val fromUpi: Boolean, val smsKey: String?)

/** A Scan & Pay payment. [logged] says whether it has a transaction in Finance. */
data class KnownUpi(val references: List<String>, val logged: Boolean)

object SmsMatcher {
    /**
     * Decides for every candidate whether it is new. In order:
     *  1. its key was added before (also when that transaction was deleted since: a deletion is a decision);
     *  2. it came from a personal number;
     *  3. its reference is that of a logged Scan & Pay payment;
     *  4. Finance already has the same amount within a day (each existing transaction answers one message only,
     *     so two equal payments on one day are not both called duplicates of a single entry);
     *  5. another message in the same scan says the same thing (same reference, or the same amount and day
     *     from a sender that is more certain to be the bank).
     * Results are in the order of [items].
     */
    fun classify(items: List<Candidate>, addedKeys: Set<String>, known: List<KnownTx>, upi: List<KnownUpi>): List<SmsMatch> {
        val out = arrayOfNulls<SmsMatch>(items.size)
        val itemKeys = items.mapTo(HashSet()) { it.key }
        // Transactions made from messages in this very list are represented by those messages (rule 5), not here.
        val pool = known.filter { it.smsKey == null || it.smsKey !in itemKeys }
        val used = BooleanArray(pool.size)
        val loggedRefs = HashSet<String>()
        for (p in upi) if (p.logged) p.references.forEach { r -> if (r.isNotBlank()) loggedRefs += r.trim().uppercase(Locale.ROOT) }

        val seenRefs = HashSet<String>()
        val seenSure = HashSet<String>()
        fun refKey(c: Candidate) = c.reference?.let { "${c.direction}|${it.uppercase(Locale.ROOT)}" }
        fun sureKey(c: Candidate) = "${c.direction}|${c.amountMinor}|${c.date}"
        fun remember(c: Candidate) {
            refKey(c)?.let { seenRefs += it }
            if (c.confidence == SmsConfidence.HIGH) seenSure += sureKey(c)
        }

        // The most certain messages are judged first, so that a merchant's copy is the one called a duplicate.
        val order = items.indices.sortedWith(compareByDescending<Int> { items[it].confidence.ordinal }.thenBy { it })

        for (i in order) {
            val c = items[i]
            if (c.key in addedKeys) { out[i] = SmsMatch(ProposalStatus.ADDED); remember(c) }
        }
        for (i in order) {
            if (out[i] != null) continue
            val c = items[i]
            out[i] = when {
                c.personal -> SmsMatch(ProposalStatus.PERSONAL, "Sent from a personal number, not a bank sender ID. Banks do not do this.")
                c.reference != null && c.reference.uppercase(Locale.ROOT) in loggedRefs ->
                    SmsMatch(ProposalStatus.DUPLICATE, "Already logged by Scan & Pay (same reference)")
                else -> {
                    val hit = find(pool, used, c, 0) ?: find(pool, used, c, 1)
                    val ref = refKey(c)
                    when {
                        hit != null -> {
                            used[hit] = true
                            SmsMatch(
                                ProposalStatus.DUPLICATE,
                                if (pool[hit].fromUpi) "Matches a Scan & Pay payment of the same amount"
                                else if (pool[hit].date == c.date) "Finance already has this amount on this day"
                                else "Finance already has this amount a day apart",
                            )
                        }
                        ref != null && ref in seenRefs -> SmsMatch(ProposalStatus.DUPLICATE, "Same reference as another message")
                        c.confidence != SmsConfidence.HIGH && sureKey(c) in seenSure ->
                            SmsMatch(ProposalStatus.DUPLICATE, "Same amount and day as a bank message")
                        else -> SmsMatch(ProposalStatus.NEW)
                    }
                }
            }
            if (!c.personal) remember(c)
        }
        return out.map { it ?: SmsMatch(ProposalStatus.NEW) }
    }

    private fun find(pool: List<KnownTx>, used: BooleanArray, c: Candidate, days: Long): Int? {
        for (j in pool.indices) {
            val k = pool[j]
            if (used[j] || k.amountMinor != c.amountMinor) continue
            if (k.direction != null && k.direction != c.direction) continue
            if (kotlin.math.abs(k.date - c.date) <= days) return j
        }
        return null
    }
}
