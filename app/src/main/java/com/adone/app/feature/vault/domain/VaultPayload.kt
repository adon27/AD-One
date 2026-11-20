package com.adone.app.feature.vault.domain

import org.json.JSONException
import org.json.JSONObject

/** Category constants mirror `VaultCategory` in the entity file; duplicated here so the domain stays pure. */
object VaultKinds {
    const val LOGIN = "LOGIN"
    const val CARD = "CARD"
    const val IDENTITY = "IDENTITY"
    const val NOTE = "NOTE"
    val all = listOf(LOGIN, CARD, IDENTITY, NOTE)

    fun label(category: String): String = when (category) {
        LOGIN -> "Login"
        CARD -> "Card"
        IDENTITY -> "Identity"
        NOTE -> "Secure note"
        else -> "Item"
    }
}

/**
 * Decrypted content of one vault item. Every field is user content and is only ever stored encrypted.
 * Fields that do not apply to the item's category are empty.
 */
data class VaultPayload(
    val title: String = "",
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val holder: String = "",
    val number: String = "",
    val expiry: String = "",
    val cvv: String = "",
    val idNumber: String = "",
    val issuer: String = "",
    val notes: String = "",
) {
    /** Never expose secrets through string conversion (logs, crash reports, debuggers). */
    override fun toString(): String = "VaultPayload(redacted)"
}

/** JSON ↔ [VaultPayload]. Tolerant: missing, null and unknown keys are accepted. */
object VaultPayloadCodec {
    private const val VERSION = 1

    /** Serialises only the fields that belong to [category]. */
    fun encode(category: String, p: VaultPayload): String {
        val o = JSONObject()
        o.put("v", VERSION)
        o.put("title", p.title)
        when (category) {
            VaultKinds.LOGIN -> {
                o.put("username", p.username); o.put("password", p.password); o.put("url", p.url)
            }
            VaultKinds.CARD -> {
                o.put("holder", p.holder); o.put("number", p.number); o.put("expiry", p.expiry); o.put("cvv", p.cvv)
            }
            VaultKinds.IDENTITY -> {
                o.put("idNumber", p.idNumber); o.put("issuer", p.issuer); o.put("expiry", p.expiry)
            }
        }
        o.put("notes", p.notes)
        return o.toString()
    }

    /** Returns null when [json] is not a JSON object at all. */
    fun decodeOrNull(json: String): VaultPayload? {
        val o = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return null
        }
        fun s(key: String): String = if (!o.has(key) || o.isNull(key)) "" else o.optString(key, "")
        return VaultPayload(
            title = s("title"), username = s("username"), password = s("password"), url = s("url"),
            holder = s("holder"), number = s("number"), expiry = s("expiry"), cvv = s("cvv"),
            idNumber = s("idNumber"), issuer = s("issuer"), notes = s("notes"),
        )
    }
}

/** Field-level validation errors of the vault form; all null means valid. */
data class VaultFormErrors(
    val title: String? = null,
    val username: String? = null,
    val password: String? = null,
    val url: String? = null,
    val holder: String? = null,
    val number: String? = null,
    val expiry: String? = null,
    val cvv: String? = null,
    val idNumber: String? = null,
    val issuer: String? = null,
    val notes: String? = null,
) {
    val ok
        get() = listOf(title, username, password, url, holder, number, expiry, cvv, idNumber, issuer, notes).all { it == null }
}

object VaultValidation {
    const val MAX_TITLE = 80
    const val MAX_FIELD = 120
    const val MAX_PASSWORD = 256
    const val MAX_URL = 500
    const val MAX_NUMBER = 23
    const val MAX_ID_NUMBER = 60
    const val MAX_ID_EXPIRY = 20
    const val MAX_NOTES = 2000

    private fun max(value: String, max: Int, label: String): String? =
        if (value.length > max) "$label must be at most $max characters" else null

