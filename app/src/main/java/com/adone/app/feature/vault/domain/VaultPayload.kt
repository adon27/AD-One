package com.adone.app.feature.vault.domain

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Category constants mirror `VaultCategory` in the entity file; duplicated here so the domain stays pure. */
object VaultKinds {
    const val LOGIN = "LOGIN"
    const val CARD = "CARD"
    const val IDENTITY = "IDENTITY"
    const val NOTE = "NOTE"

    /**
     * A passkey (see the passkey package). Deliberately not in [all]: it has its own content format and screens, is
     * never created or edited through the item form, and is left out of the item list, password health and exports.
     */
    const val PASSKEY = "PASSKEY"
    val all = listOf(LOGIN, CARD, IDENTITY, NOTE)

    fun label(category: String): String = when (category) {
        LOGIN -> "Login"
        CARD -> "Card"
        IDENTITY -> "Identity"
        NOTE -> "Secure note"
        PASSKEY -> "Passkey"
        else -> "Item"
    }
}

/** A user-defined name / value pair. [hidden] values are masked like passwords. */
data class CustomField(val name: String = "", val value: String = "", val hidden: Boolean = false) {
    override fun toString(): String = "CustomField(redacted)"
}

/** A password that was replaced, and when. */
data class PasswordHistoryEntry(val password: String, val replacedAt: Long) {
    override fun toString(): String = "PasswordHistoryEntry(redacted)"
}

/**
 * Decrypted content of one vault item. Every field is user content and is only ever stored encrypted.
 * Fields that do not apply to the item's category are empty.
 */
data class VaultPayload(
    val title: String = "",
    val username: String = "",
    val password: String = "",
    /** Websites of a login; the first one is the main address. */
    val urls: List<String> = emptyList(),
    /** Authenticator key of a login: a Base32 secret or a whole `otpauth://totp/…` link. */
    val totp: String = "",
    val holder: String = "",
    val number: String = "",
    val expiry: String = "",
    val cvv: String = "",
    val idNumber: String = "",
    val issuer: String = "",
    val notes: String = "",
    val fields: List<CustomField> = emptyList(),
    val favorite: Boolean = false,
    val folder: String = "",
    /** Replaced passwords of a login, newest first, at most [VaultHistory.MAX_ENTRIES]. */
    val history: List<PasswordHistoryEntry> = emptyList(),
    /** Epoch millis the current password was set; 0 when unknown (items saved before this was recorded). */
    val passwordChangedAt: Long = 0L,
) {
    /** Never expose secrets through string conversion (logs, crash reports, debuggers). */
    override fun toString(): String = "VaultPayload(redacted)"
}

/** JSON ↔ [VaultPayload]. Tolerant: missing, null and unknown keys are accepted. */
object VaultPayloadCodec {
    private const val VERSION = 2

    /** Serialises only the fields that belong to [category]. */
    fun encode(category: String, p: VaultPayload): String {
        val o = JSONObject()
        o.put("v", VERSION)
        o.put("title", p.title)
        when (category) {
            VaultKinds.LOGIN -> {
                o.put("username", p.username); o.put("password", p.password)
                // "url" keeps the main address readable by version 1 of this format.
                o.put("url", p.urls.firstOrNull() ?: "")
                o.put("urls", JSONArray(p.urls))
                o.put("totp", p.totp)
                o.put("passwordChangedAt", p.passwordChangedAt)
                o.put("history", JSONArray().apply {
                    p.history.forEach { put(JSONObject().put("password", it.password).put("replacedAt", it.replacedAt)) }
                })
            }
            VaultKinds.CARD -> {
                o.put("holder", p.holder); o.put("number", p.number); o.put("expiry", p.expiry); o.put("cvv", p.cvv)
            }
            VaultKinds.IDENTITY -> {
                o.put("idNumber", p.idNumber); o.put("issuer", p.issuer); o.put("expiry", p.expiry)
            }
        }
        o.put("notes", p.notes)
        o.put("favorite", p.favorite)
        o.put("folder", p.folder)
        o.put("fields", JSONArray().apply {
            p.fields.forEach { put(JSONObject().put("name", it.name).put("value", it.value).put("hidden", it.hidden)) }
        })
        return o.toString()
    }

    /** Returns null when [json] is not a JSON object at all. */
    fun decodeOrNull(json: String): VaultPayload? {
        val o = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return null
        }
        fun s(from: JSONObject, key: String): String = if (!from.has(key) || from.isNull(key)) "" else from.optString(key, "")
        fun s(key: String): String = s(o, key)

