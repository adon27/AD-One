package com.adone.app.feature.authenticator.domain

import java.util.Base64

/** Minimal protobuf wire-format reader: just enough for Google Authenticator's MigrationPayload. */
internal class ProtoReader(private val data: ByteArray, private var pos: Int = 0, private val end: Int = data.size) {
    class Malformed : Exception("Malformed data")

    val hasMore: Boolean get() = pos < end

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= end || shift > 63) throw Malformed()
            val b = data[pos++].toInt()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }

    /** A length-delimited field (wire type 2). */
    fun bytes(): ByteArray {
        val len = varint()
        if (len < 0 || len > end - pos) throw Malformed()
        return data.copyOfRange(pos, pos + len.toInt()).also { pos += len.toInt() }
    }

    fun skip(wireType: Int) {
        when (wireType) {
            0 -> varint()
            1 -> advance(8)
            2 -> { val len = varint(); if (len < 0 || len > end - pos) throw Malformed(); advance(len.toInt()) }
            5 -> advance(4)
            else -> throw Malformed() // groups (3, 4) are not used by this format
        }
    }

    private fun advance(n: Int) {
        if (n > end - pos) throw Malformed()
        pos += n
    }
}

/** One scanned export QR code. A large export is split over [batchSize] codes; [batchIndex] is zero-based. */
class MigrationBatch(
    val accounts: List<OtpAccount>,
    /** Entries that were left out, as "name: reason". Never contains a secret. */
    val skipped: List<String>,
    val batchSize: Int,
    val batchIndex: Int,
    val batchId: Int,
)

sealed class MigrationParse {
    class Ok(val batch: MigrationBatch) : MigrationParse()
    class Invalid(val message: String) : MigrationParse()
}

/**
 * Google Authenticator "Transfer accounts" QR: `otpauth-migration://offline?data=<base64 protobuf>`.
 *
 * ```
 * message MigrationPayload {
 *   repeated OtpParameters otp_parameters = 1;
 *   int32 version = 2; int32 batch_size = 3; int32 batch_index = 4; int32 batch_id = 5;
 * }
 * message OtpParameters {
 *   bytes secret = 1; string name = 2; string issuer = 3;
 *   Algorithm algorithm = 4;  // 0 unspecified, 1 SHA1, 2 SHA256, 3 SHA512, 4 MD5
 *   DigitCount digits = 5;    // 0 unspecified, 1 six, 2 eight
 *   OtpType type = 6;         // 0 unspecified, 1 HOTP, 2 TOTP
 *   int64 counter = 7;
 * }
 * ```
 * The format has no period field: Google Authenticator always uses 30 seconds.
 */
object GoogleMigration {
    private const val PREFIX = "otpauth-migration://"

    fun isMigrationUri(text: String): Boolean = text.trim().startsWith(PREFIX, ignoreCase = true)

    fun parse(text: String): MigrationParse {
        val t = text.trim()
        if (!isMigrationUri(t)) return MigrationParse.Invalid("Not a Google Authenticator export code")
        val query = t.substringAfter('?', "").substringBefore('#')
        val rawData = query.split('&').firstOrNull { it.startsWith("data=", ignoreCase = true) }?.substring(5)
            ?: return MigrationParse.Invalid("The export code has no data")
        // '+' is a Base64 character here, not a space.
        val decoded = OtpAuthUri.percentDecode(rawData, plusIsSpace = false) ?: return MigrationParse.Invalid("The export code is damaged")
        val bytes = decodeBase64(decoded) ?: return MigrationParse.Invalid("The export code is damaged")
        return try {
            MigrationParse.Ok(readPayload(bytes))
        } catch (e: ProtoReader.Malformed) {
            MigrationParse.Invalid("The export code is damaged or incomplete")
        }
    }

    private fun decodeBase64(text: String): ByteArray? {
        val s = text.filter { !it.isWhitespace() }.replace('-', '+').replace('_', '/').trimEnd('=')
        if (s.isEmpty() || s.length % 4 == 1) return null
        return try {
            Base64.getDecoder().decode(s + "=".repeat((4 - s.length % 4) % 4))
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun readPayload(bytes: ByteArray): MigrationBatch {
        val accounts = ArrayList<OtpAccount>()
        val skipped = ArrayList<String>()
        var batchSize = 1
        var batchIndex = 0
        var batchId = 0
        val r = ProtoReader(bytes)
        while (r.hasMore) {
            val tag = r.varint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7).toInt()
            when {
                field == 1 && wire == 2 -> readParameters(r.bytes(), accounts, skipped)
                field == 3 && wire == 0 -> batchSize = r.varint().toInt()
                field == 4 && wire == 0 -> batchIndex = r.varint().toInt()
                field == 5 && wire == 0 -> batchId = r.varint().toInt()
                else -> r.skip(wire)
            }
        }
        if (batchSize < 1) batchSize = 1
        if (batchIndex < 0 || batchIndex >= batchSize) batchIndex = 0
        return MigrationBatch(accounts, skipped, batchSize, batchIndex, batchId)
    }

    private fun readParameters(bytes: ByteArray, accounts: MutableList<OtpAccount>, skipped: MutableList<String>) {
        var secret = ByteArray(0)
        var name = ""
        var issuer = ""
        var algorithm = 0
        var digits = 0
        var type = 0
        val r = ProtoReader(bytes)
        while (r.hasMore) {
            val tag = r.varint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7).toInt()
            when {
                field == 1 && wire == 2 -> secret = r.bytes()
                field == 2 && wire == 2 -> name = String(r.bytes(), Charsets.UTF_8)
                field == 3 && wire == 2 -> issuer = String(r.bytes(), Charsets.UTF_8)
                field == 4 && wire == 0 -> algorithm = r.varint().toInt()
                field == 5 && wire == 0 -> digits = r.varint().toInt()
                field == 6 && wire == 0 -> type = r.varint().toInt()
                else -> r.skip(wire)
            }
        }
        issuer = issuer.trim()
        name = name.trim()
        // The name is often "Issuer:account"; keep only the account part.
        var account = name
        val colon = name.indexOf(':')
        if (colon >= 0) {
            val prefix = name.substring(0, colon).trim()
            if (issuer.isEmpty()) { issuer = prefix; account = name.substring(colon + 1).trim() }
            else if (prefix.equals(issuer, ignoreCase = true)) account = name.substring(colon + 1).trim()
        }
        val shown = listOf(issuer, account).filter { it.isNotEmpty() }.joinToString(" – ").ifEmpty { "Unnamed account" }

        val algorithmName = when (algorithm) {
            0, 1 -> OtpAlgorithm.SHA1
            2 -> OtpAlgorithm.SHA256
            3 -> OtpAlgorithm.SHA512
            else -> null
        }
        val digitCount = when (digits) {
            0, 1 -> 6
            2 -> 8
            else -> null
        }
        when {
            type == 1 -> skipped += "$shown: counter-based (HOTP) accounts are not supported"
            type != 2 -> skipped += "$shown: unknown account type"
            secret.isEmpty() -> skipped += "$shown: no secret key"
            algorithmName == null -> skipped += "$shown: unsupported algorithm"
            digitCount == null -> skipped += "$shown: unsupported number of digits"
            else -> accounts += OtpAccount(
                issuer = issuer.take(OtpValidation.MAX_NAME), account = account.take(OtpValidation.MAX_NAME),
                secret = Base32.encode(secret), algorithm = algorithmName, digits = digitCount, period = Totp.DEFAULT_PERIOD,
            )
        }
    }
}
