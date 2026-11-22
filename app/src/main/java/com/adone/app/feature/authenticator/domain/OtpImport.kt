package com.adone.app.feature.authenticator.domain

import com.adone.app.core.util.JsonGuard
import com.adone.app.core.util.userMessage
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** An account about to be imported. [duplicate] entries are shown but skipped. */
class ImportCandidate(val account: OtpAccount, val duplicate: Boolean)

/** What was read from a file or a QR code. [skipped] lines are "where: reason" and never contain a secret. */
class OtpImportBatch(val source: String, val accounts: List<OtpAccount>, val skipped: List<String>)

sealed class OtpFileParse {
    class Parsed(val batch: OtpImportBatch) : OtpFileParse()

    /** An encrypted backup of another app: cannot be read here. */
    class Encrypted(val app: String) : OtpFileParse()

    class Unrecognised(val message: String) : OtpFileParse()
}

/** Importers for what other authenticator apps export. Pure text in, accounts out. */
object OtpImport {
    const val ENCRYPTED_HELP =
        "This backup is encrypted, and AD ONE cannot open encrypted backups of other apps. " +
            "Export it unencrypted from the other app, import it here, then delete the file."

    /** Detects the format of a text file and reads it. */
    fun parseFile(text: String): OtpFileParse = try {
        val parsed = parseFileUnguarded(text)
        // Every account costs a Keystore operation and a row in the list: a file beyond this is not an authenticator backup.
        if (parsed is OtpFileParse.Parsed && parsed.batch.accounts.size > MAX_ACCOUNTS) {
            OtpFileParse.Unrecognised("This file has more than $MAX_ACCOUNTS accounts, which is more than AD ONE can import at once. Split it into smaller files.")
        } else {
            parsed
        }
    } catch (e: Throwable) {
        // A hostile file must fail the import, not the app (P2SEC-04): StackOverflowError and OutOfMemoryError are Errors.
        OtpFileParse.Unrecognised(e.userMessage("The file could not be read. It may be damaged."))
    }

    const val MAX_ACCOUNTS = 2_000

    private fun parseFileUnguarded(text: String): OtpFileParse {
        val t = text.removePrefix("﻿").trim()
        if (t.isEmpty()) return OtpFileParse.Unrecognised("The file is empty.")
        if (t.startsWith("{")) {
            // org.json recurses once per bracket: refuse absurd nesting before it can overflow the stack.
            if (JsonGuard.tooDeep(t)) return OtpFileParse.Unrecognised("This JSON file is nested too deeply to be an authenticator backup. It may be damaged.")
            val o = try {
                JSONObject(t)
            } catch (e: JSONException) {
                return OtpFileParse.Unrecognised("The file looks like JSON but could not be read. It may be damaged.")
            }
            return parseJson(o)
        }
        if (t.startsWith("[")) {
            return OtpFileParse.Unrecognised("This JSON format is not supported. Export as a text file with one otpauth:// link per line instead.")
        }
        val batch = parseUriLines(t)
        if (batch.accounts.isEmpty() && batch.skipped.all { it.endsWith(NOT_A_LINK) }) {
            return OtpFileParse.Unrecognised(
                "No otpauth:// links were found in this file. Supported: a text file with one otpauth:// link per line, " +
                    "Aegis plain JSON and 2FAS JSON backups. If the file is an encrypted backup, export it unencrypted from the other app first."
            )
        }
        return OtpFileParse.Parsed(batch)
    }

    private const val NOT_A_LINK = "not an otpauth:// link"

    /** One `otpauth://` link per line (Ente Auth, Aegis "plain text", and others). Blank lines and # comments are ignored. */
    fun parseUriLines(text: String): OtpImportBatch {
        val accounts = ArrayList<OtpAccount>()
        val skipped = ArrayList<String>()
        var lineNo = 0
        for (raw in text.removePrefix("﻿").lineSequence()) {
            lineNo++
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (GoogleMigration.isMigrationUri(line)) {
                when (val m = GoogleMigration.parse(line)) {
                    is MigrationParse.Ok -> { accounts += m.batch.accounts; skipped += m.batch.skipped }
                    is MigrationParse.Invalid -> skipped += "Line $lineNo: ${m.message}"
                }
                continue
            }
            if (!OtpAuthUri.isOtpAuth(line)) { skipped += "Line $lineNo: $NOT_A_LINK"; continue }
            when (val p = OtpAuthUri.parse(line)) {
                is OtpParse.Ok -> accounts += p.account
                is OtpParse.Unsupported -> skipped += "Line $lineNo: ${p.message}"
                is OtpParse.Invalid -> skipped += "Line $lineNo: ${p.message}"
            }
        }
        return OtpImportBatch("Text file", accounts, skipped)
    }