        val urls = ArrayList<String>()
        o.optJSONArray("urls")?.let { a ->
            for (i in 0 until a.length()) if (!a.isNull(i)) a.optString(i, "").takeIf { it.isNotEmpty() }?.let { urls += it }
        }
        if (urls.isEmpty()) s("url").takeIf { it.isNotEmpty() }?.let { urls += it }

        val fields = ArrayList<CustomField>()
        o.optJSONArray("fields")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { f -> fields += CustomField(s(f, "name"), s(f, "value"), f.optBoolean("hidden", false)) }
        }
        val history = ArrayList<PasswordHistoryEntry>()
        o.optJSONArray("history")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { h ->
                val password = s(h, "password")
                if (password.isNotEmpty()) history += PasswordHistoryEntry(password, h.optLong("replacedAt", 0L))
            }
        }
        return VaultPayload(
            title = s("title"), username = s("username"), password = s("password"), urls = urls, totp = s("totp"),
            holder = s("holder"), number = s("number"), expiry = s("expiry"), cvv = s("cvv"),
            idNumber = s("idNumber"), issuer = s("issuer"), notes = s("notes"),
            fields = fields, favorite = o.optBoolean("favorite", false), folder = s("folder"),
            history = history.take(VaultHistory.MAX_ENTRIES), passwordChangedAt = o.optLong("passwordChangedAt", 0L),
        )
    }
}

/** Keeps the password history of logins up to date. Pure: the time is passed in. */
object VaultHistory {
    const val MAX_ENTRIES = 5

    /**
     * Returns [next] with history and "password last changed" carried over from [previous] (null for a new item).
     * When the password differs, the old one moves to the front of the history, stamped [now].
     */
    fun onSave(previous: VaultPayload?, next: VaultPayload, now: Long): VaultPayload = when {
        previous == null -> next.copy(
            history = next.history.take(MAX_ENTRIES),
            passwordChangedAt = if (next.password.isEmpty()) 0L else next.passwordChangedAt.takeIf { it > 0 } ?: now,
        )
        previous.password == next.password -> next.copy(history = previous.history, passwordChangedAt = previous.passwordChangedAt)
        else -> next.copy(
            history = (if (previous.password.isEmpty()) previous.history
            else listOf(PasswordHistoryEntry(previous.password, now)) + previous.history).take(MAX_ENTRIES),
            passwordChangedAt = if (next.password.isEmpty()) 0L else now,
        )
    }
}

/** Field-level validation errors of the vault form; all null means valid. */
data class VaultFormErrors(
    val title: String? = null,
    val username: String? = null,
    val password: String? = null,
    val url: String? = null,
    val totp: String? = null,
    val holder: String? = null,
    val number: String? = null,
    val expiry: String? = null,
    val cvv: String? = null,
    val idNumber: String? = null,
    val issuer: String? = null,
    val notes: String? = null,
    val folder: String? = null,
    val fields: String? = null,
) {
    val ok
        get() = listOf(title, username, password, url, totp, holder, number, expiry, cvv, idNumber, issuer, notes, folder, fields).all { it == null }
}

/** What the list is narrowed to. [folder]: null = every folder, "" = items without a folder. */
data class VaultFilter(
    val query: String = "",
    val category: String? = null,
    val folder: String? = null,
    val favoritesOnly: Boolean = false,
)

object VaultValidation {
    const val MAX_TITLE = 80
    const val MAX_FIELD = 256
    const val MAX_PASSWORD = 1000
    const val MAX_URL = 2000
    const val MAX_URLS = 10
    const val MAX_TOTP = 600
    const val MAX_NUMBER = 23
    const val MAX_ID_NUMBER = 60
    const val MAX_ID_EXPIRY = 20
    const val MAX_NOTES = 10_000
    const val MAX_FOLDER = 60
    const val MAX_CUSTOM_FIELDS = 30
    const val MAX_CUSTOM_NAME = 80
    const val MAX_CUSTOM_VALUE = 2000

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