    /** Card number: digits and spaces only, 12–19 digits. */
    fun cardNumber(value: String): String? {
        val v = value.trim()
        if (v.isEmpty()) return "Card number is required"
        if (!v.all { it.isDigit() || it == ' ' }) return "Use digits and spaces only"
        val digits = v.count { it.isDigit() }
        return if (digits !in 12..19) "Card number must have 12 to 19 digits" else null
    }

    /** Expiry in MM/YY with month 01–12. Empty is allowed unless [required]. */
    fun cardExpiry(value: String, required: Boolean = false): String? {
        val v = value.trim()
        if (v.isEmpty()) return if (required) "Expiry is required" else null
        val m = Regex("""(\d{2})/(\d{2})""").matchEntire(v) ?: return "Use the format MM/YY"
        return if (m.groupValues[1].toInt() !in 1..12) "Month must be 01 to 12" else null
    }

    fun cvv(value: String): String? {
        val v = value.trim()
        if (v.isEmpty()) return null
        return if (v.length in 3..4 && v.all { it.isDigit() }) null else "CVV must be 3 or 4 digits"
    }

    /** Trims text (never the password, where spaces can be significant) and blanks fields of other categories. */
    fun normalize(category: String, p: VaultPayload): VaultPayload {
        val base = VaultPayload(title = p.title.trim(), notes = p.notes.trim())
        return when (category) {
            VaultKinds.LOGIN -> base.copy(username = p.username.trim(), password = p.password, url = p.url.trim())
            VaultKinds.CARD -> base.copy(
                holder = p.holder.trim(), number = p.number.trim().replace(Regex(" +"), " "),
                expiry = p.expiry.trim(), cvv = p.cvv.trim(),
            )
            VaultKinds.IDENTITY -> base.copy(idNumber = p.idNumber.trim(), issuer = p.issuer.trim(), expiry = p.expiry.trim())
            else -> base
        }
    }

    fun validate(category: String, raw: VaultPayload): VaultFormErrors {
        val p = normalize(category, raw)
        val title = if (p.title.isEmpty()) "Title is required" else max(p.title, MAX_TITLE, "Title")
        val notes = when {
            category == VaultKinds.NOTE && p.notes.isEmpty() -> "Write the note"
            else -> max(p.notes, MAX_NOTES, "Notes")
        }
        return when (category) {
            VaultKinds.LOGIN -> VaultFormErrors(
                title = title, notes = notes,
                username = max(p.username, MAX_FIELD, "Username"),
                password = max(p.password, MAX_PASSWORD, "Password"),
                url = max(p.url, MAX_URL, "Website") ?: if (p.url.contains(' ')) "Website must not contain spaces" else null,
            )
            VaultKinds.CARD -> VaultFormErrors(
                title = title, notes = notes,
                holder = max(p.holder, MAX_FIELD, "Cardholder"),
                number = cardNumber(p.number),
                expiry = cardExpiry(p.expiry),
                cvv = cvv(p.cvv),
            )
            VaultKinds.IDENTITY -> VaultFormErrors(
                title = title, notes = notes,
                idNumber = if (p.idNumber.isEmpty()) "ID number is required" else max(p.idNumber, MAX_ID_NUMBER, "ID number"),
                issuer = max(p.issuer, MAX_FIELD, "Issuer"),
                expiry = max(p.expiry, MAX_ID_EXPIRY, "Expiry"),
            )
            VaultKinds.NOTE -> VaultFormErrors(title = title, notes = notes)
            else -> VaultFormErrors(title = "Unknown item type")
        }
    }

    /** In-memory search by title (case-insensitive substring) plus optional category filter. */
    fun <T> filter(items: List<T>, query: String, category: String?, titleOf: (T) -> String, categoryOf: (T) -> String): List<T> {
        val q = query.trim()
        return items.filter { (category == null || categoryOf(it) == category) && (q.isEmpty() || titleOf(it).contains(q, ignoreCase = true)) }
    }
}