    private fun parseJson(o: JSONObject): OtpFileParse = when {
        // Ente Auth encrypted export.
        o.has("encryptedData") || o.has("kdfParams") -> OtpFileParse.Encrypted("Ente Auth")
        // 2FAS: an encrypted backup carries "servicesEncrypted" instead of "services".
        !o.optString("servicesEncrypted", "").isNullOrEmpty() && !o.isNull("servicesEncrypted") -> OtpFileParse.Encrypted("2FAS")
        o.has("services") && o.opt("services") is JSONArray -> OtpFileParse.Parsed(parse2fas(o.getJSONArray("services")))
        // Aegis: in an encrypted vault "db" is a Base64 string and the header has key slots.
        o.has("db") && o.has("header") -> when (val db = o.opt("db")) {
            is JSONObject -> OtpFileParse.Parsed(parseAegis(db.optJSONArray("entries") ?: JSONArray()))
            is String -> OtpFileParse.Encrypted("Aegis")
            else -> OtpFileParse.Unrecognised("This Aegis backup could not be read.")
        }
        o.optBoolean("encrypted", false) -> OtpFileParse.Encrypted("another app")
        else -> OtpFileParse.Unrecognised("This JSON file is not an Aegis or 2FAS backup. Export as a text file with one otpauth:// link per line instead.")
    }

    private fun str(o: JSONObject?, key: String): String = if (o == null || !o.has(key) || o.isNull(key)) "" else o.optString(key, "").trim()

    private fun named(issuer: String, account: String, index: Int): String =
        listOf(issuer, account).filter { it.isNotEmpty() }.joinToString(" – ").ifEmpty { "Entry ${index + 1}" }

    /** Shared tail of the JSON importers: checks every parameter instead of guessing. */
    private fun accept(
        issuer: String, account: String, secret: String, algorithm: String, digits: Int, period: Int,
        index: Int, accounts: MutableList<OtpAccount>, skipped: MutableList<String>,
    ) {
        val name = named(issuer, account, index)
        val algo = if (algorithm.isEmpty()) OtpAlgorithm.SHA1 else OtpAlgorithm.normalize(algorithm)
        when {
            secret.isEmpty() -> skipped += "$name: no secret key"
            Base32.problem(secret) != null -> skipped += "$name: the secret key is not valid Base32"
            algo == null -> skipped += "$name: unsupported algorithm"
            digits !in Totp.MIN_DIGITS..Totp.MAX_DIGITS -> skipped += "$name: codes with $digits digits are not supported"
            period !in Totp.MIN_PERIOD..Totp.MAX_PERIOD -> skipped += "$name: a period of $period seconds is not supported"
            else -> accounts += OtpAccount(
                issuer.take(OtpValidation.MAX_NAME), account.take(OtpValidation.MAX_NAME), Base32.clean(secret), algo, digits, period,
            )
        }
    }

