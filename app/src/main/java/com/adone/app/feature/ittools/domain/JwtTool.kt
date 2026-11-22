package com.adone.app.feature.ittools.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class JwtParts(
    val header: JNode.Obj,
    val payload: JNode.Obj?,
    /** The payload as text when it is not a JSON object (allowed for JWS, unusual for JWT). */
    val payloadText: String,
    val signature: ByteArray,
    /** "header.payload" exactly as received: the bytes the signature covers. */
    val signingInput: String,
    val alg: String,
)

data class ClaimRow(val name: String, val value: String, val meaning: String)

/** Decoding and verification happen on this phone only; a token is never sent anywhere. */
object JwtTool {
    const val MAX_CHARS = 64 * 1024

    sealed class Decoded {
        class Ok(val parts: JwtParts) : Decoded()
        class Error(val message: String) : Decoded()
    }

    fun decode(input: String): Decoded {
        var token = input.trim()
        if (token.startsWith("Bearer ", ignoreCase = true)) token = token.substring(7).trim()
        if (token.isEmpty()) return Decoded.Error("Paste a token to decode.")
        if (token.length > MAX_CHARS) return Decoded.Error("This is too long to be a token.")
        val seg = token.split('.')
        if (seg.size == 5) return Decoded.Error("This is an encrypted token (JWE, five parts). Its content cannot be read without the decryption key.")
        if (seg.size != 3) return Decoded.Error("A signed token has three parts separated by dots; this has ${seg.size}.")
        val headerText = Codecs.base64Decode(seg[0])?.let(Codecs::utf8OrNull) ?: return Decoded.Error("The header is not valid Base64URL text.")
        val header = try { JsonTool.parse(headerText) as? JNode.Obj } catch (e: JsonError) { null } ?: return Decoded.Error("The header is not a JSON object.")
        val payloadBytes = (if (seg[1].isEmpty()) ByteArray(0) else Codecs.base64Decode(seg[1])) ?: return Decoded.Error("The payload is not valid Base64URL.")
        val payloadText = Codecs.utf8OrNull(payloadBytes) ?: return Decoded.Error("The payload is not text (${payloadBytes.size} bytes of binary data).")
        val payload = try { JsonTool.parse(payloadText) as? JNode.Obj } catch (e: JsonError) { null }
        val signature = (if (seg[2].isEmpty()) ByteArray(0) else Codecs.base64Decode(seg[2])) ?: return Decoded.Error("The signature is not valid Base64URL.")
        val alg = (header.get("alg") as? JNode.Str)?.value ?: ""
        return Decoded.Ok(JwtParts(header, payload, payloadText, signature, seg[0] + "." + seg[1], alg))
    }

    private val CLAIMS = mapOf(
        "iss" to "Issuer: who created and signed the token",
        "sub" to "Subject: who or what the token is about",
        "aud" to "Audience: who the token is meant for",
        "exp" to "Expires: must be rejected after this time",
        "nbf" to "Not before: must be rejected before this time",
        "iat" to "Issued at",
        "jti" to "Token id: unique, lets a server refuse replays",
        "scope" to "Permissions granted", "scp" to "Permissions granted", "roles" to "Roles", "groups" to "Groups",
        "azp" to "Authorised party: the client the token was issued to", "nonce" to "Value tying the token to one sign-in request",
        "auth_time" to "When the user actually signed in", "name" to "Full name", "email" to "Email address",
        "email_verified" to "Whether the email address was confirmed", "preferred_username" to "User name", "tid" to "Tenant id",
        "oid" to "Object id of the user in the directory", "sid" to "Session id", "client_id" to "Client the token was issued to",
        "typ" to "Token type", "acr" to "Authentication context class", "amr" to "How the user signed in",
    )
    private val TIME_CLAIMS = setOf("exp", "nbf", "iat", "auth_time")

    private fun plural(n: Long, unit: String) = "$n $unit"

    /** "45 s", "12 min", "3 h", "2 d": the largest whole unit, rounded down. */
    fun span(seconds: Long): String {
        val s = kotlin.math.abs(seconds)
        return when {
            s < 60 -> plural(s, "s")
            s < 3600 -> plural(s / 60, "min")
            s < 86_400 -> plural(s / 3600, "h")
            else -> plural(s / 86_400, "d")
        }
    }

