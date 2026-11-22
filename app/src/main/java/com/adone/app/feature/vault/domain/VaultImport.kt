package com.adone.app.feature.vault.domain

import com.adone.app.core.util.JsonGuard
import com.adone.app.core.util.userMessage
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

/** One item read from an import file. */
class ImportItem(val category: String, val payload: VaultPayload)

/** [ImportItem] plus whether it is already in the vault (or repeated in the file). Duplicates are not imported. */
class ImportCandidate(val item: ImportItem, val duplicate: Boolean)

/** Result of reading a file. [notes] are plain statements for the user (counts and reasons, never secrets). */
class ImportBatch(val source: String, val items: List<ImportItem>, val notes: List<String>)

sealed class ImportParse {
    class Parsed(val batch: ImportBatch) : ImportParse()

    /** A CSV file whose columns are not known: the user has to say which column is what. */
    class NeedsMapping(val rows: List<List<String>>, val guess: CsvMapping) : ImportParse()

    /** An encrypted export: cannot be read. [help] says what to do instead. */
    class Encrypted(val help: String) : ImportParse()

    class Unrecognised(val message: String) : ImportParse()
}

/** Which column of a generic CSV file holds what (zero-based; null = not present). */
data class CsvMapping(
    val hasHeader: Boolean = true,
    val title: Int? = null,
    val url: Int? = null,
    val username: Int? = null,
    val password: Int? = null,
    val notes: Int? = null,
    val totp: Int? = null,
    val folder: Int? = null,
) {
    /** Null when usable; otherwise what is missing. */
    fun problem(): String? = when {
        password == null && username == null && notes == null -> "Choose at least the password, username or notes column"
        title == null && url == null -> "Choose the column that holds the name or the website"
        else -> null
    }
}

/** Parsers for the export files of other password managers. Pure: text in, items out. Nothing is written anywhere. */
object VaultImport {
    const val BITWARDEN_ENCRYPTED_HELP =
        "This Bitwarden export is encrypted and cannot be opened here. In Bitwarden choose Tools → Export vault, " +
            "set the file format to \".json\" (not \".json (Encrypted)\" or password protected), import that file here, then delete it."

    // ───────────────────────── entry points ─────────────────────────

    /** Detects the format from the content: Bitwarden JSON, or a CSV in one of the known layouts. */
    fun parse(text: String): ImportParse = try {
        val parsed = parseUnguarded(text)
        // One Keystore operation and one row per item: a file beyond this is not a password export.
        if (parsed is ImportParse.Parsed && parsed.batch.items.size > MAX_ITEMS) {
            ImportParse.Unrecognised("This file has more than $MAX_ITEMS items, which is more than AD ONE can import at once. Split it into smaller files.")
        } else if (parsed is ImportParse.NeedsMapping && parsed.rows.size > MAX_ITEMS + 1) {
            ImportParse.Unrecognised("This file has more than $MAX_ITEMS rows, which is more than AD ONE can import at once. Split it into smaller files.")
        } else {
            parsed
        }
    } catch (e: Throwable) {
        // A hostile file must fail the import, not the app (P2SEC-04): StackOverflowError and OutOfMemoryError are Errors.
        ImportParse.Unrecognised(e.userMessage("The file could not be read. It may be damaged."))
    }

    const val MAX_ITEMS = 20_000

