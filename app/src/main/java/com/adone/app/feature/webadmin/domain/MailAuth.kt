package com.adone.app.feature.webadmin.domain

/** "k=v; k2=v2" lists used by DMARC, DKIM, MTA-STS, TLS-RPT and BIMI. Keys are lower-cased; the first of a repeated key wins. */
object TagList {
    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        text.split(';').forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) out.putIfAbsent(part.substring(0, eq).trim().lowercase(), part.substring(eq + 1).trim())
        }
        return out
    }

    /** True when the record's first tag is v=[version] (case-insensitive, spaces around "=" allowed). */
    fun startsWithVersion(text: String, version: String): Boolean {
        val first = text.trim().substringBefore(';')
        val eq = first.indexOf('=')
        return eq > 0 && first.substring(0, eq).trim().equals("v", true) && first.substring(eq + 1).trim().equals(version, true)
    }
}

// ── SPF ──────────────────────────────────────────────────────────────────────────────────────────────────────

/** One term of an SPF record: a mechanism ("include:x", "-all") or a modifier ("redirect=x"). */
data class SpfTerm(val qualifier: Char, val name: String, val value: String, val modifier: Boolean)

class SpfRecord(val raw: String, val terms: List<SpfTerm>) {
    val all: SpfTerm? get() = terms.firstOrNull { !it.modifier && it.name == "all" }
    val redirect: String? get() = terms.firstOrNull { it.modifier && it.name == "redirect" }?.value
}

object Spf {
    const val LOOKUP_LIMIT = 10
    const val MAX_DEPTH = 10
    /** Network requests one evaluation may cause, whatever the records say. */
    const val MAX_FETCHES = 25
    private val KNOWN = setOf("all", "include", "a", "mx", "ptr", "ip4", "ip6", "exists")
    /** Mechanisms that cost the receiving server a DNS query (RFC 7208 section 4.6.4); "redirect" counts too. */
    private val COSTS_LOOKUP = setOf("include", "a", "mx", "ptr", "exists")

    fun isSpf(txt: String): Boolean {
        val t = txt.trim().lowercase()
        return t == "v=spf1" || t.startsWith("v=spf1 ")
    }

    fun parse(txt: String): SpfRecord {
        val terms = ArrayList<SpfTerm>()
        txt.trim().split(Regex("\\s+")).drop(1).take(200).forEach { token ->
            if (token.isEmpty()) return@forEach
            val eq = token.indexOf('=')
            val sep = token.indexOfFirst { it == ':' || it == '/' }
            if (eq > 0 && (sep < 0 || eq < sep) && token.substring(0, eq).all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) {
                terms.add(SpfTerm('+', token.substring(0, eq).lowercase(), token.substring(eq + 1), true))
            } else {
                val q = if (token[0] == '+' || token[0] == '-' || token[0] == '~' || token[0] == '?') token[0] else '+'
                val body = if (token[0] == q && "+-~?".indexOf(token[0]) >= 0) token.substring(1) else token
                val cut = body.indexOfFirst { it == ':' || it == '/' }
                val name = (if (cut < 0) body else body.substring(0, cut)).lowercase()
                val value = if (cut < 0) "" else if (body[cut] == ':') body.substring(cut + 1) else body.substring(cut)
                terms.add(SpfTerm(q, name, value, false))
            }
        }
        return SpfRecord(txt.trim(), terms)
    }

    class Report(val record: String?, val lookups: Int, val findings: List<Finding>, val tree: List<String>)

    private class Walk(val resolve: (String) -> List<String>?) {
        var lookups = 0
        var fetches = 0
        val visited = HashSet<String>()
        val tree = ArrayList<String>()
        val problems = ArrayList<Finding>()
        var incomplete = false
    }

