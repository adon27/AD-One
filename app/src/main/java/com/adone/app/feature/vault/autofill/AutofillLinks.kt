package com.adone.app.feature.vault.autofill

import java.security.MessageDigest

/**
 * Format of the "this login belongs to this app" links. Pure Kotlin; storage is in [AutofillLinkStore].
 *
 * A link is keyed by the app's package name AND the SHA-256 of its signing certificate, so another app that
 * reuses the package name (a different signer) never inherits a link. The key is stored hashed, and the value
 * holds vault item ids only (random UUIDs): the file names no app, no username and no website.
 */
object AutofillLinks {
    /** SharedPreferences file that holds the links. "Erase all data" must clear it. */
    const val PREFS_NAME = "vault_autofill_links"
    const val MAX_PER_APP = 20

    private const val KEY_DOMAIN = "adone.autofill.link.v1"
    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val CERT = Regex("[0-9a-f]{64}")
    private val ITEM_ID = Regex("[A-Za-z0-9-]{1,64}")

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * One fingerprint for the certificate(s) an app is signed with: the SHA-256 of the single certificate, or for
     * several signers the SHA-256 over their sorted fingerprints (order must not matter). Null without certificates.
     */
    fun certFingerprint(certs: List<ByteArray>): String? = when {
        certs.isEmpty() || certs.any { it.isEmpty() } -> null
        certs.size == 1 -> sha256Hex(certs[0])
        else -> sha256Hex(certs.map { sha256Hex(it) }.sorted().joinToString(",").toByteArray(Charsets.UTF_8))
    }

    /** Storage key for an app, or null when the package name or fingerprint is not well-formed (then nothing is linked). */
    fun key(packageName: String, certSha256: String): String? {
        if (!PACKAGE.matches(packageName) || packageName.length > 255 || !CERT.matches(certSha256)) return null
        // Neither part can contain a line break, so the joined text is unambiguous.
        return sha256Hex("$KEY_DOMAIN\n$packageName\n$certSha256".toByteArray(Charsets.UTF_8))
    }

    fun encode(ids: Collection<String>): String = ids.filter { ITEM_ID.matches(it) }.distinct().take(MAX_PER_APP).joinToString(",")

    fun decode(stored: String?): List<String> =
        stored.orEmpty().split(',').filter { ITEM_ID.matches(it) }.distinct().take(MAX_PER_APP)

    /** [current] with [itemId] added at the front (most recently used first). */
    fun add(current: List<String>, itemId: String): List<String> =
        if (!ITEM_ID.matches(itemId)) current else (listOf(itemId) + current.filter { it != itemId }).take(MAX_PER_APP)
}