    private fun parseUnguarded(text: String): ImportParse {
        val t = text.removePrefix("﻿").trimStart()
        if (t.isEmpty()) return ImportParse.Unrecognised("The file is empty.")
        if (t.startsWith("{")) return parseBitwardenJson(t)
        if (t.startsWith("[")) return ImportParse.Unrecognised("This JSON file is not a Bitwarden export.")
        val rows = Csv.parse(text).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return ImportParse.Unrecognised("The file is empty.")
        if (rows.all { it.size < 2 }) {
            return ImportParse.Unrecognised("This file is not a CSV or Bitwarden JSON export. If it is an encrypted export, export it unencrypted first.")
        }
        val header = rows.first().map { it.trim().lowercase() }
        return when {
            "card_number" in header && "custom_fields" in header && "type" in header -> ImportParse.Parsed(adoneCsv(rows))
            "login_password" in header || "login_username" in header -> ImportParse.Parsed(bitwardenCsv(rows))
            "timepasswordchanged" in header || ("formactionorigin" in header && "password" in header) -> ImportParse.Parsed(firefoxCsv(rows))
            header.containsAll(listOf("name", "url", "username", "password")) -> ImportParse.Parsed(chromeCsv(rows))
            else -> ImportParse.NeedsMapping(rows, guessMapping(rows.first()))
        }
    }

    // ───────────────────────── shared helpers ─────────────────────────