    /** Trims text (never passwords or field values, where spaces can be significant) and blanks fields of other categories. */
    fun normalize(category: String, p: VaultPayload): VaultPayload {
        val base = VaultPayload(
            title = p.title.trim(), notes = p.notes.trim(), favorite = p.favorite, folder = p.folder.trim(),
            fields = p.fields.map { it.copy(name = it.name.trim()) }.filter { it.name.isNotEmpty() || it.value.isNotEmpty() },
        )
        return when (category) {
            VaultKinds.LOGIN -> base.copy(
                username = p.username.trim(), password = p.password,
                urls = p.urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                totp = p.totp.trim(), history = p.history, passwordChangedAt = p.passwordChangedAt,
            )
            VaultKinds.CARD -> base.copy(
                holder = p.holder.trim(), number = p.number.trim().replace(Regex(" +"), " "),
                expiry = p.expiry.trim(), cvv = p.cvv.trim(),
            )
            VaultKinds.IDENTITY -> base.copy(idNumber = p.idNumber.trim(), issuer = p.issuer.trim(), expiry = p.expiry.trim())
            else -> base
        }
    }

    private fun customFields(fields: List<CustomField>): String? = when {
        fields.size > MAX_CUSTOM_FIELDS -> "At most $MAX_CUSTOM_FIELDS custom fields"
        fields.any { it.name.isEmpty() } -> "Give every custom field a name"
        fields.any { it.name.length > MAX_CUSTOM_NAME } -> "Field names must be at most $MAX_CUSTOM_NAME characters"
        fields.any { it.value.length > MAX_CUSTOM_VALUE } -> "Field values must be at most $MAX_CUSTOM_VALUE characters"
        else -> null
    }

    fun validate(category: String, raw: VaultPayload): VaultFormErrors {
        val p = normalize(category, raw)
        val title = if (p.title.isEmpty()) "Title is required" else max(p.title, MAX_TITLE, "Title")
        val notes = when {
            category == VaultKinds.NOTE && p.notes.isEmpty() && p.fields.isEmpty() -> "Write the note"
            else -> max(p.notes, MAX_NOTES, "Notes")
        }
        val common = VaultFormErrors(title = title, notes = notes, folder = max(p.folder, MAX_FOLDER, "Folder"), fields = customFields(p.fields))
        return when (category) {
            VaultKinds.LOGIN -> common.copy(
                username = max(p.username, MAX_FIELD, "Username"),
                password = max(p.password, MAX_PASSWORD, "Password"),
                url = when {
                    p.urls.size > MAX_URLS -> "At most $MAX_URLS websites"
                    p.urls.any { it.length > MAX_URL } -> "A website must be at most $MAX_URL characters"
                    p.urls.any { u -> u.any { it.isWhitespace() } } -> "Website must not contain spaces"
                    else -> null
                },
                totp = if (p.totp.length > MAX_TOTP) "The authenticator key is too long" else VaultTotp.problem(p.totp),
            )
            VaultKinds.CARD -> common.copy(
                holder = max(p.holder, MAX_FIELD, "Cardholder"),
                number = cardNumber(p.number),
                expiry = cardExpiry(p.expiry),
                cvv = cvv(p.cvv),
            )
            VaultKinds.IDENTITY -> common.copy(
                idNumber = when {
                    p.idNumber.isEmpty() && p.fields.isEmpty() -> "ID number is required"
                    else -> max(p.idNumber, MAX_ID_NUMBER, "ID number")
                },
                issuer = max(p.issuer, MAX_FIELD, "Issuer"),
                expiry = max(p.expiry, MAX_ID_EXPIRY, "Expiry"),
            )
            VaultKinds.NOTE -> common
            else -> VaultFormErrors(title = "Unknown item type")
        }
    }

    /** In-memory search by title (case-insensitive substring) plus optional category filter. */
    fun <T> filter(items: List<T>, query: String, category: String?, titleOf: (T) -> String, categoryOf: (T) -> String): List<T> {
        val q = query.trim()
        return items.filter { (category == null || categoryOf(it) == category) && (q.isEmpty() || titleOf(it).contains(q, ignoreCase = true)) }
    }

    /**
     * Full list filter. The search looks at title, username, websites and folder — never at passwords,
     * notes, card numbers or custom field values.
     */
    fun matches(category: String, p: VaultPayload, f: VaultFilter): Boolean {
        if (f.category != null && category != f.category) return false
        if (f.favoritesOnly && !p.favorite) return false
        if (f.folder != null && !p.folder.equals(f.folder, ignoreCase = true)) return false
        val q = f.query.trim()
        if (q.isEmpty()) return true
        return p.title.contains(q, true) || p.username.contains(q, true) || p.folder.contains(q, true) || p.urls.any { it.contains(q, true) }
    }

    /** Distinct folder names in use, sorted, compared without regard to case. */
    fun folders(payloads: List<VaultPayload>): List<String> =
        payloads.map { it.folder.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
}
