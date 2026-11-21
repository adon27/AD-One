package com.adone.app.feature.wallet.domain

import org.json.JSONException
import org.json.JSONObject

/** An extra, type-specific text field. [key] is the JSON name and never changes. */
data class ExtraField(val key: String, val label: String)

/** Card types. [key] is what is stored inside the encrypted payload. */
enum class CardKind(
    val key: String,
    val label: String,
    val numberLabel: String,
    val issuerLabel: String,
    val extras: List<ExtraField>,
    val hasExpiry: Boolean = true,
    val hasCode: Boolean = false,
) {
    AADHAAR("AADHAAR", "Aadhaar", "Aadhaar number", "Issuer", listOf(ExtraField("dob", "Date of birth"), ExtraField("address", "Address")), hasExpiry = false),
    PAN("PAN", "PAN", "PAN", "Issuer", listOf(ExtraField("father", "Father's name"), ExtraField("dob", "Date of birth")), hasExpiry = false),
    DRIVING_LICENCE("DRIVING_LICENCE", "Driving licence", "Licence number", "Issuing RTO", listOf(ExtraField("classes", "Vehicle classes"), ExtraField("dob", "Date of birth"), ExtraField("blood", "Blood group"))),
    PASSPORT("PASSPORT", "Passport", "Passport number", "Place of issue", listOf(ExtraField("nationality", "Nationality"), ExtraField("dob", "Date of birth"), ExtraField("fileNo", "File number"))),
    VOTER_ID("VOTER_ID", "Voter ID", "EPIC number", "Issuer", listOf(ExtraField("relative", "Father's / husband's name"), ExtraField("constituency", "Constituency")), hasExpiry = false),
    VEHICLE_RC("VEHICLE_RC", "Vehicle RC", "Registration number", "Registering RTO", listOf(ExtraField("model", "Vehicle model"), ExtraField("chassis", "Chassis number"), ExtraField("engine", "Engine number"), ExtraField("fuel", "Fuel"))),
    INSURANCE("INSURANCE", "Insurance", "Policy number", "Insurer", listOf(ExtraField("plan", "Plan / insured item"), ExtraField("sum", "Sum insured"), ExtraField("helpline", "Claims helpline"))),
    HEALTH_CARD("HEALTH_CARD", "Health card", "Card / member number", "Provider", listOf(ExtraField("plan", "Scheme / plan"), ExtraField("blood", "Blood group"), ExtraField("emergency", "Emergency contact"))),
    MEMBERSHIP("MEMBERSHIP", "Membership / loyalty", "Member number", "Organisation", listOf(ExtraField("tier", "Tier / level")), hasCode = true),
    STUDENT_EMPLOYEE("STUDENT_EMPLOYEE", "Student / employee ID", "ID number", "Institution / employer", listOf(ExtraField("department", "Department / course"), ExtraField("role", "Designation / year")), hasCode = true),
    OTHER("OTHER", "Other", "Number", "Issuer", emptyList(), hasCode = true);

    companion object {
        fun of(key: String?): CardKind = entries.firstOrNull { it.key == key } ?: OTHER
    }
}

enum class CodeFormat(val key: String, val label: String) {
    QR("QR", "QR code"), CODE_128("CODE_128", "Barcode (Code 128)"), EAN_13("EAN_13", "Barcode (EAN-13)"), PDF_417("PDF_417", "PDF417");

    companion object {
        fun of(key: String?): CodeFormat = entries.firstOrNull { it.key == key } ?: QR
    }
}

/** An attached picture: the bare file name in the wallet folder and that file's own Base64 AES key. */
data class CardImage(val file: String, val key: String) {
    override fun toString(): String = "CardImage(redacted)"
}

/**
 * Decrypted content of one wallet card. Every field, including the title and the image keys, is stored only
 * inside the encrypted payload. Dates are epoch days.
 */