    private fun hostOf(url: String): String =
        url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':').removePrefix("www.")

    private fun titleFor(name: String, urls: List<String>, username: String): String =
        name.trim().ifEmpty { urls.firstOrNull()?.let(::hostOf).orEmpty() }.ifEmpty { username.trim() }.ifEmpty { "Untitled" }.take(VaultValidation.MAX_TITLE)

    /**
     * Normalises items and leaves out the ones that cannot be stored: a field longer than the vault allows,
     * or an authenticator key this app cannot use (the key is then kept as a hidden custom field instead of being lost).
     */
    private fun finish(source: String, raw: List<ImportItem>, notes: MutableList<String>): ImportBatch {
        val out = ArrayList<ImportItem>(raw.size)
        var tooLong = 0
        var totpMoved = 0
        for (item in raw) {
            var p = VaultValidation.normalize(item.category, item.payload)
            if (item.category == VaultKinds.LOGIN && p.totp.isNotEmpty() && VaultTotp.problem(p.totp) != null) {
                p = p.copy(totp = "", fields = p.fields + CustomField("Authenticator key (unsupported type)", p.totp, hidden = true))
                totpMoved++
            }
            if (lengthsOk(item.category, p)) out += ImportItem(item.category, p) else tooLong++
        }
        if (totpMoved > 0) notes += "$totpMoved authenticator key(s) of a kind AD ONE cannot use were kept as hidden custom fields."
        if (tooLong > 0) notes += "$tooLong item(s) have a field longer than the vault allows and will not be imported."
        return ImportBatch(source, out, notes)
    }

    /** Length limits only: imported items are not forced through the stricter form rules (card number format and so on). */
    private fun lengthsOk(category: String, p: VaultPayload): Boolean {
        val v = VaultValidation
        return p.title.length <= v.MAX_TITLE && p.username.length <= v.MAX_FIELD && p.password.length <= v.MAX_PASSWORD &&
            p.urls.size <= v.MAX_URLS && p.urls.all { it.length <= v.MAX_URL } && p.totp.length <= v.MAX_TOTP &&
            p.holder.length <= v.MAX_FIELD && p.number.length <= 40 && p.expiry.length <= v.MAX_ID_EXPIRY && p.cvv.length <= 8 &&
            p.idNumber.length <= v.MAX_ID_NUMBER && p.issuer.length <= v.MAX_FIELD && p.notes.length <= v.MAX_NOTES &&
            p.folder.length <= v.MAX_FOLDER && p.fields.size <= v.MAX_CUSTOM_FIELDS &&
            p.fields.all { it.name.isNotEmpty() && it.name.length <= v.MAX_CUSTOM_NAME && it.value.length <= v.MAX_CUSTOM_VALUE } &&
            category in VaultKinds.all
    }

    private fun identityKey(category: String, p: VaultPayload): String = listOf(
        category, p.title.trim().lowercase(), p.username.trim(), p.password, p.urls.joinToString("\n"), p.totp,
        p.holder, p.number.filter { it.isDigit() }, p.expiry, p.cvv, p.idNumber, p.issuer, p.notes.trim(),
        p.fields.joinToString("\n") { it.name + "\u0001" + it.value },
    ).joinToString("\u0000")

    /** Marks items that are exactly like one in [existing] (same type and content; folder and favourite do not count) or repeat in the file. */
    fun markDuplicates(existing: List<ImportItem>, incoming: List<ImportItem>): List<ImportCandidate> {
        val seen = existing.mapTo(HashSet()) { identityKey(it.category, VaultValidation.normalize(it.category, it.payload)) }
        return incoming.map { ImportCandidate(it, duplicate = !seen.add(identityKey(it.category, it.payload))) }
    }

    // ───────────────────────── Bitwarden JSON ─────────────────────────

    private fun str(o: JSONObject?, key: String): String = if (o == null || !o.has(key) || o.isNull(key)) "" else o.optString(key, "")

    private fun millis(text: String): Long = if (text.isBlank()) 0L else try {
        Instant.parse(text.trim()).toEpochMilli()
    } catch (e: Exception) {
        0L
    }

    fun parseBitwardenJson(text: String): ImportParse {
        // org.json recurses once per bracket: refuse absurd nesting before it can overflow the stack.
        if (JsonGuard.tooDeep(text)) return ImportParse.Unrecognised("This JSON file is nested too deeply to be a Bitwarden export. It may be damaged.")
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return ImportParse.Unrecognised("The file looks like JSON but could not be read. It may be damaged or cut off.")
        }
        if (root.optBoolean("encrypted", false) || root.optBoolean("passwordProtected", false) || root.has("encKeyValidation_DO_NOT_EDIT")) {
            return ImportParse.Encrypted(BITWARDEN_ENCRYPTED_HELP)
        }
        val items = root.optJSONArray("items") ?: return ImportParse.Unrecognised("This JSON file is not a Bitwarden export (it has no \"items\").")

        val folders = HashMap<String, String>()
        root.optJSONArray("folders")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { f -> folders[str(f, "id")] = str(f, "name").trim() }
        }
        // Organisation exports use collections instead of folders.
        root.optJSONArray("collections")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { f -> folders[str(f, "id")] = str(f, "name").trim() }
        }

        val out = ArrayList<ImportItem>()
        val notes = ArrayList<String>()
        var unsupported = 0
        var passkeys = 0
        var deleted = 0
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (str(o, "deletedDate").isNotEmpty()) { deleted++; continue }
            val folder = folders[str(o, "folderId")]
                ?: o.optJSONArray("collectionIds")?.let { c -> if (c.length() > 0 && !c.isNull(0)) folders[c.optString(0, "")] else null }
                ?: ""
            val fields = ArrayList<CustomField>()
            o.optJSONArray("fields")?.let { a ->
                for (j in 0 until a.length()) a.optJSONObject(j)?.let { f ->
                    // 0 text, 1 hidden, 2 checkbox ("true"/"false"), 3 linked to another field (carries no value of its own).
                    val type = f.optInt("type", 0)
                    val name = str(f, "name").trim().ifEmpty { "Field ${j + 1}" }
                    if (type != 3) fields += CustomField(name.take(VaultValidation.MAX_CUSTOM_NAME), str(f, "value"), hidden = type == 1)
                }
            }
            val base = VaultPayload(notes = str(o, "notes"), favorite = o.optBoolean("favorite", false), folder = folder.take(VaultValidation.MAX_FOLDER))
            val name = str(o, "name")
            when (o.optInt("type", 0)) {
                1 -> {
                    val login = o.optJSONObject("login")
                    val urls = ArrayList<String>()
                    login?.optJSONArray("uris")?.let { a ->
                        for (j in 0 until a.length()) a.optJSONObject(j)?.let { u -> str(u, "uri").trim().takeIf { it.isNotEmpty() }?.let { urls += it } }
                    }
                    if ((login?.optJSONArray("fido2Credentials")?.length() ?: 0) > 0) passkeys++
                    val history = ArrayList<PasswordHistoryEntry>()
                    o.optJSONArray("passwordHistory")?.let { a ->
                        for (j in 0 until a.length()) a.optJSONObject(j)?.let { h ->
                            str(h, "password").takeIf { it.isNotEmpty() }?.let { history += PasswordHistoryEntry(it, millis(str(h, "lastUsedDate"))) }
                        }
                    }
                    val password = str(login, "password")
                    val changedAt = if (password.isEmpty()) 0L
                    else millis(str(login, "passwordRevisionDate")).takeIf { it > 0 } ?: millis(str(o, "creationDate"))
                    out += ImportItem(
                        VaultKinds.LOGIN,
                        base.copy(
                            title = titleFor(name, urls, str(login, "username")),
                            username = str(login, "username"), password = password, urls = urls.distinct().take(VaultValidation.MAX_URLS),
                            totp = str(login, "totp"), fields = fields,
                            history = history.sortedByDescending { it.replacedAt }.take(VaultHistory.MAX_ENTRIES), passwordChangedAt = changedAt,
                        ),
                    )
                }
                2 -> out += ImportItem(VaultKinds.NOTE, base.copy(title = titleFor(name, emptyList(), ""), fields = fields))
                3 -> {
                    val card = o.optJSONObject("card")
                    str(card, "brand").takeIf { it.isNotBlank() }?.let { fields.add(0, CustomField("Brand", it)) }
                    out += ImportItem(
                        VaultKinds.CARD,
                        base.copy(
                            title = titleFor(name, emptyList(), ""), holder = str(card, "cardholderName"), number = str(card, "number"),
                            expiry = cardExpiry(str(card, "expMonth"), str(card, "expYear")), cvv = str(card, "code"), fields = fields,
                        ),
                    )
                }
                4 -> out += ImportItem(VaultKinds.IDENTITY, bitwardenIdentity(base, name, o.optJSONObject("identity"), fields))
                else -> unsupported++
            }
        }
        if (deleted > 0) notes += "$deleted item(s) in Bitwarden's trash were left out."
        if (unsupported > 0) notes += "$unsupported item(s) of a type AD ONE does not have (for example SSH keys) were left out."
        if (passkeys > 0) notes += "$passkeys login(s) have passkeys. Passkeys cannot be imported; the rest of each login is."
        return ImportParse.Parsed(finish("Bitwarden (JSON)", out, notes))
    }

    /** "9" + "2029" → "09/29". Anything unexpected is passed through so no information is dropped. */
    private fun cardExpiry(month: String, year: String): String {
        val m = month.trim().toIntOrNull()
        val y = year.trim().toIntOrNull()
        return when {
            m != null && m in 1..12 && y != null && y >= 0 -> m.toString().padStart(2, '0') + "/" + (y % 100).toString().padStart(2, '0')
            month.isBlank() && year.isBlank() -> ""
            else -> listOf(month.trim(), year.trim()).filter { it.isNotEmpty() }.joinToString("/")
        }
    }

    private const val ID_NUMBER_FIELD = "ID number"
    private const val ID_ISSUER_FIELD = "Issuer"
    private const val ID_EXPIRY_FIELD = "Expiry"

    private fun bitwardenIdentity(base: VaultPayload, name: String, id: JSONObject?, custom: MutableList<CustomField>): VaultPayload {
        // AD ONE's own export writes these three as custom fields; read them back into their real places.
        fun take(label: String): String {
            val i = custom.indexOfFirst { it.name == label }
            return if (i < 0) "" else custom.removeAt(i).value
        }
        var idNumber = take(ID_NUMBER_FIELD)
        val issuer = take(ID_ISSUER_FIELD)
        val expiry = take(ID_EXPIRY_FIELD)

        val fields = ArrayList<CustomField>()
        fun add(label: String, key: String, hidden: Boolean = false) {
            str(id, key).trim().takeIf { it.isNotEmpty() }?.let { fields += CustomField(label, it, hidden) }
        }
        val fullName = listOf(str(id, "title"), str(id, "firstName"), str(id, "middleName"), str(id, "lastName")).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        if (fullName.isNotEmpty()) fields += CustomField("Name", fullName)
        add("Username", "username"); add("Company", "company"); add("Email", "email"); add("Phone", "phone")
        val address = listOf("address1", "address2", "address3", "city", "state", "postalCode", "country").map { str(id, it).trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        if (address.isNotEmpty()) fields += CustomField("Address", address)
        // The first government number becomes the item's ID number; the others stay as hidden fields.
        for ((label, key) in listOf("Passport number" to "passportNumber", "Licence number" to "licenseNumber", "Social security number" to "ssn")) {
            val value = str(id, key).trim()
            if (value.isEmpty()) continue
            if (idNumber.isEmpty() && value.length <= VaultValidation.MAX_ID_NUMBER) idNumber = value else fields += CustomField(label, value, hidden = true)
        }
        return base.copy(
            title = titleFor(name, emptyList(), fullName), idNumber = idNumber, issuer = issuer, expiry = expiry,
            fields = fields + custom,
        )
    }

    // ───────────────────────── CSV layouts ─────────────────────────

    private class Table(rows: List<List<String>>) {
        private val index: Map<String, Int> = rows.first().mapIndexed { i, h -> h.trim().lowercase() to i }.reversed().toMap()
        val body: List<List<String>> = rows.drop(1)
        fun has(name: String) = name in index
        fun get(row: List<String>, name: String): String = index[name]?.let { row.getOrNull(it) }.orEmpty()
    }

    /** Bitwarden CSV: folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp */
    fun bitwardenCsv(rows: List<List<String>>): ImportBatch {
        val t = Table(rows)
        val out = ArrayList<ImportItem>()
        val notes = ArrayList<String>()
        var other = 0
        for (r in t.body) {
            // "fields" holds one "name: value" per line.
            val fields = t.get(r, "fields").lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
                val colon = line.indexOf(": ")
                if (colon > 0) CustomField(line.substring(0, colon).take(VaultValidation.MAX_CUSTOM_NAME), line.substring(colon + 2))
                else CustomField("Field", line)
            }
            val base = VaultPayload(
                notes = t.get(r, "notes"), favorite = t.get(r, "favorite").trim() == "1" || t.get(r, "favorite").trim().equals("true", true),
                folder = t.get(r, "folder").trim().take(VaultValidation.MAX_FOLDER), fields = fields,
            )
            when (t.get(r, "type").trim().lowercase()) {
                "login", "" -> {
                    val urls = t.get(r, "login_uri").split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(VaultValidation.MAX_URLS)
                    val username = t.get(r, "login_username")
                    out += ImportItem(
                        VaultKinds.LOGIN,
                        base.copy(title = titleFor(t.get(r, "name"), urls, username), username = username, password = t.get(r, "login_password"), urls = urls, totp = t.get(r, "login_totp")),
                    )
                }
                "note" -> out += ImportItem(VaultKinds.NOTE, base.copy(title = titleFor(t.get(r, "name"), emptyList(), "")))
                else -> other++
            }
        }
        if (other > 0) notes += "$other row(s) of another type were left out. Bitwarden's CSV holds only logins and notes — use its JSON export for cards and identities."
        return finish("Bitwarden (CSV)", out, notes)
    }

    /** The generic CSV written by [VaultExport.genericCsv], so an export of this app can be read back. */
    fun adoneCsv(rows: List<List<String>>): ImportBatch {
        val t = Table(rows)
        val out = ArrayList<ImportItem>()
        val notes = ArrayList<String>()
        var unknown = 0
        for (r in t.body) {
            val category = t.get(r, "type").trim().uppercase()
            if (category !in VaultKinds.all) { unknown++; continue }
            // The CSV does not record which custom fields were hidden, so all of them come back hidden.
            val fields = t.get(r, "custom_fields").lines().filter { it.isNotBlank() }.map { line ->
                val colon = line.indexOf(": ")
                if (colon > 0) CustomField(line.substring(0, colon), line.substring(colon + 2), hidden = true) else CustomField("Field", line, hidden = true)
            }
            val urls = t.get(r, "url").split(' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            out += ImportItem(
                category,
                VaultPayload(
                    title = titleFor(t.get(r, "name"), urls, t.get(r, "username")), username = t.get(r, "username"), password = t.get(r, "password"),
                    urls = urls, totp = t.get(r, "totp"), folder = t.get(r, "folder"), favorite = t.get(r, "favorite").trim() == "1",
                    notes = t.get(r, "notes"), holder = t.get(r, "cardholder"), number = t.get(r, "card_number"), cvv = t.get(r, "card_cvv"),
                    expiry = if (category == VaultKinds.CARD) t.get(r, "card_expiry") else t.get(r, "id_expiry"),
                    idNumber = t.get(r, "id_number"), issuer = t.get(r, "id_issuer"), fields = fields,
                ),
            )
        }
        if (unknown > 0) notes += "$unknown row(s) with an unknown type were left out."
        if (out.any { it.payload.fields.isNotEmpty() }) notes += "Custom fields come back as hidden fields: the CSV does not record which ones were hidden."
        return finish("AD ONE vault (CSV)", out, notes)
    }

    /** Chrome, Edge, Brave and other Chromium browsers: name,url,username,password[,note] */
    fun chromeCsv(rows: List<List<String>>): ImportBatch {
        val t = Table(rows)
        val out = t.body.map { r ->
            val urls = listOf(t.get(r, "url").trim()).filter { it.isNotEmpty() }
            val username = t.get(r, "username")
            ImportItem(
                VaultKinds.LOGIN,
                VaultPayload(
                    title = titleFor(t.get(r, "name"), urls, username), username = username, password = t.get(r, "password"), urls = urls,
                    notes = if (t.has("note")) t.get(r, "note") else t.get(r, "notes"),
                ),
            )
        }
        return finish("Browser passwords (Chrome / Edge / Brave CSV)", out, ArrayList())
    }

    /** Firefox: url,username,password,httpRealm,formActionOrigin,guid,timeCreated,timeLastUsed,timePasswordChanged */
    fun firefoxCsv(rows: List<List<String>>): ImportBatch {
        val t = Table(rows)
        val out = t.body.map { r ->
            val urls = listOf(t.get(r, "url").trim()).filter { it.isNotEmpty() }
            val username = t.get(r, "username")
            val password = t.get(r, "password")
            val changed = t.get(r, "timepasswordchanged").trim().toLongOrNull()?.takeIf { it > 0 } ?: t.get(r, "timecreated").trim().toLongOrNull() ?: 0L
            ImportItem(
                VaultKinds.LOGIN,
                VaultPayload(
                    title = titleFor("", urls, username), username = username, password = password, urls = urls,
                    passwordChangedAt = if (password.isEmpty()) 0L else changed.coerceAtLeast(0L),
                ),
            )
        }
        return finish("Firefox passwords (CSV)", out, ArrayList())
    }

    /** Best guess of the columns from a header row. With no recognisable header, nothing is guessed. */
    fun guessMapping(header: List<String>): CsvMapping {
        val h = header.map { it.trim().lowercase() }
        fun find(vararg names: String): Int? = names.firstNotNullOfOrNull { n -> h.indexOf(n).takeIf { it >= 0 } }
            ?: names.firstNotNullOfOrNull { n -> h.indexOfFirst { it.contains(n) }.takeIf { it >= 0 } }
        val password = find("password", "pass", "pwd")
        val username = find("username", "user name", "login", "email", "e-mail", "user")?.takeIf { it != password }
        val mapping = CsvMapping(
            hasHeader = true,
            title = find("name", "title", "account", "site", "service")?.takeIf { it != username && it != password },
            url = find("url", "uri", "website", "web site", "link", "address"),
            username = username,
            password = password,
            notes = find("notes", "note", "comment", "comments", "extra", "description"),
            totp = find("totp", "otpauth", "otp", "2fa", "authenticator"),
            folder = find("folder", "group", "grouping", "category", "tag"),
        )
        return if (password == null && username == null) CsvMapping(hasHeader = false) else mapping
    }

    /** Reads a CSV of unknown layout using the columns the user chose. Rows with nothing in the mapped columns are skipped. */
    fun genericCsv(rows: List<List<String>>, mapping: CsvMapping): ImportBatch {
        val body = if (mapping.hasHeader) rows.drop(1) else rows
        fun cell(r: List<String>, i: Int?): String = i?.let { r.getOrNull(it) }.orEmpty()
        val out = ArrayList<ImportItem>()
        var empty = 0
        for (r in body) {
            val urls = listOf(cell(r, mapping.url).trim()).filter { it.isNotEmpty() }
            val username = cell(r, mapping.username)
            val password = cell(r, mapping.password)
            val notes = cell(r, mapping.notes)
            val name = cell(r, mapping.title)
            if (name.isBlank() && urls.isEmpty() && username.isBlank() && password.isEmpty() && notes.isBlank()) { empty++; continue }
            out += ImportItem(
                VaultKinds.LOGIN,
                VaultPayload(
                    title = titleFor(name, urls, username), username = username, password = password, urls = urls, notes = notes,
                    totp = cell(r, mapping.totp), folder = cell(r, mapping.folder).trim().take(VaultValidation.MAX_FOLDER),
                ),
            )
        }
        val notes = ArrayList<String>()
        if (empty > 0) notes += "$empty empty row(s) were skipped."
        return finish("CSV file", out, notes)
    }
}