    private fun walk(w: Walk, domain: String, record: SpfRecord, depth: Int) {
        fun follow(kind: String, target: String) {
            val name = target.trim().trimEnd('.').lowercase()
            w.tree.add("  ".repeat(depth + 1) + "$kind $name")
            when {
                name.contains("%{") -> { w.incomplete = true } // macros depend on the sender, so the branch cannot be followed
                !Dns.validName(name) -> w.problems += Finding(Level.FAIL, "SPF $kind has an invalid domain", name.take(100), "Correct the domain name in the record.")
                !w.visited.add(name) -> w.problems += Finding(Level.FAIL, "SPF $kind loop", "$name is included more than once on the same path.", "Remove the circular include.")
                depth + 1 > MAX_DEPTH || w.fetches >= MAX_FETCHES -> w.incomplete = true
                else -> {
                    w.fetches++
                    val txts = w.resolve(name)
                    val spf = txts?.filter { isSpf(it) }
                    when {
                        txts == null -> w.incomplete = true
                        spf.isNullOrEmpty() -> w.problems += Finding(Level.FAIL, "SPF $kind target has no SPF record", name, "Remove it or fix the name; receivers treat this as a permanent error.")
                        else -> walk(w, name, parse(spf[0]), depth + 1)
                    }
                    w.visited.remove(name)
                }
            }
        }
        for (t in record.terms) {
            if (t.modifier) continue
            if (t.name == "all") break // everything after "all" is ignored by receivers
            if (t.name in COSTS_LOOKUP) w.lookups++
            if (t.name == "include") follow("include", t.value)
        }
        // "redirect" is used only when the record has no "all".
        val redirect = record.redirect
        if (redirect != null && record.all == null) { w.lookups++; follow("redirect", redirect) }
    }

    /**
     * Judges the SPF setup of [domain]. [txtRecords] are the domain's TXT records, each as its list of
     * character-strings. [resolve] returns the joined TXT records of another domain, or null when the lookup
     * failed; it is only called for include/redirect targets, at most [MAX_FETCHES] times.
     */
    fun evaluate(domain: String, txtRecords: List<List<String>>, resolve: (String) -> List<String>?): Report {
        val spfRecords = txtRecords.filter { isSpf(it.joinToString("")) }
        val out = ArrayList<Finding>()
        if (spfRecords.isEmpty()) {
            out += Finding(Level.FAIL, "No SPF record", "Receivers cannot tell which servers may send mail as $domain.", "Publish a TXT record such as  v=spf1 include:<your mail provider> -all   (or  v=spf1 -all  if the domain sends no mail).")
            return Report(null, 0, out, emptyList())
        }
        if (spfRecords.size > 1) out += Finding(Level.FAIL, "${spfRecords.size} SPF records", "More than one TXT record starts with v=spf1; receivers treat that as a permanent error.", "Merge them into one record.")
        val strings = spfRecords[0]
        val raw = strings.joinToString("")
        val record = parse(raw)
        out += Finding(Level.PASS, "SPF record found", raw.take(600))

        val all = record.all
        when {
            all == null && record.redirect == null -> out += Finding(Level.WARN, "SPF has no \"all\" and no redirect", "Mail from servers not listed gets a neutral result.", "End the record with -all (or ~all while testing).")
            all == null -> Unit
            all.qualifier == '+' -> out += Finding(Level.FAIL, "SPF ends with +all", "Every server on the internet is allowed to send as $domain.", "Change +all to -all.")
            all.qualifier == '?' -> out += Finding(Level.WARN, "SPF ends with ?all", "Unlisted servers get a neutral result, which protects nothing.", "Change ?all to ~all, then -all once you know all your senders.")
            all.qualifier == '~' -> out += Finding(Level.PASS, "SPF ends with ~all (soft fail)", "Unlisted servers are marked suspicious. With DMARC in place this is acceptable; -all is stricter.")
            else -> out += Finding(Level.PASS, "SPF ends with -all (fail)", "Unlisted servers are rejected.")
        }
        if (all != null) {
            val after = record.terms.dropWhile { it !== all }.drop(1).filter { !it.modifier }
            if (after.isNotEmpty()) out += Finding(Level.WARN, "Mechanisms after \"all\" are ignored", after.joinToString(" ") { it.name }, "Move \"all\" to the end of the record.")
            if (record.redirect != null) out += Finding(Level.WARN, "redirect= is ignored because the record has \"all\"", "", "Use either \"all\" or redirect=, not both.")
        }
        if (record.terms.any { !it.modifier && it.name == "ptr" }) out += Finding(Level.WARN, "SPF uses the \"ptr\" mechanism", "It is slow, unreliable and discouraged by the SPF standard.", "Replace ptr with ip4:/ip6: or include:.")
        val unknown = record.terms.filter { !it.modifier && it.name !in KNOWN }
        if (unknown.isNotEmpty()) out += Finding(Level.FAIL, "Unknown SPF mechanism", unknown.joinToString(" ") { it.name.take(40) }, "Remove or correct it; an unknown mechanism is a permanent error.")

        val w = Walk(resolve)
        w.visited.add(domain.trim().trimEnd('.').lowercase())
        w.tree.add(domain)
        walk(w, domain, record, 0)
        out += w.problems
        val suffix = if (w.incomplete) " (some branches could not be followed, so the real number may be higher)" else ""
        out += when {
            w.lookups > LOOKUP_LIMIT -> Finding(Level.FAIL, "SPF needs ${w.lookups} DNS lookups (limit $LOOKUP_LIMIT)", "Receivers stop at 10 and return a permanent error, so SPF fails for everyone.$suffix", "Remove unused includes or flatten some into ip4:/ip6: ranges.")
            w.lookups >= LOOKUP_LIMIT - 1 -> Finding(Level.WARN, "SPF uses ${w.lookups} of $LOOKUP_LIMIT DNS lookups", "One more include breaks it.$suffix", "Remove an include you no longer need.")
            else -> Finding(Level.PASS, "SPF uses ${w.lookups} of $LOOKUP_LIMIT DNS lookups", suffix.trim())
        }

        val longest = strings.maxOfOrNull { it.length } ?: 0
        when {
            strings.size > 1 && longest > 255 -> out += Finding(Level.FAIL, "An SPF string is longer than 255 characters", "One of the record's strings has $longest characters.", "Split the record into several quoted strings of at most 255 characters each.")
            strings.size == 1 && raw.length > 255 -> out += Finding(Level.INFO, "SPF record is ${raw.length} characters long", "It must be published as several strings of at most 255 characters. The resolver joined them, so the split could not be seen from here.")
            else -> Unit
        }
        if (raw.length > 450) out += Finding(Level.WARN, "SPF record is large (${raw.length} characters)", "Answers over 512 bytes do not fit in a plain UDP reply and some receivers fail on them.", "Shorten the record.")
        return Report(raw, w.lookups, out, w.tree)
    }
}

