package com.adone.app.feature.webadmin.domain

/** The parts of one X.509 certificate the checks use. Times are epoch milliseconds. */
data class CertInfo(
    val subject: String,
    val issuer: String,
    /** DNS names and IP addresses from the Subject Alternative Name extension. */
    val sans: List<String>,
    val notBefore: Long,
    val notAfter: Long,
    val sigAlg: String,
    val keyType: String,
    /** 0 when the size could not be read. */
    val keyBits: Int,
    val sha256: String,
    val serial: String = "",
)

enum class Probe(val label: String) { ACCEPTED("accepted"), REJECTED("rejected"), UNTESTED("could not test") }

/** Everything the TLS inspection observed. Nothing here is guessed: what could not be tested is UNTESTED / null. */
class TlsFacts(
    val host: String,
    /** Leaf first, as the server sent it. */
    val chain: List<CertInfo>,
    /** Whether this phone's trust store accepts the chain for this host. Null = validation could not be run. */
    val trusted: Boolean?,
    val trustProblem: String,
    val protocol: String,
    val cipher: String,
    /** Protocol name ("TLSv1.3" …) to what happened when only that version was offered. */
    val probes: Map<String, Probe>,
    /** HSTS max-age seen on the site, when the caller knows it. */
    val hstsMaxAge: Long? = null,
    val now: Long,
)

class TlsGrade(val letter: String, val reasons: List<String>)

object CertRules {
    const val EXPIRY_SOON_DAYS = 30

    /** RFC 6125 matching: the wildcard must be the whole left-most label and stands for exactly one label. */
    fun matchName(pattern: String, host: String): Boolean {
        val p = pattern.trim().trimEnd('.').lowercase()
        val h = host.trim().trimEnd('.').lowercase()
        if (p.isEmpty() || h.isEmpty()) return false
        if (!p.contains('*')) return p == h
        if (!p.startsWith("*.") || p.indexOf('*', 1) >= 0) return false
        val suffix = p.substring(1) // ".example.com"
        if (suffix.count { it == '.' } < 2) return false // "*.com" never matches
        if (!h.endsWith(suffix)) return false
        val label = h.substring(0, h.length - suffix.length)
        return label.isNotEmpty() && !label.contains('.')
    }

    /** CN from an RFC 2253 subject ("CN=example.com,O=Example"). */
    fun commonName(subject: String): String? =
        subject.split(',').map { it.trim() }.firstOrNull { it.startsWith("CN=", true) }?.substring(3)?.trim()?.takeIf { it.isNotEmpty() }

    fun hostMatches(host: String, cert: CertInfo): Boolean {
        if (cert.sans.isNotEmpty()) return cert.sans.any { matchName(it, host) }
        // Certificates without any SAN are no longer accepted by browsers; the CN is only a fallback for the report.
        return commonName(cert.subject)?.let { matchName(it, host) } == true
    }

    fun selfSigned(c: CertInfo): Boolean = c.subject == c.issuer

    /** Each certificate is issued by the next one. */
    fun chainInOrder(chain: List<CertInfo>): Boolean = (0 until chain.size - 1).all { chain[it].issuer == chain[it + 1].subject }

    fun weakSignature(sigAlg: String): Boolean = sigAlg.uppercase().let { it.contains("SHA1") || it.contains("SHA-1") || it.contains("MD5") || it.contains("MD2") }

    fun weakKey(c: CertInfo): Boolean = when (c.keyType.uppercase()) {
        "RSA", "DSA" -> c.keyBits in 1 until 2048
        "EC" -> c.keyBits in 1 until 224
        else -> false
    }