    /** Aegis plain export: `db.entries[]` with `type`, `name`, `issuer` and `info {secret, algo, digits, period}`. */
    fun parseAegis(entries: JSONArray): OtpImportBatch {
        val accounts = ArrayList<OtpAccount>()
        val skipped = ArrayList<String>()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val issuer = str(e, "issuer")
            val account = str(e, "name")
            val info = e.optJSONObject("info")
            val name = named(issuer, account, i)
            when (val type = str(e, "type").lowercase()) {
                "totp" -> accept(
                    issuer, account, str(info, "secret"), str(info, "algo"),
                    info?.optInt("digits", Totp.DEFAULT_DIGITS) ?: Totp.DEFAULT_DIGITS,
                    info?.optInt("period", Totp.DEFAULT_PERIOD) ?: Totp.DEFAULT_PERIOD,
                    i, accounts, skipped,
                )
                "hotp" -> skipped += "$name: ${OtpAuthUri.HOTP_MESSAGE.lowercase()}"
                "steam" -> skipped += "$name: ${OtpAuthUri.STEAM_MESSAGE}"
                else -> skipped += "$name: account type \"${type.take(12)}\" is not supported"
            }
        }
        return OtpImportBatch("Aegis backup", accounts, skipped)
    }

    /** 2FAS backup: `services[]` with `name`, `secret` and `otp {account, issuer, digits, period, algorithm, tokenType}`. */
    fun parse2fas(services: JSONArray): OtpImportBatch {
        val accounts = ArrayList<OtpAccount>()
        val skipped = ArrayList<String>()
        for (i in 0 until services.length()) {
            val s = services.optJSONObject(i) ?: continue
            val otp = s.optJSONObject("otp")
            val issuer = str(otp, "issuer").ifEmpty { str(s, "name") }
            val account = str(otp, "account").ifEmpty { str(otp, "label") }
            val name = named(issuer, account, i)
            when (val type = str(otp, "tokenType").uppercase().ifEmpty { "TOTP" }) {
                "TOTP" -> accept(
                    issuer, account, str(s, "secret"), str(otp, "algorithm"),
                    otp?.optInt("digits", Totp.DEFAULT_DIGITS) ?: Totp.DEFAULT_DIGITS,
                    otp?.optInt("period", Totp.DEFAULT_PERIOD) ?: Totp.DEFAULT_PERIOD,
                    i, accounts, skipped,
                )
                "HOTP" -> skipped += "$name: ${OtpAuthUri.HOTP_MESSAGE.lowercase()}"
                "STEAM" -> skipped += "$name: ${OtpAuthUri.STEAM_MESSAGE}"
                else -> skipped += "$name: account type \"${type.take(12)}\" is not supported"
            }
        }
        return OtpImportBatch("2FAS backup", accounts, skipped)
    }

    /** Reads the text of one scanned QR code (a single account or a Google Authenticator export). */
    fun parseQr(text: String): QrParse = try {
        parseQrUnguarded(text)
    } catch (e: Throwable) {
        // QR content is whatever someone printed: any failure reading it is "not a setup code", never a crash.
        QrParse.Problem(e.userMessage("This QR code could not be read as a two-factor setup code"))
    }

    private fun parseQrUnguarded(text: String): QrParse = when {
        GoogleMigration.isMigrationUri(text) -> when (val m = GoogleMigration.parse(text)) {
            is MigrationParse.Ok -> QrParse.Migration(m.batch)
            is MigrationParse.Invalid -> QrParse.Problem(m.message)
        }
        OtpAuthUri.isOtpAuth(text) -> when (val p = OtpAuthUri.parse(text)) {
            is OtpParse.Ok -> QrParse.Single(p.account)
            is OtpParse.Unsupported -> QrParse.Problem(p.message)
            is OtpParse.Invalid -> QrParse.Problem(p.message)
        }
        else -> QrParse.Problem("This QR code is not a two-factor setup code")
    }

    private fun key(a: OtpAccount): String =
        listOf(Base32.clean(a.secret), a.issuer.trim().lowercase(), a.account.trim().lowercase(), a.algorithm, a.digits, a.period).joinToString("\u0000")

    /** Marks entries that already exist (same secret, names and parameters) or repeat earlier in [incoming]. */
    fun markDuplicates(existing: List<OtpAccount>, incoming: List<OtpAccount>): List<ImportCandidate> {
        val seen = existing.mapTo(HashSet()) { key(it) }
        return incoming.map { a -> ImportCandidate(a, duplicate = !seen.add(key(a))) }
    }

    /** The plain-text export: one link per line. */
    fun exportLines(accounts: List<OtpAccount>): String = accounts.joinToString("") { OtpAuthUri.build(it) + "\n" }
}

sealed class QrParse {
    class Single(val account: OtpAccount) : QrParse()
    class Migration(val batch: MigrationBatch) : QrParse()
    class Problem(val message: String) : QrParse()
}