/** Unencrypted export files. Pure: items in, text out. */
object VaultExport {
    private fun iso(millis: Long): String = Instant.ofEpochMilli(millis).toString()

    private fun folderId(name: String): String = java.util.UUID.nameUUIDFromBytes(("adone-folder:" + name.lowercase()).toByteArray(Charsets.UTF_8)).toString()

    /** Bitwarden-compatible unencrypted JSON ("encrypted": false) that Bitwarden and this app can import. */
    fun bitwardenJson(items: List<ImportItem>, now: Long): String {
        val folderNames = VaultValidation.folders(items.map { it.payload })
        val folders = JSONArray()
        folderNames.forEach { folders.put(JSONObject().put("id", folderId(it)).put("name", it)) }
        val folderByName = folderNames.associateBy { it.lowercase() }

        val out = JSONArray()
        for ((index, item) in items.withIndex()) {
            val p = item.payload
            val o = JSONObject()
            o.put("id", java.util.UUID.nameUUIDFromBytes("adone-item:$now:$index".toByteArray(Charsets.UTF_8)).toString())
            o.put("organizationId", JSONObject.NULL)
            o.put("folderId", folderByName[p.folder.trim().lowercase()]?.let { folderId(it) } ?: JSONObject.NULL)
            o.put("reprompt", 0)
            o.put("name", p.title)
            o.put("notes", if (p.notes.isEmpty()) JSONObject.NULL else p.notes)
            o.put("favorite", p.favorite)
            o.put("collectionIds", JSONObject.NULL)
            val fields = ArrayList<CustomField>()
            when (item.category) {
                VaultKinds.LOGIN -> {
                    o.put("type", 1)
                    val uris = JSONArray()
                    p.urls.forEach { uris.put(JSONObject().put("match", JSONObject.NULL).put("uri", it)) }
                    o.put(
                        "login",
                        JSONObject().put("uris", uris)
                            .put("username", if (p.username.isEmpty()) JSONObject.NULL else p.username)
                            .put("password", if (p.password.isEmpty()) JSONObject.NULL else p.password)
                            .put("totp", if (p.totp.isEmpty()) JSONObject.NULL else p.totp)
                            .put("passwordRevisionDate", if (p.passwordChangedAt > 0) iso(p.passwordChangedAt) else JSONObject.NULL),
                    )
                    if (p.history.isNotEmpty()) {
                        val h = JSONArray()
                        p.history.forEach { h.put(JSONObject().put("lastUsedDate", iso(it.replacedAt)).put("password", it.password)) }
                        o.put("passwordHistory", h)
                    }
                }
                VaultKinds.CARD -> {
                    o.put("type", 3)
                    val m = Regex("""(\d{2})/(\d{2})""").matchEntire(p.expiry.trim())
                    o.put(
                        "card",
                        JSONObject().put("cardholderName", if (p.holder.isEmpty()) JSONObject.NULL else p.holder)
                            .put("brand", p.fields.firstOrNull { it.name == "Brand" }?.value ?: JSONObject.NULL)
                            .put("number", if (p.number.isEmpty()) JSONObject.NULL else p.number.filter { !it.isWhitespace() })
                            .put("expMonth", m?.groupValues?.get(1)?.toInt()?.toString() ?: JSONObject.NULL)
                            .put("expYear", m?.groupValues?.get(2)?.let { "20$it" } ?: JSONObject.NULL)
                            .put("code", if (p.cvv.isEmpty()) JSONObject.NULL else p.cvv),
                    )
                    if (m == null && p.expiry.isNotBlank()) fields += CustomField("Expiry", p.expiry)
                }
                VaultKinds.IDENTITY -> {
                    o.put("type", 4)
                    // Bitwarden's identity has no generic "ID number": the three values travel as custom fields.
                    o.put("identity", JSONObject())
                    if (p.idNumber.isNotEmpty()) fields += CustomField("ID number", p.idNumber, hidden = true)
                    if (p.issuer.isNotEmpty()) fields += CustomField("Issuer", p.issuer)
                    if (p.expiry.isNotEmpty()) fields += CustomField("Expiry", p.expiry)
                }
                else -> {
                    o.put("type", 2)
                    o.put("secureNote", JSONObject().put("type", 0))
                }
            }
            fields += if (item.category == VaultKinds.CARD) p.fields.filter { it.name != "Brand" } else p.fields
            if (fields.isNotEmpty()) {
                val a = JSONArray()
                fields.forEach { a.put(JSONObject().put("name", it.name).put("value", it.value).put("type", if (it.hidden) 1 else 0).put("linkedId", JSONObject.NULL)) }
                o.put("fields", a)
            }
            out.put(o)
        }
        return JSONObject().put("encrypted", false).put("folders", folders).put("items", out).toString(2)
    }

    val CSV_HEADER = listOf(
        "type", "name", "url", "username", "password", "totp", "folder", "favorite", "notes",
        "cardholder", "card_number", "card_expiry", "card_cvv", "id_number", "id_issuer", "id_expiry", "custom_fields",
    )

    /**
     * Generic CSV with one row per item. Values are written exactly as stored (a password that starts with "="
     * stays that way), so open the file in a text editor or import it — a spreadsheet may treat such cells as formulas.
     */
    fun genericCsv(items: List<ImportItem>): String {
        val rows = ArrayList<List<String>>()
        rows += CSV_HEADER
        for (item in items) {
            val p = item.payload
            rows += listOf(
                item.category.lowercase(), p.title, p.urls.joinToString(" "), p.username, p.password, p.totp, p.folder,
                if (p.favorite) "1" else "", p.notes, p.holder, p.number, if (item.category == VaultKinds.CARD) p.expiry else "", p.cvv,
                p.idNumber, p.issuer, if (item.category == VaultKinds.IDENTITY) p.expiry else "",
                p.fields.joinToString("\n") { it.name + ": " + it.value },
            )
        }
        return Csv.write(rows)
    }
}