    fun evaluate(f: TlsFacts): List<Finding> {
        val out = ArrayList<Finding>()
        val leaf = f.chain.firstOrNull()
        if (leaf == null) {
            out += Finding(Level.FAIL, "No certificate received", "The TLS handshake did not complete.", "Check that the server offers TLS on this port.")
            return out
        }
        val days = Expiry.daysLeft(leaf.notAfter, f.now)
        out += when {
            f.now > leaf.notAfter -> Finding(Level.FAIL, "Certificate expired", "It ${Expiry.phrase(days)}.", "Renew the certificate now.")
            f.now < leaf.notBefore -> Finding(Level.FAIL, "Certificate is not valid yet", "Its validity starts later than this phone's clock.", "Check the server's certificate and this phone's date.")
            days <= 7 -> Finding(Level.FAIL, "Certificate ${Expiry.phrase(days)}", "", "Renew it now and check why automatic renewal did not run.")
            days <= EXPIRY_SOON_DAYS -> Finding(Level.WARN, "Certificate ${Expiry.phrase(days)}", "", "Renew it; automatic renewal normally happens 30 days before expiry.")
            else -> Finding(Level.PASS, "Certificate is in date", "It ${Expiry.phrase(days)}.")
        }
        out += if (hostMatches(f.host, leaf)) Finding(Level.PASS, "Certificate matches ${f.host}")
        else Finding(Level.FAIL, "Certificate does not match ${f.host}", "Names on it: " + (leaf.sans.ifEmpty { listOfNotNull(commonName(leaf.subject)) }).take(8).joinToString().ifEmpty { "none" }, "Install a certificate that lists ${f.host} in its Subject Alternative Names.")
        if (leaf.sans.isEmpty()) out += Finding(Level.FAIL, "Certificate has no Subject Alternative Name", "Browsers ignore the common name and reject such certificates.", "Reissue it with the host names in the SAN extension.")

        val leafSelfSigned = selfSigned(leaf)
        when {
            leafSelfSigned -> out += Finding(Level.FAIL, "Self-signed certificate", "It is signed by itself, not by a certificate authority, so no browser trusts it.", "Install a certificate from a public CA (for example Let's Encrypt).")
            f.trusted == true -> out += Finding(Level.PASS, "Chain is trusted by this phone", "${f.chain.size} certificate${if (f.chain.size == 1) "" else "s"} sent")
            f.trusted == false -> out += Finding(Level.FAIL, "Chain is not trusted by this phone", f.trustProblem.take(200), if (f.chain.size == 1) "The server sends only its own certificate: add the intermediate certificate(s) to the chain file." else "Check the chain file: it must lead to a public root.")
            else -> out += Finding(Level.INFO, "Trust could not be checked on this phone")
        }
        if (f.chain.size > 1) {
            out += if (chainInOrder(f.chain)) Finding(Level.PASS, "Chain is in order", f.chain.joinToString(" ← ") { commonName(it.subject) ?: it.subject.take(40) })
            else Finding(Level.WARN, "Chain is out of order", "Each certificate should be followed by the one that issued it.", "Reorder the chain file: your certificate first, then each intermediate.")
        } else if (!leafSelfSigned && f.trusted != true) {
            // A lone certificate that this phone trusts was issued straight from a root, so nothing is missing.
            out += Finding(Level.FAIL, "Chain is incomplete", "Only the site's own certificate was sent, without the intermediate. Clients that do not already know it cannot build the chain.", "Serve the full chain (fullchain.pem).")
        }

        f.chain.forEachIndexed { i, c ->
            val who = if (i == 0) "Certificate" else "Chain certificate ${i + 1}"
            // A root's own signature is not relied upon, so SHA-1 there is not a weakness.
            if (weakSignature(c.sigAlg) && !(i > 0 && selfSigned(c))) out += Finding(Level.FAIL, "$who uses a weak signature", c.sigAlg, "Reissue with SHA-256 or better.")
            if (weakKey(c)) out += Finding(Level.FAIL, "$who has a weak key", "${c.keyType} ${c.keyBits}-bit", "Use RSA 2048-bit or larger, or an EC P-256 key.")
        }
        if (!weakSignature(leaf.sigAlg) && !weakKey(leaf)) out += Finding(Level.PASS, "Key and signature strength", "${leaf.keyType}${if (leaf.keyBits > 0) " ${leaf.keyBits}-bit" else ""}, ${leaf.sigAlg}")

        f.probes.forEach { (name, result) ->
            val old = name == "TLSv1" || name == "TLSv1.1"
            out += when {
                result == Probe.UNTESTED -> Finding(Level.INFO, "$name: could not test", if (old) "This phone no longer offers $name, or the test connection failed. Nothing is assumed." else "The test connection failed.")
                old && result == Probe.ACCEPTED -> Finding(Level.FAIL, "$name is accepted", "This version is obsolete and has known weaknesses.", "Disable TLS 1.0 and 1.1 on the server.")
                old -> Finding(Level.PASS, "$name is refused")
                result == Probe.ACCEPTED -> Finding(Level.PASS, "$name is accepted")
                name == "TLSv1.3" -> Finding(Level.WARN, "TLSv1.3 is not accepted", "The fastest and most secure version is not offered.", "Enable TLS 1.3 on the server.")
                else -> Finding(Level.INFO, "$name is refused")
            }
        }
        return out
    }