data class WalletPayload(
    val kind: String = CardKind.OTHER.key,
    val title: String = "",
    val holder: String = "",
    val number: String = "",
    val issuer: String = "",
    val issueDate: Long? = null,
    val expiryDate: Long? = null,
    val notes: String = "",
    val extras: Map<String, String> = emptyMap(),
    val codeValue: String = "",
    val codeFormat: String = CodeFormat.QR.key,
    /** Days before expiry to be reminded; null = no reminder. */
    val reminderDays: Int? = null,
    val front: CardImage? = null,
    val back: CardImage? = null,
) {
    val cardKind: CardKind get() = CardKind.of(kind)
    val imageFiles: List<String> get() = listOfNotNull(front?.file, back?.file)

    /** Never expose card content through string conversion (logs, crash reports, debuggers). */
    override fun toString(): String = "WalletPayload(redacted)"
}

/** JSON ↔ [WalletPayload]. Tolerant: missing, null and unknown keys are accepted. */
object WalletCodec {
    private const val VERSION = 1

    fun encode(p: WalletPayload): String {
        val o = JSONObject()
        o.put("v", VERSION)
        o.put("kind", p.kind); o.put("title", p.title); o.put("holder", p.holder); o.put("number", p.number)
        o.put("issuer", p.issuer); o.put("notes", p.notes)
        p.issueDate?.let { o.put("issueDate", it) }
        p.expiryDate?.let { o.put("expiryDate", it) }
        p.reminderDays?.let { o.put("reminderDays", it) }
        if (p.codeValue.isNotEmpty()) { o.put("codeValue", p.codeValue); o.put("codeFormat", p.codeFormat) }
        if (p.extras.isNotEmpty()) o.put("extras", JSONObject().also { e -> p.extras.forEach { (k, v) -> if (v.isNotEmpty()) e.put(k, v) } })
        fun image(i: CardImage) = JSONObject().put("file", i.file).put("key", i.key)
        p.front?.let { o.put("front", image(it)) }
        p.back?.let { o.put("back", image(it)) }
        return o.toString()
    }

    /** Returns null when [json] is not a JSON object at all. */
    fun decodeOrNull(json: String): WalletPayload? {
        val o = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return null
        }
        fun s(key: String): String = if (!o.has(key) || o.isNull(key)) "" else o.optString(key, "")
        fun day(key: String): Long? = if (!o.has(key) || o.isNull(key)) null else o.optLong(key, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
        fun image(key: String): CardImage? {
            val i = o.optJSONObject(key) ?: return null
            val file = i.optString("file", "")
            val k = i.optString("key", "")
            // A file name with a path separator could point outside the wallet folder: treat as absent.
            return if (file.isEmpty() || k.isEmpty() || file.contains('/') || file.contains('\\') || file == "." || file == "..") null else CardImage(file, k)
        }
        val extras = LinkedHashMap<String, String>()
        o.optJSONObject("extras")?.let { e -> e.keys().forEach { k -> if (!e.isNull(k)) extras[k] = e.optString(k, "") } }
        return WalletPayload(
            kind = CardKind.of(s("kind")).key, title = s("title"), holder = s("holder"), number = s("number"), issuer = s("issuer"),
            issueDate = day("issueDate"), expiryDate = day("expiryDate"), notes = s("notes"), extras = extras,
            codeValue = s("codeValue"), codeFormat = CodeFormat.of(s("codeFormat")).key,
            reminderDays = if (!o.has("reminderDays") || o.isNull("reminderDays")) null else o.optInt("reminderDays", -1).takeIf { it >= 0 },
            front = image("front"), back = image("back"),
        )
    }
}

// ───────────────────────── checksums and formats ─────────────────────────