    /** "expired 3 h ago", "valid for 2 d", "not valid for another 5 min", "issued 10 min ago". */
    fun relative(claim: String, at: Long, now: Long): String = when (claim) {
        "exp" -> if (now >= at) "expired ${span(now - at)} ago" else "valid for ${span(at - now)}"
        "nbf" -> if (now < at) "not valid for another ${span(at - now)}" else "valid since ${span(now - at)} ago"
        else -> if (at > now) "in ${span(at - now)} (in the future)" else "${span(now - at)} ago"
    }

    private val LOCAL = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss z")

    /** Epoch seconds of a numeric claim. Accepts fractions ("1516239022.5"); null when it is not a sane time. */
    fun epochOf(node: JNode?): Long? {
        val text = (node as? JNode.Num)?.text ?: return null
        val d = text.toDoubleOrNull() ?: return null
        return if (d.isNaN() || d < -62_000_000_000.0 || d > 253_000_000_000.0) null else d.toLong()
    }

    fun claims(parts: JwtParts, nowSeconds: Long, zone: ZoneId): List<ClaimRow> {
        val payload = parts.payload ?: return emptyList()
        return payload.entries.map { (key, node) ->
            val at = if (key in TIME_CLAIMS) epochOf(node) else null
            val value = when {
                at != null -> LOCAL.format(Instant.ofEpochSecond(at).atZone(zone)) + " · " + relative(key, at, nowSeconds)
                node is JNode.Str -> node.value
                else -> JsonTool.minify(node)
            }
            ClaimRow(key, if (value.length > 400) value.take(400) + "…" else value, CLAIMS[key] ?: "")
        }
    }

    /** Plain-language notes about how far this token can be trusted as it stands. */
    fun warnings(parts: JwtParts, nowSeconds: Long): List<String> {
        val out = ArrayList<String>()
        val alg = parts.alg
        when {
            alg.isEmpty() -> out += "The header names no algorithm (alg). A server must reject this token."
            alg.equals("none", ignoreCase = true) -> out += "alg is \"none\": the token is NOT signed. Anyone can write one like it; a server that accepts it has a serious flaw."
            alg.startsWith("HS") -> out += "$alg is a shared-secret signature: everyone who can check the token can also forge one. If the server normally uses RS256/ES256, make sure it cannot be tricked into checking an HS token with its public key as the secret."
        }
        if (parts.signature.isEmpty() && !alg.equals("none", ignoreCase = true)) out += "The signature part is empty."
        if (parts.payload == null) out += "The payload is not a JSON object, so it carries no standard claims."
        parts.payload?.let { p ->
            val expNode = p.get("exp")
            val expRaw = (expNode as? JNode.Num)?.text?.toDoubleOrNull()
            val nbf = epochOf(p.get("nbf"))
            when {
                expNode == null -> out += "No exp claim: the token never expires on its own."
                expRaw == null || expRaw.isNaN() -> out += "exp is not a number of seconds; servers will treat it as invalid."
                // Seconds reach 100 000 000 000 in the year 5138; a larger value was written in milliseconds.
                expRaw > 1e11 -> out += "exp looks like milliseconds; the standard is seconds."
                nowSeconds >= expRaw.toLong() -> out += "The token has expired."
            }
            if (nbf != null && nowSeconds < nbf) out += "The token is not valid yet (nbf is in the future)."
        }
        for (key in listOf("jku", "x5u", "jwk")) if (parts.header.get(key) != null) {
            out += "The header carries \"$key\": the token points at its own verification key. A server must only trust keys it already knows."
        }
        if (parts.header.get("kid") != null && parts.header.get("kid") !is JNode.Str) out += "kid is not a string."
        out += "Decoding is not verifying: anyone can read and edit a token. Only a valid signature proves who issued it."
        return out
    }

    private fun hashName(alg: String): String? = when (alg.takeLast(3)) { "256" -> "SHA256"; "384" -> "SHA384"; "512" -> "SHA512"; else -> null }

    /** True/false for HS256, HS384 and HS512; null when the token uses another algorithm. Compared in constant time. */
    fun verifyHmac(parts: JwtParts, secret: ByteArray): Boolean? {
        if (!parts.alg.startsWith("HS")) return null
        val name = "Hmac" + (hashName(parts.alg) ?: return null)
        val mac = Mac.getInstance(name)
        mac.init(SecretKeySpec(if (secret.isEmpty()) ByteArray(1) else secret, name))
        return MessageDigest.isEqual(mac.doFinal(parts.signingInput.toByteArray(Charsets.US_ASCII)), parts.signature)
    }

    sealed class KeyCheck {
        class Result(val valid: Boolean, val keyInfo: String) : KeyCheck()
        class Problem(val message: String) : KeyCheck()
    }