    /**
     * AD ONE's own summary letter. The rules, in order (the first that applies decides; they are this app's
     * rules, not those of any outside grading service):
     *
     *  F  the certificate is expired or not yet valid, does not match the host, is self-signed, is not trusted
     *     by this phone, or it (or an intermediate) has a weak signature (SHA-1 / MD5) or key (RSA under 2048).
     *  C  TLS 1.0 or TLS 1.1 is accepted.
     *  B  TLS 1.3 is refused, or the chain is incomplete or out of order, or the certificate expires within 14 days.
     *  A+ none of the above, and the site sends HSTS with max-age of at least six months.
     *  A  none of the above.
     *
     * A protocol version that could not be tested neither helps nor hurts; it is listed among the reasons.
     */
    fun grade(f: TlsFacts): TlsGrade {
        val leaf = f.chain.firstOrNull() ?: return TlsGrade("F", listOf("No certificate received"))
        val fatal = ArrayList<String>()
        if (f.now > leaf.notAfter) fatal += "certificate expired"
        if (f.now < leaf.notBefore) fatal += "certificate not yet valid"
        if (!hostMatches(f.host, leaf)) fatal += "host name mismatch"
        if (selfSigned(leaf)) fatal += "self-signed" else if (f.trusted == false) fatal += "chain not trusted"
        if (f.chain.withIndex().any { (i, c) -> (weakSignature(c.sigAlg) && !(i > 0 && selfSigned(c))) || weakKey(c) }) fatal += "weak signature or key"
        if (fatal.isNotEmpty()) return TlsGrade("F", fatal)

        val notes = f.probes.filter { it.value == Probe.UNTESTED }.map { "${it.key} could not be tested" }
        val oldAccepted = f.probes.filter { (k, v) -> (k == "TLSv1" || k == "TLSv1.1") && v == Probe.ACCEPTED }.keys
        if (oldAccepted.isNotEmpty()) return TlsGrade("C", listOf("${oldAccepted.joinToString(" and ")} accepted") + notes)

        val b = ArrayList<String>()
        if (f.probes["TLSv1.3"] == Probe.REJECTED) b += "TLS 1.3 not accepted"
        if (f.chain.size == 1 && f.trusted != true) b += "chain incomplete" else if (!chainInOrder(f.chain)) b += "chain out of order"
        if (Expiry.daysLeft(leaf.notAfter, f.now) <= 14) b += "expires within 14 days"
        if (b.isNotEmpty()) return TlsGrade("B", b + notes)

        val hsts = f.hstsMaxAge
        return if (hsts != null && hsts >= 15_552_000L) TlsGrade("A+", listOf("Modern TLS, valid chain, HSTS of six months or more") + notes)
        else TlsGrade("A", listOf("Modern TLS and a valid chain" + if (hsts == null) "" else "; HSTS under six months") + notes)
    }

    fun gradeFraction(letter: String): Float = when (letter) { "A+" -> 1f; "A" -> 0.9f; "B" -> 0.7f; "C" -> 0.5f; else -> 0.15f }
}