// ── DMARC ────────────────────────────────────────────────────────────────────────────────────────────────────

object Dmarc {
    fun isDmarc(txt: String): Boolean = TagList.startsWithVersion(txt, "DMARC1")

    fun explain(policy: String): String = when (policy.lowercase()) {
        "none" -> "none: receivers only report. Mail that fails the checks is still delivered, so spoofing is not stopped."
        "quarantine" -> "quarantine: mail that fails the checks goes to spam."
        "reject" -> "reject: mail that fails the checks is refused. This is the strongest setting."
        else -> "\"$policy\" is not a valid policy."
    }

    /** [records] are the TXT records at _dmarc.<domain> (joined strings). */
    fun evaluate(domain: String, records: List<String>): List<Finding> {
        val out = ArrayList<Finding>()
        val dmarc = records.filter { isDmarc(it) }
        if (dmarc.isEmpty()) {
            out += Finding(Level.FAIL, "No DMARC record", "Nothing tells receivers what to do with mail that fails SPF and DKIM.", "Publish TXT at _dmarc.$domain:  v=DMARC1; p=none; rua=mailto:dmarc@$domain   then move to quarantine and reject.")
            return out
        }
        if (dmarc.size > 1) out += Finding(Level.FAIL, "${dmarc.size} DMARC records", "Receivers ignore DMARC completely when there is more than one.", "Keep exactly one record at _dmarc.$domain.")
        val raw = dmarc[0]
        val tags = TagList.parse(raw)
        out += Finding(Level.PASS, "DMARC record found", raw.take(500))
        val p = tags["p"]?.lowercase()
        out += when (p) {
            null -> Finding(Level.FAIL, "DMARC has no policy (p=)", "", "Add p=none, p=quarantine or p=reject.")
            "reject" -> Finding(Level.PASS, "Policy: reject", explain("reject"))
            "quarantine" -> Finding(Level.PASS, "Policy: quarantine", explain("quarantine"), "Move to p=reject once the reports show only legitimate mail passes.")
            "none" -> Finding(Level.WARN, "Policy: none (monitoring only)", explain("none"), "After reviewing the reports, change to p=quarantine and then p=reject.")
            else -> Finding(Level.FAIL, "Invalid DMARC policy", explain(p.orEmpty().take(40)), "Use p=none, p=quarantine or p=reject.")
        }
        val sp = tags["sp"]?.lowercase()
        if (sp != null) out += Finding(
            if (sp == "none" && p != "none") Level.WARN else Level.INFO, "Subdomain policy: $sp",
            if (sp == "none" && p != "none") "Subdomains are left unprotected although the main domain is not." else "Applies to mail from subdomains.",
            if (sp == "none" && p != "none") "Remove sp=none or set it to the same value as p." else "",
        ) else if (p != null) out += Finding(Level.INFO, "Subdomain policy not set", "Subdomains inherit p=$p.")
        val pct = tags["pct"]
        if (pct != null) {
            val n = pct.toIntOrNull()
            out += when {
                n == null || n !in 0..100 -> Finding(Level.FAIL, "Invalid pct value", pct.take(20), "Use a number from 0 to 100, or remove pct.")
                n < 100 -> Finding(Level.WARN, "Policy applies to only $n% of mail", "", "Raise pct to 100 (or remove it) when you are confident.")
                else -> Finding(Level.PASS, "Policy applies to all mail (pct=100)")
            }
        }
        val rua = tags["rua"]
        out += if (rua.isNullOrBlank()) Finding(Level.WARN, "No aggregate report address (rua)", "You will not see who is sending mail as $domain.", "Add rua=mailto:dmarc@$domain.")
        else if (rua.split(',').all { it.trim().startsWith("mailto:", true) }) Finding(Level.PASS, "Aggregate reports (rua)", rua.take(200))
        else Finding(Level.WARN, "rua should be mailto: addresses", rua.take(200), "Use rua=mailto:address.")
        val ruf = tags["ruf"]
        out += Finding(Level.INFO, "Failure reports (ruf)", if (ruf.isNullOrBlank()) "Not set. Optional; few receivers send them." else ruf.take(200))
        fun alignment(tag: String, what: String) {
            val v = tags[tag]?.lowercase()
            out += when (v) {
                null, "r" -> Finding(Level.INFO, "$what alignment: relaxed", "A subdomain of $domain counts as matching.")
                "s" -> Finding(Level.INFO, "$what alignment: strict", "The domain must match exactly.")
                else -> Finding(Level.FAIL, "Invalid $tag value", v.orEmpty().take(20), "Use $tag=r or $tag=s.")
            }
        }
        alignment("adkim", "DKIM"); alignment("aspf", "SPF")
        return out
    }
}

