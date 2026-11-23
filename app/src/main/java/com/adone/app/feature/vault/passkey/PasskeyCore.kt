package com.adone.app.feature.vault.passkey

import com.adone.app.feature.vault.autofill.WebDomains
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec

/*
 * Passkeys (WebAuthn / FIDO2 discoverable credentials) kept in the vault. Everything in this file is pure:
 * no Android classes, so it is unit-tested on the JVM against the layouts the WebAuthn specification fixes.
 */

/** base64url without padding, the only binary encoding WebAuthn JSON uses. */
object B64Url {
    private const val MAX_CHARS = 16 * 1024
    private val encoder = java.util.Base64.getUrlEncoder().withoutPadding()
    private val decoder = java.util.Base64.getUrlDecoder()

    fun encode(bytes: ByteArray): String = encoder.encodeToString(bytes)

    /** Null when [text] is not base64. Padding and the standard alphabet (+ /) are tolerated, as some sites send them. */
    fun decodeOrNull(text: String): ByteArray? {
        if (text.length > MAX_CHARS) return null
        val s = text.trimEnd('=').replace('+', '-').replace('/', '_')
        if (!s.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) return null
        return try {
            decoder.decode(s)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/** The handful of CBOR (RFC 8949) items an attestation object needs, in canonical (shortest) form. */
internal class Cbor {
    private val out = ByteArrayOutputStream()

    private fun head(major: Int, n: Long) {
        val m = major shl 5
        when {
            n < 24 -> out.write(m or n.toInt())
            n < 0x100 -> { out.write(m or 24); out.write(n.toInt()) }
            n < 0x10000 -> { out.write(m or 25); out.write((n shr 8).toInt()); out.write(n.toInt()) }
            else -> { out.write(m or 26); for (shift in intArrayOf(24, 16, 8, 0)) out.write((n shr shift).toInt()) }
        }
    }

    fun int(v: Long) = apply { if (v >= 0) head(0, v) else head(1, -1 - v) }
    fun bytes(b: ByteArray) = apply { head(2, b.size.toLong()); out.write(b) }
    fun text(s: String) = apply { val b = s.toByteArray(Charsets.UTF_8); head(3, b.size.toLong()); out.write(b) }
    fun map(entries: Int) = apply { head(5, entries.toLong()) }
    fun toByteArray(): ByteArray = out.toByteArray()
}

/** ES256 (ECDSA on P-256 with SHA-256): the one algorithm every passkey site accepts. */
object PasskeyCrypto {
    /** A fresh key pair. [pkcs8] is the secret; [x] and [y] are the 32-byte public point; [spki] the public key as DER. */
    class NewKey(val pkcs8: ByteArray, val x: ByteArray, val y: ByteArray, val spki: ByteArray) {
        override fun toString(): String = "NewKey(redacted)"
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun generate(random: SecureRandom = SecureRandom()): NewKey {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        val pub = pair.public as ECPublicKey
        return NewKey(pair.private.encoded, fixed32(pub.w.affineX), fixed32(pub.w.affineY), pub.encoded)
    }

    /** Big-endian, exactly 32 bytes: BigInteger adds a sign byte or drops leading zeros. */
    internal fun fixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        val take = minOf(raw.size, 32)
        System.arraycopy(raw, raw.size - take, out, 32 - take, take)
        return out
    }

    fun newCredentialId(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(32).also { random.nextBytes(it) }

    /** ASN.1 DER signature, which is the form WebAuthn asks for with ES256. */
    fun sign(pkcs8: ByteArray, data: ByteArray): ByteArray {
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        return Signature.getInstance("SHA256withECDSA").apply { initSign(key); update(data) }.sign()
    }

    /** COSE_Key of an ES256 public key: {1: 2 (EC2), 3: -7 (ES256), -1: 1 (P-256), -2: x, -3: y}. */
    fun coseKey(x: ByteArray, y: ByteArray): ByteArray {
        require(x.size == 32 && y.size == 32)
        return Cbor().map(5).int(1).int(2).int(3).int(-7).int(-1).int(1).int(-2).bytes(x).int(-3).bytes(y).toByteArray()
    }
}

/** The "authenticator data" block that is signed, and the attestation object that carries it at registration. */
object AuthenticatorData {
    const val FLAG_USER_PRESENT = 0x01
    const val FLAG_USER_VERIFIED = 0x04

    /** The key is software-held and travels in AD ONE's encrypted backups, so it is reported as a multi-device credential. */
    const val FLAG_BACKUP_ELIGIBLE = 0x08
    const val FLAG_BACKED_UP = 0x10
    const val FLAG_ATTESTED_DATA = 0x40
    private const val BASE = FLAG_USER_PRESENT or FLAG_USER_VERIFIED or FLAG_BACKUP_ELIGIBLE or FLAG_BACKED_UP

    private fun prefix(rpId: String, flags: Int): ByteArrayOutputStream = ByteArrayOutputStream().apply {
        write(PasskeyCrypto.sha256(rpId.toByteArray(Charsets.UTF_8)))
        write(flags)
        write(ByteArray(4)) // signature counter: always 0, as for every passkey that can exist on more than one device
    }

    /** 37 bytes: SHA-256(rpId), flags, counter. */
    fun forAssertion(rpId: String): ByteArray = prefix(rpId, BASE).toByteArray()

    /** As above plus the new credential: AAGUID (all zero: no make or model is claimed), id length, id, COSE public key. */
    fun forRegistration(rpId: String, credentialId: ByteArray, coseKey: ByteArray): ByteArray {
        require(credentialId.size in 1..1023)
        return prefix(rpId, BASE or FLAG_ATTESTED_DATA).apply {
            write(ByteArray(16))
            write(credentialId.size shr 8); write(credentialId.size)
            write(credentialId)
            write(coseKey)
        }.toByteArray()
    }

    /** {"fmt": "none", "attStmt": {}, "authData": …}: AD ONE proves nothing about itself, which sites accept for passkeys. */
    fun attestationObjectNone(authData: ByteArray): ByteArray =
        Cbor().map(3).text("fmt").text("none").text("attStmt").map(0).text("authData").bytes(authData).toByteArray()
}

/** The JSON a site's server reads. Field names and layout are fixed by WebAuthn Level 3 ("toJSON" forms). */
object WebAuthnJson {
    const val TYPE_CREATE = "webauthn.create"
    const val TYPE_GET = "webauthn.get"

    private fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (ch in s) when {
            ch == '"' -> sb.append("\\\"")
            ch == '\\' -> sb.append("\\\\")
            ch.code < 0x20 -> sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            else -> sb.append(ch)
        }
        return sb.append('"').toString()
    }

    /**
     * clientDataJSON in the member order the specification serialises. [challenge] is re-encoded by AD ONE, so the
     * text signed is exactly what the site sent as bytes. [androidPackage] is added for app (non-browser) callers.
     */
    fun clientData(type: String, challenge: ByteArray, origin: String, androidPackage: String?): String =
        "{\"type\":" + quote(type) + ",\"challenge\":" + quote(B64Url.encode(challenge)) + ",\"origin\":" + quote(origin) +
            ",\"crossOrigin\":false" + (if (androidPackage != null) ",\"androidPackageName\":" + quote(androidPackage) else "") + "}"

    fun registration(credentialId: ByteArray, clientDataJson: ByteArray, authData: ByteArray, attestationObject: ByteArray, spki: ByteArray): String {
        val id = B64Url.encode(credentialId)
        val response = JSONObject()
            .put("clientDataJSON", B64Url.encode(clientDataJson))
            .put("attestationObject", B64Url.encode(attestationObject))
            .put("authenticatorData", B64Url.encode(authData))
            .put("transports", JSONArray().put("internal"))
            .put("publicKeyAlgorithm", -7)
            .put("publicKey", B64Url.encode(spki))
        return JSONObject()
            .put("id", id).put("rawId", id).put("type", "public-key").put("authenticatorAttachment", "platform")
            .put("response", response)
            .put("clientExtensionResults", JSONObject().put("credProps", JSONObject().put("rk", true)))
            .toString()
    }

    fun assertion(credentialId: ByteArray, clientDataJson: ByteArray, authData: ByteArray, signature: ByteArray, userHandle: ByteArray): String {
        val id = B64Url.encode(credentialId)
        val response = JSONObject()
            .put("clientDataJSON", B64Url.encode(clientDataJson))
            .put("authenticatorData", B64Url.encode(authData))
            .put("signature", B64Url.encode(signature))
            .put("userHandle", B64Url.encode(userHandle))
        return JSONObject()
            .put("id", id).put("rawId", id).put("type", "public-key").put("authenticatorAttachment", "platform")
            .put("response", response)
            .put("clientExtensionResults", JSONObject())
            .toString()
    }
}

/** What a site asked for when creating a passkey. [rpId] is null when the site left it to the browser (its own host). */
class PasskeyCreateRequest(
    val rpId: String?, val rpName: String, val userId: ByteArray, val userName: String, val displayName: String,
    val challenge: ByteArray, val exclude: List<ByteArray>,
)

/** What a site asked for when signing in. An empty [allow] means "any passkey for this site". */
class PasskeyGetRequest(val rpId: String?, val challenge: ByteArray, val allow: List<ByteArray>)

/** Outcome of reading a request: the request, or one line saying why it is refused (never request content). */
sealed class PasskeyParse<out T> {
    class Ok<T>(val value: T) : PasskeyParse<T>()
    class Bad(val reason: String) : PasskeyParse<Nothing>()
}

/** Reads the request JSON a site (through a browser or an app) hands over. Written for hostile input. */
object PasskeyRequests {
    const val MAX_JSON = 100_000
    private const val MAX_DESCRIPTORS = 200
    private const val MAX_NAME = 256

    private fun text(o: JSONObject?, key: String): String =
        if (o == null || !o.has(key) || o.isNull(key)) "" else (o.opt(key) as? String).orEmpty()

    /** Display text: control characters removed, length capped. */
    private fun label(s: String): String = s.filter { it.code >= 0x20 && it.code != 0x7f }.trim().take(MAX_NAME)

    private fun rpId(raw: String): String? = if (raw.isEmpty()) null else raw

    private fun descriptors(a: JSONArray?): List<ByteArray>? {
        if (a == null) return emptyList()
        if (a.length() > MAX_DESCRIPTORS) return null
        val out = ArrayList<ByteArray>()
        for (i in 0 until a.length()) {
            val d = a.optJSONObject(i) ?: continue
            val type = text(d, "type")
            if (type.isNotEmpty() && type != "public-key") continue
            val id = B64Url.decodeOrNull(text(d, "id")) ?: continue
            if (id.isNotEmpty() && id.size <= 1023) out += id
        }
        return out
    }

    private fun <T> guarded(json: String, read: (JSONObject) -> PasskeyParse<T>): PasskeyParse<T> {
        if (json.length > MAX_JSON) return PasskeyParse.Bad("The request is too large.")
        return try {
            read(JSONObject(json))
        } catch (t: Throwable) {
            // Throwable: deeply nested input ends in StackOverflowError, not in a JSONException.
            PasskeyParse.Bad("The request could not be read.")
        }
    }

    fun parseCreate(json: String): PasskeyParse<PasskeyCreateRequest> = guarded(json) { o ->
        val rp = o.optJSONObject("rp")
        val user = o.optJSONObject("user") ?: return@guarded PasskeyParse.Bad("The request names no user.")
        val userId = B64Url.decodeOrNull(text(user, "id"))
        if (userId == null || userId.isEmpty() || userId.size > 64) return@guarded PasskeyParse.Bad("The request has no valid user id.")
        val challenge = B64Url.decodeOrNull(text(o, "challenge"))
        if (challenge == null || challenge.isEmpty() || challenge.size > 1024) return@guarded PasskeyParse.Bad("The request has no valid challenge.")
        val params = o.optJSONArray("pubKeyCredParams")
        var es256 = false
        if (params != null) for (i in 0 until minOf(params.length(), 100)) {
            val p = params.optJSONObject(i) ?: continue
            if (text(p, "type") == "public-key" && p.optInt("alg", 0) == -7) es256 = true
        }
        if (!es256) return@guarded PasskeyParse.Bad("This site does not accept the kind of passkey AD ONE makes (ES256).")
        val exclude = descriptors(o.optJSONArray("excludeCredentials")) ?: return@guarded PasskeyParse.Bad("The request lists too many passkeys.")
        val userName = label(text(user, "name"))
        PasskeyParse.Ok(
            PasskeyCreateRequest(
                rpId = rpId(text(rp, "id")), rpName = label(text(rp, "name")), userId = userId,
                userName = userName, displayName = label(text(user, "displayName")).ifEmpty { userName },
                challenge = challenge, exclude = exclude,
            )
        )
    }

    fun parseGet(json: String): PasskeyParse<PasskeyGetRequest> = guarded(json) { o ->
        val challenge = B64Url.decodeOrNull(text(o, "challenge"))
        if (challenge == null || challenge.isEmpty() || challenge.size > 1024) return@guarded PasskeyParse.Bad("The request has no valid challenge.")
        val allow = descriptors(o.optJSONArray("allowCredentials")) ?: return@guarded PasskeyParse.Bad("The request lists too many passkeys.")
        PasskeyParse.Ok(PasskeyGetRequest(rpId(text(o, "rpId")), challenge, allow))
    }
}

/** Who is asking, and whether the site they name is one they may speak for. This is the phishing resistance of a passkey. */
object PasskeyOrigins {
    /** A site id is a plain lower-case domain name with a registrable part: never an IP address, a bare word or a public suffix. */
    fun validRpId(rpId: String): Boolean {
        if (rpId.isEmpty() || rpId.length > 253 || rpId != rpId.lowercase() || !rpId.contains('.')) return false
        if (WebDomains.hostOf(rpId) != rpId) return false
        if (rpId.split('.').all { l -> l.all { it in '0'..'9' } }) return false
        return WebDomains.registrableDomain(rpId) != null
    }

    /**
     * For a browser: the site id to use for a page at [origin], or null when the request must be refused.
     * The page has to be https, and [requested] (when given) has to be the page's host or a parent domain of it.
     */
    fun rpIdForWebOrigin(origin: String, requested: String?): String? {
        if (WebDomains.schemeOf(origin) != "https") return null
        val rest = origin.trim().substring("https://".length)
        if (rest.any { it == '/' || it == '?' || it == '#' || it == '@' || it == '\\' }) return null
        val host = WebDomains.hostOf(origin) ?: return null
        val rp = requested ?: host
        if (!validRpId(rp)) return null
        return if (host == rp || host.endsWith(".$rp")) rp else null
    }

    /** The origin of an Android app in clientDataJSON: the hash of its signing certificate. */
    fun apkKeyHashOrigin(certDer: ByteArray): String = "android:apk-key-hash:" + B64Url.encode(PasskeyCrypto.sha256(certDer))

    /** "AB:CD:…", the form Digital Asset Links files use. */
    fun colonFingerprint(certDer: ByteArray): String =
        PasskeyCrypto.sha256(certDer).joinToString(":") { "%02X".format(it.toInt() and 0xff) }
}

/**
 * Digital Asset Links: the file at https://<site>/.well-known/assetlinks.json in which a site names the Android
 * apps that may sign in to it. An app that is not listed gets no passkey for that site.
 */
object AssetLinks {
    const val MAX_BYTES = 512 * 1024
    private val RELATIONS = setOf("delegate_permission/common.get_login_creds", "delegate_permission/common.handle_all_urls")

    fun url(rpId: String): String = "https://$rpId/.well-known/assetlinks.json"

    /** True when [json] grants [packageName], signed with one of [fingerprints] (colon form), sign-in for the site. */
    fun grants(json: String, packageName: String, fingerprints: Set<String>): Boolean {
        if (json.length > MAX_BYTES || packageName.isEmpty() || fingerprints.isEmpty()) return false
        val wanted = fingerprints.mapTo(HashSet()) { it.uppercase() }
        return try {
            val statements = JSONArray(json)
            for (i in 0 until minOf(statements.length(), 2000)) {
                val s = statements.optJSONObject(i) ?: continue
                val relation = s.optJSONArray("relation") ?: continue
                var related = false
                for (r in 0 until minOf(relation.length(), 50)) if ((relation.opt(r) as? String) in RELATIONS) related = true
                if (!related) continue
                val target = s.optJSONObject("target") ?: continue
                if ((target.opt("namespace") as? String) != "android_app" || (target.opt("package_name") as? String) != packageName) continue
                val prints = target.optJSONArray("sha256_cert_fingerprints") ?: continue
                for (p in 0 until minOf(prints.length(), 100)) if ((prints.opt(p) as? String)?.uppercase() in wanted) return true
            }
            false
        } catch (t: Throwable) {
            false
        }
    }
}

/** One passkey. Stored only inside an encrypted vault row; [privateKey] (PKCS#8) never leaves AD ONE and is never shown. */
class PasskeyRecord(
    val rpId: String, val rpName: String, val userHandle: ByteArray, val userName: String, val displayName: String,
    val credentialId: ByteArray, val privateKey: ByteArray, val createdAt: Long,
) {
    override fun toString(): String = "PasskeyRecord(redacted)"
}

/** JSON ↔ [PasskeyRecord], the content of a vault row of category PASSKEY. */
object PasskeyCodec {
    fun encode(r: PasskeyRecord): String = JSONObject()
        .put("v", 1)
        // "title" is what every other vault row has, so a reader that only knows titles still shows something sensible.
        .put("title", r.rpId)
        .put("rpId", r.rpId).put("rpName", r.rpName)
        .put("userHandle", B64Url.encode(r.userHandle)).put("userName", r.userName).put("displayName", r.displayName)
        .put("credentialId", B64Url.encode(r.credentialId)).put("privateKey", B64Url.encode(r.privateKey))
        .put("createdAt", r.createdAt)
        .toString()

    /** Null when [json] is not a complete passkey. */
    fun decodeOrNull(json: String): PasskeyRecord? = try {
        val o = JSONObject(json)
        fun s(key: String): String = if (!o.has(key) || o.isNull(key)) "" else (o.opt(key) as? String).orEmpty()
        val rpId = s("rpId")
        val userHandle = B64Url.decodeOrNull(s("userHandle"))
        val credentialId = B64Url.decodeOrNull(s("credentialId"))
        val privateKey = B64Url.decodeOrNull(s("privateKey"))
        if (rpId.isEmpty() || userHandle == null || credentialId == null || credentialId.isEmpty() || privateKey == null || privateKey.isEmpty()) null
        else PasskeyRecord(rpId, s("rpName"), userHandle, s("userName"), s("displayName"), credentialId, privateKey, o.optLong("createdAt", 0L))
    } catch (t: Throwable) {
        null
    }
}

/**
 * What AD ONE may know about its passkeys while the vault is locked: hashes only. Enough to tell Android "there is
 * a passkey for this site" without storing a site name or a user name outside the encrypted rows.
 */
object PasskeyIndexMath {
    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun rpKey(rpId: String): String = hex(PasskeyCrypto.sha256(("adone-passkey-rp\n$rpId").toByteArray(Charsets.UTF_8)))
    fun credentialKey(credentialId: ByteArray): String = hex(PasskeyCrypto.sha256(credentialId)).take(32)

    /** Site key → credential keys, for everything in [records]. */
    fun build(records: List<PasskeyRecord>): Map<String, Set<String>> =
        records.groupBy({ rpKey(it.rpId) }, { credentialKey(it.credentialId) }).mapValues { it.value.toSortedSet() }

    fun encode(keys: Set<String>): String = keys.sorted().joinToString(",")
    fun decode(stored: String?): Set<String> = stored.orEmpty().split(',').filterTo(HashSet()) { it.length == 32 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

    /** True when a passkey for the site is held and, if the site listed the ones it accepts, at least one of those. */
    fun mayHave(held: Set<String>, allow: List<ByteArray>): Boolean =
        held.isNotEmpty() && (allow.isEmpty() || allow.any { credentialKey(it) in held })
}
