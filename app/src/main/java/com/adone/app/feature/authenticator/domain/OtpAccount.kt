package com.adone.app.feature.authenticator.domain

import org.json.JSONException
import org.json.JSONObject

/**
 * One time-based account. [secret] is canonical Base32 (upper case, no spaces or padding).
 * Everything here is stored only inside the encrypted row payload.
 */
data class OtpAccount(
    val issuer: String = "",
    val account: String = "",
    val secret: String = "",
    val algorithm: String = OtpAlgorithm.SHA1,
    val digits: Int = Totp.DEFAULT_DIGITS,
    val period: Int = Totp.DEFAULT_PERIOD,
) {
    /** Never expose the secret through string conversion (logs, crash reports, debuggers). */
    override fun toString(): String = "OtpAccount(redacted)"

    /** What the list shows as the main line. */
    val displayName: String get() = issuer.ifEmpty { account }
}

/** JSON ↔ [OtpAccount]. Tolerant: missing, null and unknown keys are accepted; out-of-range values fall back to the defaults. */
object OtpAccountCodec {
    private const val VERSION = 1

    fun encode(a: OtpAccount): String = JSONObject()
        .put("v", VERSION)
        .put("issuer", a.issuer)
        .put("account", a.account)
        .put("secret", a.secret)
        .put("algorithm", a.algorithm)
        .put("digits", a.digits)
        .put("period", a.period)
        .toString()

    /** Null when [json] is not an object or holds no usable secret (a code could not be generated). */
    fun decodeOrNull(json: String): OtpAccount? {
        val o = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return null
        }
        fun s(key: String): String = if (!o.has(key) || o.isNull(key)) "" else o.optString(key, "")
        val secret = Base32.clean(s("secret"))
        if (Base32.problem(secret) != null) return null
        return OtpAccount(
            issuer = s("issuer"),
            account = s("account"),
            secret = secret,
            algorithm = OtpAlgorithm.normalize(s("algorithm")) ?: OtpAlgorithm.SHA1,
            digits = o.optInt("digits", Totp.DEFAULT_DIGITS).takeIf { it in Totp.MIN_DIGITS..Totp.MAX_DIGITS } ?: Totp.DEFAULT_DIGITS,
            period = o.optInt("period", Totp.DEFAULT_PERIOD).takeIf { it in Totp.MIN_PERIOD..Totp.MAX_PERIOD } ?: Totp.DEFAULT_PERIOD,
        )
    }
}

/** Field-level validation errors of the account form; all null means valid. */
data class OtpFormErrors(
    val issuer: String? = null,
    val account: String? = null,
    val secret: String? = null,
    val algorithm: String? = null,
    val digits: String? = null,
    val period: String? = null,
) {
    val ok get() = listOf(issuer, account, secret, algorithm, digits, period).all { it == null }
}

object OtpValidation {
    const val MAX_NAME = 80
    const val MAX_SECRET = 256

    /** Trims the names and canonicalises the secret. */
    fun normalize(a: OtpAccount): OtpAccount = a.copy(issuer = a.issuer.trim(), account = a.account.trim(), secret = Base32.clean(a.secret))

    /** [period] is the raw text of the period field so that "abc" or "" can be reported. */
    fun validate(raw: OtpAccount, periodText: String = raw.period.toString()): OtpFormErrors {
        val a = normalize(raw)
        val nameMissing = a.issuer.isEmpty() && a.account.isEmpty()
        val period = periodText.trim().toIntOrNull()
        return OtpFormErrors(
            issuer = when {
                nameMissing -> "Enter the service (issuer) or an account name"
                a.issuer.length > MAX_NAME -> "Issuer must be at most $MAX_NAME characters"
                else -> null
            },
            account = if (a.account.length > MAX_NAME) "Account must be at most $MAX_NAME characters" else null,
            secret = if (raw.secret.length > MAX_SECRET) "The secret key is too long" else Base32.problem(a.secret),
            algorithm = if (a.algorithm !in OtpAlgorithm.all) "Choose SHA1, SHA256 or SHA512" else null,
            digits = if (a.digits !in Totp.MIN_DIGITS..Totp.MAX_DIGITS) "Digits must be 6, 7 or 8" else null,
            period = if (period == null || period !in Totp.MIN_PERIOD..Totp.MAX_PERIOD) "Period must be ${Totp.MIN_PERIOD} to ${Totp.MAX_PERIOD} seconds" else null,
        )
    }

    /** In-memory search over issuer and account name (case-insensitive substring). */
    fun <T> filter(items: List<T>, query: String, accountOf: (T) -> OtpAccount): List<T> {
        val q = query.trim()
        if (q.isEmpty()) return items
        return items.filter { accountOf(it).issuer.contains(q, ignoreCase = true) || accountOf(it).account.contains(q, ignoreCase = true) }
    }

    /** Moves the item at [index] by [delta] places (clamped). Returns the same list when nothing changes. */
    fun <T> move(items: List<T>, index: Int, delta: Int): List<T> {
        if (index !in items.indices) return items
        val target = (index + delta).coerceIn(0, items.size - 1)
        if (target == index) return items
        return items.toMutableList().apply { add(target, removeAt(index)) }
    }
}