    private fun derLength(n: Int): ByteArray = when {
        n < 128 -> byteArrayOf(n.toByte())
        n < 256 -> byteArrayOf(0x81.toByte(), n.toByte())
        else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }

    private fun der(tag: Int, content: ByteArray): ByteArray = ByteArrayOutputStream().apply { write(tag); write(derLength(content.size)); write(content) }.toByteArray()

    /** Reads "BEGIN PUBLIC KEY" (RSA or EC), "BEGIN RSA PUBLIC KEY" and "BEGIN CERTIFICATE". Null when none can be read. */
    fun parsePublicKey(pem: String): PublicKey? {
        val m = Regex("-----BEGIN ([A-Z ]+)-----([A-Za-z0-9+/=\\s]+)-----END \\1-----").find(pem.take(20_000)) ?: return null
        val body = Codecs.base64Decode(m.groupValues[2]) ?: return null
        return try {
            when (m.groupValues[1]) {
                "CERTIFICATE" -> CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(body)).publicKey
                "RSA PUBLIC KEY" -> {
                    // PKCS#1 holds only the two numbers; wrap it in the SubjectPublicKeyInfo that KeyFactory reads.
                    val algId = der(0x30, der(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01)) + byteArrayOf(0x05, 0x00))
                    val spki = der(0x30, algId + der(0x03, byteArrayOf(0) + body))
                    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(spki))
                }
                "PUBLIC KEY" -> try {
                    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(body))
                } catch (e: Exception) {
                    KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(body))
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** JWT stores an ECDSA signature as R || S; java.security wants the two integers in a DER sequence. */
    fun ecRawToDer(raw: ByteArray): ByteArray? {
        if (raw.isEmpty() || raw.size % 2 != 0) return null
        val half = raw.size / 2
        val r = BigInteger(1, raw.copyOfRange(0, half)).toByteArray()
        val s = BigInteger(1, raw.copyOfRange(half, raw.size)).toByteArray()
        return der(0x30, der(0x02, r) + der(0x02, s))
    }

    /** RS256/384/512, PS256/384/512 and ES256/384/512 against a pasted public key or certificate. */
    fun verifyPublicKey(parts: JwtParts, pem: String): KeyCheck {
        val alg = parts.alg
        val hash = hashName(alg) ?: return KeyCheck.Problem("\"$alg\" is not an algorithm that is checked with a public key.")
        val family = alg.take(2)
        if (family !in setOf("RS", "PS", "ES")) return KeyCheck.Problem("\"$alg\" is not checked with a public key. Use the shared secret instead.")
        val key = parsePublicKey(pem) ?: return KeyCheck.Problem("That is not a public key this phone can read. Paste a PEM block that starts with -----BEGIN PUBLIC KEY----- or -----BEGIN CERTIFICATE-----. Never paste a private key.")
        val data = parts.signingInput.toByteArray(Charsets.US_ASCII)
        return try {
            when {
                family == "ES" && key is ECPublicKey -> {
                    val sig = ecRawToDer(parts.signature) ?: return KeyCheck.Result(false, "EC key")
                    val ok = Signature.getInstance("${hash}withECDSA").run { initVerify(key); update(data); verify(sig) }
                    KeyCheck.Result(ok, "EC key, ${key.params.order.bitLength()} bits")
                }
                family == "RS" && key is RSAPublicKey -> {
                    val ok = Signature.getInstance("${hash}withRSA").run { initVerify(key); update(data); verify(parts.signature) }
                    KeyCheck.Result(ok, "RSA key, ${key.modulus.bitLength()} bits")
                }
                family == "PS" && key is RSAPublicKey -> {
                    val md = "SHA-" + hash.removePrefix("SHA")
                    val ok = Signature.getInstance("RSASSA-PSS").run {
                        setParameter(PSSParameterSpec(md, "MGF1", MGF1ParameterSpec(md), hash.removePrefix("SHA").toInt() / 8, 1))
                        initVerify(key); update(data); verify(parts.signature)
                    }
                    KeyCheck.Result(ok, "RSA key, ${key.modulus.bitLength()} bits")
                }
                else -> KeyCheck.Problem("The token says $alg, but the key is ${if (key is RSAPublicKey) "an RSA" else "an EC"} key. They do not belong together.")
            }
        } catch (e: java.security.SignatureException) {
            KeyCheck.Result(false, "signature could not be read") // a malformed signature is simply not valid
        } catch (e: java.security.GeneralSecurityException) {
            KeyCheck.Problem("This phone cannot check $alg signatures.")
        }
    }
}