/** Verhoeff checksum, as used for the last digit of an Aadhaar number. */
object Verhoeff {
    private val d = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), intArrayOf(1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
        intArrayOf(2, 3, 4, 0, 1, 7, 8, 9, 5, 6), intArrayOf(3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
        intArrayOf(4, 0, 1, 2, 3, 9, 5, 6, 7, 8), intArrayOf(5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
        intArrayOf(6, 5, 9, 8, 7, 1, 0, 4, 3, 2), intArrayOf(7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
        intArrayOf(8, 7, 6, 5, 9, 3, 2, 1, 0, 4), intArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
    )
    private val p = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), intArrayOf(1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
        intArrayOf(5, 8, 0, 3, 7, 9, 6, 1, 4, 2), intArrayOf(8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
        intArrayOf(9, 4, 5, 3, 1, 2, 6, 8, 7, 0), intArrayOf(4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
        intArrayOf(2, 7, 9, 3, 8, 0, 6, 4, 1, 5), intArrayOf(7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
    )
    private val inv = intArrayOf(0, 4, 3, 2, 1, 5, 6, 7, 8, 9)

    /** True when [digits] (digits only, check digit last) has a valid checksum. */
    fun isValid(digits: String): Boolean {
        if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return false
        var c = 0
        digits.reversed().forEachIndexed { i, ch -> c = d[c][p[i % 8][ch - '0']] }
        return c == 0
    }

    /** The digit to append to [base] so that the whole number is valid. */
    fun checkDigit(base: String): Int {
        require(base.all { it in '0'..'9' })
        var c = 0
        base.reversed().forEachIndexed { i, ch -> c = d[c][p[(i + 1) % 8][ch - '0']] }
        return inv[c]
    }
}

object CardNumbers {
    /** Letters and digits only, upper case: the form used for all format checks. */
    fun compact(number: String): String = number.filter { it.isLetterOrDigit() }.uppercase()

    fun aadhaarError(number: String): String? {
        val digits = number.filter { !it.isWhitespace() && it != '-' }
        return when {
            !digits.all { it in '0'..'9' } -> "Aadhaar has digits only"
            digits.length != 12 -> "Aadhaar has 12 digits (you entered ${digits.length})"
            digits[0] == '0' || digits[0] == '1' -> "Aadhaar never starts with 0 or 1"
            !Verhoeff.isValid(digits) -> "The check digit does not match. Please re-check each digit"
            else -> null
        }
    }

    fun panError(number: String): String? =
        if (Regex("[A-Z]{5}[0-9]{4}[A-Z]").matches(compact(number)) && compact(number).length == number.trim().length) null
        else "PAN has 5 letters, 4 digits and 1 letter, e.g. ABCDE1234F"

    /** A problem that must be fixed before saving, or null. Only Aadhaar and PAN have strict formats. */
    fun error(kind: CardKind, number: String): String? {
        if (number.isBlank()) return null
        return when (kind) {
            CardKind.AADHAAR -> aadhaarError(number)
            CardKind.PAN -> panError(number)
            else -> null
        }
    }

    /** A hint that the number looks unusual. Never blocks saving: formats vary by state and by year. */
    fun warning(kind: CardKind, number: String): String? {
        if (number.isBlank()) return null
        val n = compact(number)
        val ok = when (kind) {
            CardKind.DRIVING_LICENCE -> Regex("[A-Z]{2}[0-9]{2}(19|20)[0-9]{2}[0-9]{7}").matches(n)
            CardKind.PASSPORT -> Regex("[A-Z][0-9]{7}").matches(n)
            CardKind.VOTER_ID -> Regex("[A-Z]{3}[0-9]{7}").matches(n)
            CardKind.VEHICLE_RC -> Regex("[A-Z]{2}[0-9]{1,2}[A-Z]{0,3}[0-9]{4}").matches(n) || Regex("[0-9]{2}BH[0-9]{4}[A-Z]{1,2}").matches(n)
            else -> true
        }
        if (ok) return null
        val example = when (kind) {
            CardKind.DRIVING_LICENCE -> "MH12 20110012345"
            CardKind.PASSPORT -> "A1234567"
            CardKind.VOTER_ID -> "ABC1234567"
            else -> "MH12AB1234"
        }
        return "This does not look like the usual format (e.g. $example). It will be saved as typed."
    }

    /** Tidy form for storage: Aadhaar in groups of four, PAN in upper case, everything else trimmed. */
    fun normalize(kind: CardKind, number: String): String {
        val t = number.trim()
        return when (kind) {
            CardKind.AADHAAR -> {
                val digits = t.filter { it in '0'..'9' }
                if (digits.length == 12 && t.all { it in '0'..'9' || it.isWhitespace() || it == '-' }) digits.chunked(4).joinToString(" ") else t
            }
            CardKind.PAN, CardKind.PASSPORT, CardKind.VOTER_ID, CardKind.DRIVING_LICENCE, CardKind.VEHICLE_RC -> t.uppercase()
            else -> t
        }
    }

    /** Hides every letter and digit except the last four; spaces and dashes stay so the shape is recognisable. */
    fun mask(number: String): String {
        val total = number.count { it.isLetterOrDigit() }
        val visibleFrom = if (total <= 4) total else total - 4
        var seen = 0
        return buildString {
            for (c in number) {
                if (c.isLetterOrDigit()) { append(if (seen >= visibleFrom) c else '•'); seen++ } else append(c)
            }
        }
    }
}

// ───────────────────────── barcode values ─────────────────────────

object Codes {
    fun ean13CheckDigit(first12: String): Int {
        require(first12.length == 12 && first12.all { it in '0'..'9' })
        val sum = first12.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        return (10 - sum % 10) % 10
    }

    fun error(format: CodeFormat, value: String): String? {
        if (value.isEmpty()) return null
        return when (format) {
            CodeFormat.QR -> if (value.length > 1000) "A QR code holds at most 1000 characters here" else null
            CodeFormat.PDF_417 -> when {
                value.length > 500 -> "At most 500 characters"
                !value.all { it.code in 0x20..0xFF } -> "Only Latin letters, digits and symbols"
                else -> null
            }
            CodeFormat.CODE_128 -> when {
                value.length > 48 -> "At most 48 characters fit a scannable barcode"
                !value.all { it.code in 0x20..0x7E } -> "Only plain letters, digits and symbols"
                else -> null
            }
            CodeFormat.EAN_13 -> when {
                !value.all { it in '0'..'9' } || value.length !in 12..13 -> "EAN-13 has 12 or 13 digits"
                value.length == 13 && ean13CheckDigit(value.take(12)) != value[12] - '0' -> "The last digit (check digit) does not match"
                else -> null
            }
        }
    }

    /** The text actually encoded: EAN-13 gets its check digit when only 12 digits were typed. */
    fun encodable(format: CodeFormat, value: String): String =
        if (format == CodeFormat.EAN_13 && value.length == 12 && value.all { it in '0'..'9' }) value + ean13CheckDigit(value) else value
}

// ───────────────────────── expiry ─────────────────────────

enum class ExpiryState { NONE, VALID, EXPIRING, TODAY, EXPIRED }

/** [days]: days until expiry (EXPIRING / VALID) or days since expiry (EXPIRED). */
data class ExpiryStatus(val state: ExpiryState, val days: Long) {
    val needsAttention get() = state == ExpiryState.EXPIRING || state == ExpiryState.TODAY || state == ExpiryState.EXPIRED
}

object Expiry {
    const val SOON_DAYS = 30L
    val REMINDER_CHOICES = listOf(7, 15, 30, 60, 90)
    /** Reminders arrive at 9 in the morning. */
    const val REMINDER_MINUTE = 9 * 60

    fun status(expiryDay: Long?, today: Long): ExpiryStatus {
        if (expiryDay == null) return ExpiryStatus(ExpiryState.NONE, 0)
        val left = expiryDay - today
        return when {
            left < 0 -> ExpiryStatus(ExpiryState.EXPIRED, -left)
            left == 0L -> ExpiryStatus(ExpiryState.TODAY, 0)
            left <= SOON_DAYS -> ExpiryStatus(ExpiryState.EXPIRING, left)
            else -> ExpiryStatus(ExpiryState.VALID, left)
        }
    }

    fun label(status: ExpiryStatus): String = when (status.state) {
        ExpiryState.NONE -> "No expiry date"
        ExpiryState.VALID -> "Valid"
        ExpiryState.EXPIRING -> if (status.days == 1L) "Expiring tomorrow" else "Expiring in ${status.days} days"
        ExpiryState.TODAY -> "Expires today"
        ExpiryState.EXPIRED -> if (status.days == 1L) "Expired yesterday" else "Expired ${status.days} days ago"
    }

    /** Day on which the reminder fires, or null when there is nothing to remind about. */
    fun reminderDay(expiryDay: Long?, daysBefore: Int?): Long? =
        if (expiryDay == null || daysBefore == null || daysBefore < 0) null else expiryDay - daysBefore

    /**
     * Notification text. It names only the kind of card and the date: notifications are visible on the lock
     * screen and stored unencrypted, so the title, holder and number of the card are deliberately left out.
     */
    fun reminderTitle(kind: CardKind): String = "ID Wallet: ${kind.label} expires soon"
    fun reminderNote(expiryDateText: String): String = "Expires on $expiryDateText. Open ID Wallet to see the card."
}

// ───────────────────────── form validation ─────────────────────────

data class WalletFormErrors(
    val title: String? = null,
    val holder: String? = null,
    val number: String? = null,
    val issuer: String? = null,
    val dates: String? = null,
    val notes: String? = null,
    val code: String? = null,
    val reminder: String? = null,
    val extras: Map<String, String> = emptyMap(),
) {
    val ok get() = listOf(title, holder, number, issuer, dates, notes, code, reminder).all { it == null } && extras.isEmpty()
}

object WalletValidation {
    const val MAX_TITLE = 60
    const val MAX_FIELD = 120
    const val MAX_NUMBER = 40
    const val MAX_NOTES = 2000
    const val MAX_CODE = 1000

    private fun max(value: String, max: Int, label: String): String? =
        if (value.length > max) "$label must be at most $max characters" else null

    /** Trims text, tidies the number, and drops fields that do not belong to the card's kind. */
    fun normalize(p: WalletPayload): WalletPayload {
        val kind = p.cardKind
        val allowed = kind.extras.map { it.key }.toSet()
        val code = if (kind.hasCode) p.codeValue.trim() else ""
        val expiry = if (kind.hasExpiry) p.expiryDate else null
        return p.copy(
            kind = kind.key, title = p.title.trim(), holder = p.holder.trim(), number = CardNumbers.normalize(kind, p.number),
            issuer = p.issuer.trim(), notes = p.notes.trim(), expiryDate = expiry,
            extras = p.extras.filterKeys { it in allowed }.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
            codeValue = code, codeFormat = CodeFormat.of(p.codeFormat).key,
            reminderDays = if (expiry == null) null else p.reminderDays,
        )
    }

    fun validate(raw: WalletPayload): WalletFormErrors {
        val p = normalize(raw)
        val kind = p.cardKind
        return WalletFormErrors(
            title = if (p.title.isEmpty()) "Title is required" else max(p.title, MAX_TITLE, "Title"),
            holder = max(p.holder, MAX_FIELD, "Name"),
            number = max(p.number, MAX_NUMBER, kind.numberLabel) ?: CardNumbers.error(kind, p.number),
            issuer = max(p.issuer, MAX_FIELD, kind.issuerLabel),
            dates = if (p.issueDate != null && p.expiryDate != null && p.issueDate > p.expiryDate) "The issue date is after the expiry date" else null,
            notes = max(p.notes, MAX_NOTES, "Notes"),
            code = Codes.error(CodeFormat.of(p.codeFormat), p.codeValue),
            reminder = if (p.reminderDays != null && p.reminderDays !in 0..365) "Choose between 0 and 365 days" else null,
            extras = kind.extras.mapNotNull { f -> max(p.extras[f.key].orEmpty(), MAX_FIELD, f.label)?.let { f.key to it } }.toMap(),
        )
    }

    /** In-memory search over title, holder, issuer and kind name (never the number). */
    fun <T> filter(items: List<T>, query: String, payloadOf: (T) -> WalletPayload): List<T> {
        val q = query.trim()
        if (q.isEmpty()) return items
        return items.filter { item ->
            val p = payloadOf(item)
            p.title.contains(q, true) || p.holder.contains(q, true) || p.issuer.contains(q, true) || p.cardKind.label.contains(q, true)
        }
    }
}