// ── DKIM ─────────────────────────────────────────────────────────────────────────────────────────────────────

class DkimKey(val keyType: String, val bits: Int?, val revoked: Boolean, val testing: Boolean)

object Dkim {
    val COMMON_SELECTORS = listOf("default", "google", "selector1", "selector2", "k1", "s1", "s2", "mail", "dkim")

    /** Selectors typed by the user (comma or space separated) followed by the common ones, valid names only, each once. */
    fun selectors(extra: String): List<String> =
        (extra.split(',', ' ', ';', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() } + COMMON_SELECTORS)
            .filter { s -> s.length <= 63 && s.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' } && Dns.validName(s) }
            .distinct().take(20)

    fun looksLikeDkim(txt: String): Boolean {
        val tags = TagList.parse(txt)
        return tags["v"]?.equals("DKIM1", true) == true || tags.containsKey("p")
    }

    /** Null when the text is not a DKIM key record. */
    fun parse(txt: String): DkimKey? {
        if (!looksLikeDkim(txt)) return null
        val tags = TagList.parse(txt)
        val type = (tags["k"] ?: "rsa").lowercase()
        val p = (tags["p"] ?: "").filter { !it.isWhitespace() }
        val testing = (tags["t"] ?: "").split(':').any { it.trim().equals("y", true) }
        if (p.isEmpty()) return DkimKey(type, null, true, testing)
        return DkimKey(type, keyBits(type, p), false, testing)
    }

    /** Size of the public key in bits, when it can be read. */
    fun keyBits(type: String, base64: String): Int? = try {
        val bytes = java.util.Base64.getDecoder().decode(base64)
        when (type) {
            "ed25519" -> if (bytes.size == 32) 256 else null
            "rsa" -> {
                val key = java.security.KeyFactory.getInstance("RSA").generatePublic(java.security.spec.X509EncodedKeySpec(bytes))
                (key as? java.security.interfaces.RSAPublicKey)?.modulus?.bitLength()
            }
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    fun evaluate(selector: String, key: DkimKey): Finding {
        val title = "DKIM selector \"$selector\""
        val bits = key.bits
        return when {
            key.revoked -> Finding(Level.WARN, "$title: revoked", "The record has an empty key (p=), which means the key was withdrawn.", "Remove the record if the selector is no longer used.")
            key.keyType == "ed25519" -> Finding(Level.PASS, "$title: Ed25519 key", if (bits != null) "$bits-bit" else "Key could not be decoded")
            key.keyType != "rsa" -> Finding(Level.WARN, "$title: unknown key type ${key.keyType.take(20)}", "", "Use k=rsa (2048-bit) or k=ed25519.")
            bits == null -> Finding(Level.WARN, "$title: key could not be decoded", "The p= value is not a readable RSA public key.", "Publish the key again exactly as your mail provider gives it.")
            bits < 1024 -> Finding(Level.FAIL, "$title: RSA $bits-bit", "Keys under 1024 bits are ignored by receivers and can be broken.", "Replace with a 2048-bit key.")
            bits < 2048 -> Finding(Level.WARN, "$title: RSA $bits-bit", "1024-bit keys are still accepted but no longer recommended.", "Rotate to a 2048-bit key.")
            else -> Finding(Level.PASS, "$title: RSA $bits-bit", if (key.testing) "Marked as testing (t=y): receivers may ignore failures." else "")
        }
    }
}

// ── MTA-STS, TLS-RPT, BIMI ───────────────────────────────────────────────────────────────────────────────────

class MtaStsPolicy(val version: String, val mode: String, val mx: List<String>, val maxAge: Long?)

object MtaSts {
    fun isRecord(txt: String): Boolean = TagList.startsWithVersion(txt, "STSv1")

    fun policyUrl(domain: String): String = "https://mta-sts.$domain/.well-known/mta-sts.txt"

    fun parsePolicy(text: String): MtaStsPolicy {
        var version = ""; var mode = ""; var maxAge: Long? = null
        val mx = ArrayList<String>()
        for (raw in text.lineSequence().take(200)) {
            val colon = raw.indexOf(':')
            if (colon <= 0) continue
            val key = raw.substring(0, colon).trim().lowercase()
            val value = raw.substring(colon + 1).trim()
            when (key) {
                "version" -> version = value
                "mode" -> mode = value.lowercase()
                "max_age" -> maxAge = value.toLongOrNull()
                "mx" -> if (mx.size < 50) mx.add(value.lowercase().take(255))
            }
        }
        return MtaStsPolicy(version, mode, mx, maxAge)
    }

    /** [policyText] is the body of the policy file, or null when it could not be fetched ([policyProblem] says why). */
    fun evaluate(domain: String, txtRecords: List<String>, policyText: String?, policyProblem: String): List<Finding> {
        val out = ArrayList<Finding>()
        val records = txtRecords.filter { isRecord(it) }
        if (records.isEmpty()) {
            out += Finding(Level.INFO, "MTA-STS not set up", "Optional. It makes other mail servers insist on encrypted delivery to $domain.", "Publish TXT at _mta-sts.$domain (v=STSv1; id=<number>) and a policy file at ${policyUrl(domain)}.")
            return out
        }
        if (records.size > 1) out += Finding(Level.FAIL, "${records.size} MTA-STS records", "", "Keep exactly one TXT record at _mta-sts.$domain.")
        val id = TagList.parse(records[0])["id"]
        out += if (id.isNullOrBlank()) Finding(Level.FAIL, "MTA-STS record has no id", records[0].take(200), "Add id=<a value you change whenever the policy changes>.")
        else Finding(Level.PASS, "MTA-STS record found", "id=${id.take(40)}")
        if (policyText == null) {
            out += Finding(Level.FAIL, "MTA-STS policy file could not be read", policyProblem, "Serve the policy at ${policyUrl(domain)} over HTTPS with a valid certificate.")
            return out
        }
        val p = parsePolicy(policyText)
        if (!p.version.equals("STSv1", true)) out += Finding(Level.FAIL, "MTA-STS policy has no \"version: STSv1\" line", "", "Start the file with  version: STSv1")
        out += when (p.mode) {
            "enforce" -> Finding(Level.PASS, "MTA-STS mode: enforce", "Senders refuse to deliver without valid TLS.")
            "testing" -> Finding(Level.WARN, "MTA-STS mode: testing", "Failures are only reported.", "Switch to mode: enforce when the TLS reports are clean.")
            "none" -> Finding(Level.WARN, "MTA-STS mode: none", "The policy is switched off.", "Use mode: enforce.")
            else -> Finding(Level.FAIL, "MTA-STS policy has no valid mode", p.mode.take(40), "Add  mode: enforce  (or testing).")
        }
        if (p.mx.isEmpty() && p.mode != "none") out += Finding(Level.FAIL, "MTA-STS policy lists no mx hosts", "", "Add one  mx: <host>  line per mail server.")
        else if (p.mx.isNotEmpty()) out += Finding(Level.INFO, "MTA-STS mail servers", p.mx.take(8).joinToString())
        val age = p.maxAge
        out += when {
            age == null -> Finding(Level.FAIL, "MTA-STS policy has no max_age", "", "Add  max_age: 604800  (one week) or more.")
            age < 86_400 -> Finding(Level.WARN, "MTA-STS max_age is under one day", "$age seconds", "Use at least 604800 (one week).")
            else -> Finding(Level.PASS, "MTA-STS max_age", "$age seconds")
        }
        return out
    }
}

object MailExtras {
    fun tlsRpt(domain: String, txtRecords: List<String>): Finding {
        val r = txtRecords.firstOrNull { TagList.startsWithVersion(it, "TLSRPTv1") }
        return when {
            r == null -> Finding(Level.INFO, "TLS reporting (TLS-RPT) not set up", "Optional. Other mail servers would report TLS delivery problems to you.", "Publish TXT at _smtp._tls.$domain:  v=TLSRPTv1; rua=mailto:tlsrpt@$domain")
            TagList.parse(r)["rua"].isNullOrBlank() -> Finding(Level.FAIL, "TLS-RPT record has no rua address", r.take(200), "Add rua=mailto:address.")
            else -> Finding(Level.PASS, "TLS reporting (TLS-RPT)", r.take(200))
        }
    }

    fun bimi(domain: String, txtRecords: List<String>): Finding {
        val r = txtRecords.firstOrNull { TagList.startsWithVersion(it, "BIMI1") }
        return when {
            r == null -> Finding(Level.INFO, "BIMI not set up", "Optional. It shows your logo next to your mail in some mailboxes and needs DMARC at quarantine or reject.", "Publish TXT at default._bimi.$domain:  v=BIMI1; l=https://…/logo.svg")
            TagList.parse(r)["l"].isNullOrBlank() -> Finding(Level.WARN, "BIMI record has no logo address (l=)", r.take(200), "Add l=https://…/logo.svg (SVG Tiny PS).")
            else -> Finding(Level.PASS, "BIMI record", r.take(200))
        }
    }
}
