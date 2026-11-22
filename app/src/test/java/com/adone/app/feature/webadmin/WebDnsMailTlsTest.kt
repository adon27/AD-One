package com.adone.app.feature.webadmin

import com.adone.app.feature.webadmin.domain.CertInfo
import com.adone.app.feature.webadmin.domain.CertRules
import com.adone.app.feature.webadmin.domain.Dkim
import com.adone.app.feature.webadmin.domain.Dmarc
import com.adone.app.feature.webadmin.domain.Dns
import com.adone.app.feature.webadmin.domain.DnsSecurity
import com.adone.app.feature.webadmin.domain.DnsSecurityFacts
import com.adone.app.feature.webadmin.domain.Finding
import com.adone.app.feature.webadmin.domain.Level
import com.adone.app.feature.webadmin.domain.MailExtras
import com.adone.app.feature.webadmin.domain.MtaSts
import com.adone.app.feature.webadmin.domain.Probe
import com.adone.app.feature.webadmin.domain.Psi
import com.adone.app.feature.webadmin.domain.PsiParsed
import com.adone.app.feature.webadmin.domain.Rdap
import com.adone.app.feature.webadmin.domain.Spf
import com.adone.app.feature.webadmin.domain.TagList
import com.adone.app.feature.webadmin.domain.TlsFacts
import com.adone.app.feature.webadmin.domain.Uptime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.util.Base64

class WebDnsMailTlsTest {

    private fun List<Finding>.titled(prefix: String): Finding? = firstOrNull { it.title.startsWith(prefix) }
    private fun List<Finding>.problems(): List<Finding> = filter { it.level == Level.FAIL || it.level == Level.WARN }

    // ── DNS over HTTPS ───────────────────────────────────────────────────────────────────────────────────────

    @Test fun cloudflareAnswerIsParsed() {
        val json = """{"Status":0,"TC":false,"RD":true,"RA":true,"AD":true,"CD":false,"Question":[{"name":"example.com","type":16}],"Answer":[{"name":"Example.COM.","type":16,"TTL":300,"data":"\"v=spf1 -all\""},{"name":"example.com","type":16,"TTL":60,"data":"\"part one \" \"part two\""},{"name":"example.com","type":5,"TTL":60,"data":"target.example.net."}]}"""
        val a = Dns.parse(json)!!
        assertTrue(a.ok); assertTrue(a.ad); assertFalse(a.nxDomain); assertEquals(3, a.records.size)
        assertEquals("example.com", a.records[0].name); assertEquals(300L, a.records[0].ttl)
        assertEquals(2, a.of(Dns.TXT).size); assertEquals(1, a.of(Dns.CNAME).size)
        assertEquals("v=spf1 -all", Dns.txt(a.records[0].data))
        assertEquals(listOf("part one ", "part two"), Dns.txtStrings(a.records[1].data))
        assertEquals("part one part two", Dns.txt(a.records[1].data))
        assertEquals("target.example.net", Dns.hostData(a.records[2].data))
    }

    @Test fun googleStyleAndEscapedTxt() {
        assertEquals(listOf("v=spf1 include:_spf.google.com ~all"), Dns.txtStrings("v=spf1 include:_spf.google.com ~all"))
        assertEquals("a\"b", Dns.txt("\"a\\\"b\""))
        assertEquals("xAy", Dns.txt("\"x\\065y\""))
        assertEquals("unterminated", Dns.txt("\"unterminated"))
        assertEquals("", Dns.txt("\"\""))
    }

    @Test fun missingNamesAndGarbageAnswers() {
        val nx = Dns.parse("""{"Status":3,"AD":false,"Authority":[{"name":"com","type":6,"TTL":900,"data":"a.gtld-servers.net. nstld.verisign-grs.com. 1 2 3 4 5"}]}""")!!
        assertTrue(nx.nxDomain); assertFalse(nx.ok); assertFalse(nx.ad); assertTrue(nx.records.isEmpty())
        for (bad in listOf("", "<html>blocked</html>", "[]", "{", "{}", "null", "{\"Answer\":[]}", "[".repeat(10_000), "{\"a\":".repeat(500) + "1" + "}".repeat(500))) {
            assertNull(bad.take(20), Dns.parse(bad))
        }
        val odd = Dns.parse("""{"Status":0,"Answer":[{"name":"x","type":1,"TTL":1}, "junk", 7, {"type":"A","data":"1.2.3.4"}]}""")!!
        assertEquals(1, odd.records.size); assertEquals(0, odd.records[0].type)
    }

    @Test fun dnsHelpers() {
        assertEquals(10 to "mail.example.com", Dns.mx("10 Mail.Example.com."))
        assertNull(Dns.mx("garbage")); assertNull(Dns.mx("x y"))
        assertEquals("203.0.113", Dns.slash24("203.0.113.9")); assertNull(Dns.slash24("2001:db8::1"))
        assertEquals("https://cloudflare-dns.com/dns-query?name=example.com&type=16&do=1", Dns.queryUrl(Dns.CLOUDFLARE, "example.com.", Dns.TXT, true))
        assertEquals("https://dns.google/resolve?name=_dmarc.example.com&type=16", Dns.queryUrl(Dns.GOOGLE, "_dmarc.example.com", Dns.TXT))
        assertTrue(Dns.validName("example.com")); assertTrue(Dns.validName("_dmarc.example.co.in")); assertTrue(Dns.validName("selector1._domainkey.example.com."))
        for (bad in listOf("", ".", "a..b", "exa mple.com", "x".repeat(64) + ".com", "evil.com/?x=1", "a.com&type=255", "%{d}.x", "a".repeat(254))) assertFalse(bad, Dns.validName(bad))
        assertEquals("CAA", Dns.typeName(257)); assertEquals("TYPE999", Dns.typeName(999))
    }

    private fun dnsFacts(
        caa: List<String> = listOf("0 issue \"letsencrypt.org\""), validated: Boolean = true, dnskey: Boolean = true, ds: Boolean = true,
        ns: List<String> = listOf("ns1.dns-a.net", "ns2.dns-b.org"), ips: Map<String, List<String>> = mapOf("ns1.dns-a.net" to listOf("192.0.2.1"), "ns2.dns-b.org" to listOf("198.51.100.1")),
        cnames: List<Triple<String, String, Boolean?>> = listOf(Triple("www.example.com", "example.com", true)), wildcard: Boolean? = false,
    ) = DnsSecurityFacts("example.com", caa, if (caa.isEmpty()) "" else "example.com", validated, dnskey, ds, ns, ips, cnames, wildcard)

    @Test fun dnsSecurityRules() {
        assertTrue(DnsSecurity.evaluate(dnsFacts()).problems().isEmpty())
        val bad = DnsSecurity.evaluate(dnsFacts(caa = emptyList(), validated = false, dnskey = false, ds = false, ns = listOf("ns1.only.net"), ips = emptyMap(),
            cnames = listOf(Triple("shop.example.com", "gone.cloudhost.example", false), Triple("x.example.com", "y.example.net", null)), wildcard = true))
        assertEquals(Level.WARN, bad.titled("No CAA record")!!.level)
        assertEquals(Level.WARN, bad.titled("DNSSEC not enabled")!!.level)
        assertEquals(Level.FAIL, bad.titled("Only one name server")!!.level)
        assertEquals(Level.FAIL, bad.titled("Dangling CNAME: shop.example.com")!!.level)
        assertEquals(Level.INFO, bad.titled("CNAME target could not be checked")!!.level)
        assertEquals(Level.WARN, bad.titled("Wildcard record present")!!.level)
        assertTrue(bad.problems().all { it.fix.isNotBlank() })
        assertNotNull(bad.titled("Zone transfer (AXFR) is not tested"))
        assertEquals(Level.WARN, DnsSecurity.evaluate(dnsFacts(validated = false, ds = false)).titled("DNSSEC keys published but not linked")!!.level)
        assertEquals(Level.FAIL, DnsSecurity.evaluate(dnsFacts(validated = false)).titled("DNSSEC present but the answer was not validated")!!.level)
        val oneNet = DnsSecurity.evaluate(dnsFacts(ips = mapOf("ns1.dns-a.net" to listOf("192.0.2.1"), "ns2.dns-b.org" to listOf("192.0.2.77"))))
        assertEquals(Level.WARN, oneNet.titled("All name servers are on one network")!!.level)
        val oneProvider = DnsSecurity.evaluate(dnsFacts(ns = listOf("ns1.dns-a.net", "ns2.dns-a.net"), ips = mapOf("ns1.dns-a.net" to listOf("192.0.2.1"), "ns2.dns-a.net" to listOf("198.51.100.1"))))
        assertEquals(Level.INFO, oneProvider.titled("All name servers belong to one provider")!!.level)
        assertNull(DnsSecurity.evaluate(dnsFacts(wildcard = null)).titled("Wildcard")); assertNull(DnsSecurity.evaluate(dnsFacts(wildcard = null)).titled("No wildcard"))
    }

    // ── SPF ──────────────────────────────────────────────────────────────────────────────────────────────────

    private fun spf(record: String, zone: Map<String, List<String>?> = emptyMap(), calls: MutableList<String> = ArrayList()) =
        Spf.evaluate("example.com", listOf(listOf(record))) { name -> calls.add(name); zone[name] }

    @Test fun spfParsing() {
        val r = Spf.parse("v=spf1 ip4:192.0.2.0/24 ip6:2001:db8::/32 include:_spf.google.com a/24 mx:mail.example.com ?exists:%{i}.bl.example ~all exp=explain.example.com")
        assertEquals(listOf("ip4", "ip6", "include", "a", "mx", "exists", "all", "exp"), r.terms.map { it.name })
        assertEquals("192.0.2.0/24", r.terms[0].value); assertEquals("2001:db8::/32", r.terms[1].value); assertEquals("_spf.google.com", r.terms[2].value)
        assertEquals("/24", r.terms[3].value); assertEquals("mail.example.com", r.terms[4].value); assertEquals('?', r.terms[5].qualifier)
        assertEquals('~', r.all!!.qualifier); assertTrue(r.terms.last().modifier); assertNull(r.redirect)
        assertEquals("_spf.example.net", Spf.parse("v=spf1 redirect=_spf.example.net").redirect)
        assertTrue(Spf.isSpf("v=spf1 -all")); assertTrue(Spf.isSpf("V=SPF1 -all")); assertTrue(Spf.isSpf(" v=spf1 ")); assertFalse(Spf.isSpf("v=spf10 -all")); assertFalse(Spf.isSpf("spf2.0/pra"))
        assertTrue(Spf.parse("v=spf1").terms.isEmpty()); assertTrue(Spf.parse("").terms.isEmpty())
    }

    @Test fun spfSimpleRecordPasses() {
        val r = spf("v=spf1 include:_spf.example.net -all", mapOf("_spf.example.net" to listOf("unrelated", "v=spf1 ip4:192.0.2.1 -all")))
        assertEquals(1, r.lookups); assertEquals("v=spf1 include:_spf.example.net -all", r.record)
        assertTrue(r.findings.joinToString { it.title }, r.findings.problems().isEmpty())
        assertEquals(Level.PASS, r.findings.titled("SPF ends with -all")!!.level)
        assertEquals(Level.PASS, r.findings.titled("SPF uses 1 of 10 DNS lookups")!!.level)
        assertEquals(listOf("example.com", "  include _spf.example.net"), r.tree)
    }

    @Test fun spfLookupsAreCountedThroughNestedIncludes() {
        val zone = mapOf(
            "a.test" to listOf("v=spf1 include:b.test a -all"),
            "b.test" to listOf("v=spf1 exists:%{i}.x.test -all"),
        )
        assertEquals(5, spf("v=spf1 include:a.test mx -all", zone).lookups)
        assertEquals(1, spf("v=spf1 redirect=_spf.example.net", mapOf("_spf.example.net" to listOf("v=spf1 ip4:192.0.2.1 -all"))).lookups)
        assertEquals(0, spf("v=spf1 ip4:192.0.2.1 ip6:2001:db8::1 -all").lookups)
        assertEquals(1, spf("v=spf1 ptr -all").lookups)
    }

    @Test fun spfOverTheLimitFails() {
        val zone = (1..12).associate { "s$it.example.net" to listOf("v=spf1 -all") }
        fun record(n: Int) = "v=spf1 " + (1..n).joinToString(" ") { "include:s$it.example.net" } + " -all"
        assertEquals(Level.FAIL, spf(record(11), zone).findings.titled("SPF needs 11 DNS lookups (limit 10)")!!.level)
        assertEquals(Level.WARN, spf(record(10), zone).findings.titled("SPF uses 10 of 10 DNS lookups")!!.level)
        assertEquals(Level.PASS, spf(record(8), zone).findings.titled("SPF uses 8 of 10 DNS lookups")!!.level)
    }

    @Test fun spfDangerousEndings() {
        assertEquals(Level.FAIL, spf("v=spf1 +all").findings.titled("SPF ends with +all")!!.level)
        assertEquals(Level.FAIL, spf("v=spf1 all").findings.titled("SPF ends with +all")!!.level)
        assertEquals(Level.WARN, spf("v=spf1 ?all").findings.titled("SPF ends with ?all")!!.level)
        assertEquals(Level.PASS, spf("v=spf1 ~all").findings.titled("SPF ends with ~all")!!.level)
        assertEquals(Level.WARN, spf("v=spf1 ip4:192.0.2.1").findings.titled("SPF has no \"all\" and no redirect")!!.level)
        assertNull(spf("v=spf1 redirect=_spf.example.net", mapOf("_spf.example.net" to listOf("v=spf1 -all"))).findings.titled("SPF has no"))
        assertEquals(Level.WARN, spf("v=spf1 -all include:late.example.net").findings.titled("Mechanisms after \"all\" are ignored")!!.level)
        assertEquals(0, spf("v=spf1 -all include:late.example.net").lookups)
        assertEquals(Level.WARN, spf("v=spf1 ptr -all").findings.titled("SPF uses the \"ptr\" mechanism")!!.level)
        assertEquals(Level.FAIL, spf("v=spf1 foo:bar ipv4:192.0.2.1 -all").findings.titled("Unknown SPF mechanism")!!.level)
    }

    @Test fun spfMissingMultipleAndBrokenIncludes() {
        val none = Spf.evaluate("example.com", listOf(listOf("google-site-verification=abc"))) { null }
        assertNull(none.record); assertEquals(Level.FAIL, none.findings.single().level); assertTrue(none.findings.single().title.startsWith("No SPF record"))
        assertNull(Spf.evaluate("example.com", emptyList()) { null }.record)
        val two = Spf.evaluate("example.com", listOf(listOf("v=spf1 -all"), listOf("v=spf1 ~all"))) { null }
        assertEquals(Level.FAIL, two.findings.titled("2 SPF records")!!.level)
        assertEquals(Level.FAIL, spf("v=spf1 include:nospf.example.net -all", mapOf("nospf.example.net" to listOf("hello"))).findings.titled("SPF include target has no SPF record")!!.level)
        assertEquals(Level.FAIL, spf("v=spf1 include:bad_name!.example -all").findings.titled("SPF include has an invalid domain")!!.level)
        val unknown = spf("v=spf1 include:down.example.net -all", mapOf("down.example.net" to null))
        assertTrue(unknown.findings.titled("SPF uses 1 of 10 DNS lookups")!!.detail.contains("could not be followed"))
    }

    @Test fun spfLoopsMacrosAndFloodsAreBounded() {
        val calls = ArrayList<String>()
        val loop = spf("v=spf1 include:a.test -all", mapOf("a.test" to listOf("v=spf1 include:b.test -all"), "b.test" to listOf("v=spf1 include:a.test include:example.com -all")), calls)
        assertEquals(2, loop.findings.count { it.title == "SPF include loop" })
        assertEquals(listOf("a.test", "b.test"), calls)

        calls.clear()
        assertEquals(1, spf("v=spf1 include:%{d}._spf.example.net -all", emptyMap(), calls).lookups)
        assertTrue("a macro target is never looked up", calls.isEmpty())

        calls.clear()
        val chain = (1..40).associate { "d$it.test" to listOf("v=spf1 include:d${it + 1}.test -all") }
        spf("v=spf1 include:d1.test -all", chain, calls)
        assertEquals("depth stops at ${Spf.MAX_DEPTH}", Spf.MAX_DEPTH, calls.size)

        calls.clear()
        val wide = (1..60).associate { "w$it.test" to listOf("v=spf1 -all") }
        spf("v=spf1 " + (1..60).joinToString(" ") { "include:w$it.test" } + " -all", wide, calls)
        assertEquals(Spf.MAX_FETCHES, calls.size)
    }

    @Test fun spfStringLengths() {
        val single = Spf.evaluate("example.com", listOf(listOf("v=spf1 " + "ip4:192.0.2.1 ".repeat(20) + "-all"))) { null }
        assertEquals(Level.INFO, single.findings.titled("SPF record is 291 characters long")!!.level)
        val split = Spf.evaluate("example.com", listOf(listOf("v=spf1 " + "ip4:192.0.2.1 ".repeat(21), "-all"))) { null }
        assertEquals(Level.FAIL, split.findings.titled("An SPF string is longer than 255 characters")!!.level)
        val fine = Spf.evaluate("example.com", listOf(listOf("v=spf1 " + "ip4:192.0.2.1 ".repeat(10), "ip4:192.0.2.2 ".repeat(10) + "-all"))) { null }
        assertNull(fine.findings.titled("An SPF string")); assertNull(fine.findings.titled("SPF record is 2"))
        val large = Spf.evaluate("example.com", listOf(listOf("v=spf1 " + "ip4:192.0.2.1 ".repeat(17), "ip4:192.0.2.2 ".repeat(17) + "-all"))) { null }
        assertEquals(Level.WARN, large.findings.titled("SPF record is large")!!.level)
    }

    // ── DMARC ────────────────────────────────────────────────────────────────────────────────────────────────

    private fun dmarc(vararg records: String) = Dmarc.evaluate("example.com", records.toList())

    @Test fun dmarcPolicies() {
        val strict = dmarc("v=DMARC1; p=reject; rua=mailto:d@example.com,mailto:x@reports.example; pct=100; adkim=s; aspf=r")
        assertTrue(strict.joinToString { it.title }, strict.problems().isEmpty())
        assertEquals(Level.PASS, strict.titled("Policy: reject")!!.level)
        assertEquals(Level.INFO, strict.titled("DKIM alignment: strict")!!.level); assertEquals(Level.INFO, strict.titled("SPF alignment: relaxed")!!.level)
        val none = dmarc("unrelated txt", "v=DMARC1; p=none; rua=mailto:d@example.com")
        assertEquals(Level.WARN, none.titled("Policy: none")!!.level); assertTrue(none.titled("Policy: none")!!.detail.contains("still delivered"))
        assertEquals(Level.PASS, dmarc("v=DMARC1;p=quarantine;rua=mailto:d@example.com").titled("Policy: quarantine")!!.level)
        assertTrue(Dmarc.explain("QUARANTINE").contains("spam")); assertTrue(Dmarc.explain("reject").contains("refused")); assertTrue(Dmarc.explain("maybe").contains("not a valid"))
    }

    @Test fun dmarcProblems() {
        assertEquals("No DMARC record", dmarc().single().title); assertEquals(Level.FAIL, dmarc("v=spf1 -all").single().level)
        assertEquals(Level.FAIL, dmarc("v=DMARC1; p=reject", "v=DMARC1; p=none").titled("2 DMARC records")!!.level)
        assertEquals(Level.FAIL, dmarc("v=DMARC1; rua=mailto:a@example.com").titled("DMARC has no policy")!!.level)
        assertEquals(Level.FAIL, dmarc("v=DMARC1; p=block").titled("Invalid DMARC policy")!!.level)
        assertEquals(Level.WARN, dmarc("v=DMARC1; p=reject").titled("No aggregate report address")!!.level)
        assertEquals(Level.WARN, dmarc("v=DMARC1; p=reject; rua=https://example.com/r").titled("rua should be mailto")!!.level)
        assertEquals(Level.WARN, dmarc("v=DMARC1; p=reject; pct=50").titled("Policy applies to only 50% of mail")!!.level)
        assertEquals(Level.FAIL, dmarc("v=DMARC1; p=reject; pct=abc").titled("Invalid pct value")!!.level)
        assertEquals(Level.WARN, dmarc("v=DMARC1;p=quarantine;sp=none").titled("Subdomain policy: none")!!.level)
        assertEquals(Level.INFO, dmarc("v=DMARC1;p=none;sp=none").titled("Subdomain policy: none")!!.level)
        assertEquals(Level.FAIL, dmarc("v=DMARC1; p=reject; adkim=x").titled("Invalid adkim value")!!.level)
        assertTrue(Dmarc.isDmarc("v = DMARC1 ; p=none")); assertTrue(Dmarc.isDmarc("V=dmarc1")); assertFalse(Dmarc.isDmarc("p=none; v=DMARC1")); assertFalse(Dmarc.isDmarc("v=DMARC2; p=none")); assertFalse(Dmarc.isDmarc(""))
    }

    @Test fun tagLists() {
        assertEquals(mapOf("v" to "DKIM1", "k" to "rsa", "p" to "AB=CD"), TagList.parse("v=DKIM1; K=rsa ; p=AB=CD; ; novalue; k=dup;=x"))
        assertTrue(TagList.parse("").isEmpty()); assertTrue(TagList.parse(";;;").isEmpty())
    }

    // ── DKIM ─────────────────────────────────────────────────────────────────────────────────────────────────

    private fun rsaKey(bits: Int): String = Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair().public.encoded)

    @Test fun dkimKeyLengths() {
        val strong = Dkim.parse("v=DKIM1; k=rsa; p=" + rsaKey(2048))!!
        assertEquals("rsa", strong.keyType); assertEquals(2048, strong.bits); assertFalse(strong.revoked); assertFalse(strong.testing)
        assertEquals(Level.PASS, Dkim.evaluate("s1", strong).level)
        // The key is often published split over several strings, which arrive joined with stray spaces.
        val spaced = rsaKey(1024).chunked(40).joinToString(" ")
        val old = Dkim.parse("k=rsa; t=y:s; p=$spaced")!!
        assertEquals(1024, old.bits); assertTrue(old.testing); assertEquals(Level.WARN, Dkim.evaluate("s1", old).level)
        assertEquals(Level.FAIL, Dkim.evaluate("s1", Dkim.parse("v=DKIM1; p=" + rsaKey(512))!!).level)
        val ed = Dkim.parse("v=DKIM1; k=ed25519; p=" + Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))!!
        assertEquals(256, ed.bits); assertEquals(Level.PASS, Dkim.evaluate("s1", ed).level)
    }

    @Test fun dkimOddRecords() {
        val revoked = Dkim.parse("v=DKIM1; k=rsa; p=")!!
        assertTrue(revoked.revoked); assertTrue(Dkim.evaluate("old", revoked).title.contains("revoked"))
        val garbage = Dkim.parse("v=DKIM1; p=!!!not-base64!!!")!!
        assertNull(garbage.bits); assertEquals(Level.WARN, Dkim.evaluate("s", garbage).level)
        assertNull(Dkim.parse("v=DKIM1; p=AAAA")!!.bits)
        assertEquals(Level.WARN, Dkim.evaluate("s", Dkim.parse("v=DKIM1; k=dsa; p=AAAA")!!).level)
        assertNull(Dkim.parse("hello world")); assertNull(Dkim.parse("v=spf1 -all")); assertNull(Dkim.parse(""))
        val selectors = Dkim.selectors("Mail2, bad selector!, default;k1")
        assertEquals("mail2", selectors.first()); assertFalse(selectors.contains("selector!")); assertEquals(1, selectors.count { it == "default" }); assertEquals(1, selectors.count { it == "k1" })
        assertTrue(selectors.containsAll(Dkim.COMMON_SELECTORS)); assertTrue(selectors.size <= 20)
        assertEquals(Dkim.COMMON_SELECTORS, Dkim.selectors(""))
        assertTrue(Dkim.selectors((1..100).joinToString(",") { "sel$it" }).size <= 20)
    }

    // ── MTA-STS, TLS-RPT, BIMI ───────────────────────────────────────────────────────────────────────────────

    @Test fun mtaSts() {
        val policy = "version: STSv1\r\nmode: enforce\r\nmx: mail.example.com\r\nmx: *.example.net\r\nmax_age: 604800\r\n"
        val p = MtaSts.parsePolicy(policy)
        assertEquals("STSv1", p.version); assertEquals("enforce", p.mode); assertEquals(listOf("mail.example.com", "*.example.net"), p.mx); assertEquals(604800L, p.maxAge)
        val good = MtaSts.evaluate("example.com", listOf("v=STSv1; id=20240101T000000"), policy, "")
        assertTrue(good.joinToString { it.title }, good.problems().isEmpty()); assertEquals(Level.PASS, good.titled("MTA-STS mode: enforce")!!.level)
        assertEquals(Level.INFO, MtaSts.evaluate("example.com", listOf("unrelated"), null, "").single().level)
        assertEquals(Level.FAIL, MtaSts.evaluate("example.com", listOf("v=STSv1; id=1"), null, "HTTP 404").titled("MTA-STS policy file could not be read")!!.level)
        assertEquals(Level.WARN, MtaSts.evaluate("example.com", listOf("v=STSv1; id=1"), policy.replace("enforce", "testing"), "").titled("MTA-STS mode: testing")!!.level)
        val broken = MtaSts.evaluate("example.com", listOf("v=STSv1"), "<html>not a policy</html>", "")
        assertEquals(Level.FAIL, broken.titled("MTA-STS record has no id")!!.level); assertEquals(Level.FAIL, broken.titled("MTA-STS policy has no valid mode")!!.level)
        assertEquals(Level.FAIL, broken.titled("MTA-STS policy has no max_age")!!.level); assertEquals(Level.FAIL, broken.titled("MTA-STS policy lists no mx hosts")!!.level)
        assertEquals("https://mta-sts.example.com/.well-known/mta-sts.txt", MtaSts.policyUrl("example.com"))
        assertTrue(MtaSts.parsePolicy("mx: a\n".repeat(10_000)).mx.size <= 50)
    }

    @Test fun tlsRptAndBimi() {
        assertEquals(Level.PASS, MailExtras.tlsRpt("example.com", listOf("v=TLSRPTv1; rua=mailto:tls@example.com")).level)
        assertEquals(Level.FAIL, MailExtras.tlsRpt("example.com", listOf("v=TLSRPTv1;")).level)
        assertEquals(Level.INFO, MailExtras.tlsRpt("example.com", emptyList()).level)
        assertEquals(Level.PASS, MailExtras.bimi("example.com", listOf("v=BIMI1; l=https://example.com/logo.svg; a=")).level)
        assertEquals(Level.WARN, MailExtras.bimi("example.com", listOf("v=BIMI1; l=")).level)
        assertEquals(Level.INFO, MailExtras.bimi("example.com", listOf("v=spf1 -all")).level)
    }

    // ── Certificates ─────────────────────────────────────────────────────────────────────────────────────────

    private val now = 1_700_000_000_000L
    private fun cert(cn: String, issuer: String, sans: List<String> = listOf(cn), from: Long = now - 30 * Uptime.DAY, until: Long = now + 60 * Uptime.DAY, sig: String = "SHA256withRSA", type: String = "RSA", bits: Int = 2048) =
        CertInfo("CN=$cn", "CN=$issuer", sans, from, until, sig, type, bits, "AA:BB")
    private val modern = linkedMapOf("TLSv1.3" to Probe.ACCEPTED, "TLSv1.2" to Probe.ACCEPTED, "TLSv1.1" to Probe.REJECTED, "TLSv1" to Probe.REJECTED)
    private val intermediate = cert("R3", "Root", sans = emptyList())
    private fun facts(chain: List<CertInfo> = listOf(cert("example.com", "R3"), intermediate), trusted: Boolean? = true, probes: Map<String, Probe> = modern, hsts: Long? = null, host: String = "example.com") =
        TlsFacts(host, chain, trusted, if (trusted == false) "No trusted root certificate was found for this chain." else "", "TLSv1.3", "TLS_AES_128_GCM_SHA256", probes, hsts, now)

    @Test fun hostNameMatching() {
        assertTrue(CertRules.matchName("*.example.com", "www.example.com")); assertTrue(CertRules.matchName("EXAMPLE.com.", "example.COM"))
        assertFalse(CertRules.matchName("*.example.com", "example.com")); assertFalse(CertRules.matchName("*.example.com", "a.b.example.com"))
        assertFalse(CertRules.matchName("*.com", "example.com")); assertFalse(CertRules.matchName("w*.example.com", "www.example.com")); assertFalse(CertRules.matchName("*.*.example.com", "a.b.example.com"))
        assertFalse(CertRules.matchName("", "example.com")); assertFalse(CertRules.matchName("example.com", "example.org"))
        assertTrue(CertRules.hostMatches("192.0.2.7", cert("x", "R3", sans = listOf("192.0.2.7"))))
        assertFalse("the common name is ignored when SANs exist", CertRules.hostMatches("example.com", cert("example.com", "R3", sans = listOf("other.example"))))
        assertTrue(CertRules.hostMatches("example.com", cert("example.com", "R3", sans = emptyList())))
        assertEquals("example.com", CertRules.commonName("O=Example Ltd,CN=example.com,C=IN")); assertNull(CertRules.commonName("O=Example"))
    }

    @Test fun healthyCertificateGetsTopGrades() {
        assertTrue(CertRules.evaluate(facts()).joinToString { it.title }, CertRules.evaluate(facts()).problems().isEmpty())
        assertEquals("A", CertRules.grade(facts()).letter)
        assertEquals("A+", CertRules.grade(facts(hsts = 31_536_000)).letter)
        val shortHsts = CertRules.grade(facts(hsts = 300))
        assertEquals("A", shortHsts.letter); assertTrue(shortHsts.reasons.first().contains("HSTS under six months"))
        assertEquals("A", CertRules.grade(facts(chain = listOf(cert("example.com", "Root")), trusted = true)).letter)
        // A root's own SHA-1 signature is not relied upon.
        assertEquals("A", CertRules.grade(facts(chain = listOf(cert("example.com", "Root"), cert("Root", "Root", sans = emptyList(), sig = "SHA1withRSA")))).letter)
        assertEquals("A", CertRules.grade(facts(chain = listOf(cert("example.com", "R3", type = "EC", bits = 256), intermediate))).letter)
    }

    @Test fun fatalCertificateProblemsGradeF() {
        fun fatal(f: TlsFacts, reason: String, title: String) {
            val g = CertRules.grade(f)
            assertEquals(reason, "F", g.letter); assertTrue(g.reasons.toString(), g.reasons.contains(reason))
            assertEquals(title, Level.FAIL, CertRules.evaluate(f).titled(title)!!.level)
        }
        fatal(facts(chain = listOf(cert("example.com", "R3", until = now - 2 * Uptime.DAY), intermediate)), "certificate expired", "Certificate expired")
        fatal(facts(chain = listOf(cert("example.com", "R3", from = now + Uptime.DAY), intermediate)), "certificate not yet valid", "Certificate is not valid yet")
        fatal(facts(host = "other.example"), "host name mismatch", "Certificate does not match other.example")
        fatal(facts(chain = listOf(cert("example.com", "example.com")), trusted = false), "self-signed", "Self-signed certificate")
        fatal(facts(trusted = false), "chain not trusted", "Chain is not trusted by this phone")
        fatal(facts(chain = listOf(cert("example.com", "R3", sig = "SHA1withRSA"), intermediate)), "weak signature or key", "Certificate uses a weak signature")
        fatal(facts(chain = listOf(cert("example.com", "R3", sig = "MD5withRSA"), intermediate)), "weak signature or key", "Certificate uses a weak signature")
        fatal(facts(chain = listOf(cert("example.com", "R3", bits = 1024), intermediate)), "weak signature or key", "Certificate has a weak key")
        fatal(facts(chain = listOf(cert("example.com", "R3"), cert("R3", "Root", sans = emptyList(), bits = 1024))), "weak signature or key", "Chain certificate 2 has a weak key")
        assertEquals("F", CertRules.grade(facts(chain = emptyList())).letter)
        assertEquals(Level.FAIL, CertRules.evaluate(facts(chain = emptyList())).single().level)
        assertEquals(Level.FAIL, CertRules.evaluate(facts(chain = listOf(cert("example.com", "R3", sans = emptyList()), intermediate))).titled("Certificate has no Subject Alternative Name")!!.level)
    }

    @Test fun protocolAndChainWeaknessesCapTheGrade() {
        val oldTls = CertRules.grade(facts(probes = modern + ("TLSv1" to Probe.ACCEPTED), hsts = 31_536_000))
        assertEquals("C", oldTls.letter); assertTrue(oldTls.reasons.first().contains("TLSv1 accepted"))
        assertEquals(Level.FAIL, CertRules.evaluate(facts(probes = modern + ("TLSv1.1" to Probe.ACCEPTED))).titled("TLSv1.1 is accepted")!!.level)
        assertEquals("B", CertRules.grade(facts(probes = modern + ("TLSv1.3" to Probe.REJECTED))).letter)
        assertEquals(Level.WARN, CertRules.evaluate(facts(probes = modern + ("TLSv1.3" to Probe.REJECTED))).titled("TLSv1.3 is not accepted")!!.level)
        val disorder = facts(chain = listOf(cert("example.com", "R3"), cert("Unrelated", "Root", sans = emptyList())))
        assertEquals("B", CertRules.grade(disorder).letter); assertEquals(Level.WARN, CertRules.evaluate(disorder).titled("Chain is out of order")!!.level)
        val alone = facts(chain = listOf(cert("example.com", "R3")), trusted = null)
        assertEquals("B", CertRules.grade(alone).letter); assertEquals(Level.FAIL, CertRules.evaluate(alone).titled("Chain is incomplete")!!.level)
        val soon = facts(chain = listOf(cert("example.com", "R3", until = now + 10 * Uptime.DAY), intermediate))
        assertEquals("B", CertRules.grade(soon).letter); assertEquals(Level.WARN, CertRules.evaluate(soon).titled("Certificate expires in 10 days")!!.level)
        assertEquals(Level.FAIL, CertRules.evaluate(facts(chain = listOf(cert("example.com", "R3", until = now + 3 * Uptime.DAY), intermediate))).titled("Certificate expires in 3 days")!!.level)
    }

    @Test fun untestedProtocolsAreReportedNotGuessed() {
        val f = facts(probes = modern + ("TLSv1.1" to Probe.UNTESTED) + ("TLSv1" to Probe.UNTESTED), hsts = 31_536_000)
        val g = CertRules.grade(f)
        assertEquals("A+", g.letter); assertEquals(2, g.reasons.count { it.contains("could not be tested") })
        val findings = CertRules.evaluate(f)
        assertEquals(Level.INFO, findings.titled("TLSv1: could not test")!!.level); assertEquals(Level.INFO, findings.titled("TLSv1.1: could not test")!!.level)
        assertNull(findings.titled("TLSv1 is")); assertNull(findings.titled("TLSv1.1 is"))
    }

    // ── RDAP ─────────────────────────────────────────────────────────────────────────────────────────────────

    private val rdapJson = """{"objectClassName":"domain","handle":"2336799_DOMAIN_COM-VRSN","ldhName":"EXAMPLE.COM",
        "status":["client delete prohibited","client transfer prohibited","client update prohibited"],
        "entities":[{"objectClassName":"entity","handle":"292","roles":["abuse"],"vcardArray":["vcard",[["fn",{},"text","Abuse Desk"]]]},
                    {"objectClassName":"entity","handle":"376","roles":["registrar"],"vcardArray":["vcard",[["version",{},"text","4.0"],["fn",{},"text","Example Registrar, Inc."]]]}],
        "events":[{"eventAction":"registration","eventDate":"1995-08-14T04:00:00Z"},{"eventAction":"expiration","eventDate":"2027-08-13T04:00:00Z"},
                  {"eventAction":"last changed","eventDate":"2025-08-14T07:01:39Z"},{"eventAction":"last update of RDAP database","eventDate":"2026-11-01T00:00:00Z"}],
        "nameservers":[{"objectClassName":"nameserver","ldhName":"A.IANA-SERVERS.NET"},{"objectClassName":"nameserver","ldhName":"B.IANA-SERVERS.NET."}]}"""

    @Test fun rdapRecordIsParsed() {
        val info = Rdap.parse(rdapJson)!!
        assertEquals("example.com", info.domain); assertEquals("Example Registrar, Inc.", info.registrar)
        assertEquals(java.time.Instant.parse("1995-08-14T04:00:00Z").toEpochMilli(), info.created)
        assertEquals(java.time.Instant.parse("2027-08-13T04:00:00Z").toEpochMilli(), info.expires)
        assertEquals(java.time.Instant.parse("2025-08-14T07:01:39Z").toEpochMilli(), info.updated)
        assertEquals(listOf("a.iana-servers.net", "b.iana-servers.net"), info.nameServers); assertEquals(3, info.statuses.size)
        assertEquals("https://rdap.org/domain/example.co.in", Rdap.url("Example.CO.IN"))
    }

    @Test fun rdapDatesAndGarbage() {
        val z = java.time.Instant.parse("2026-08-13T04:00:00Z").toEpochMilli()
        assertEquals(z, Rdap.parseDate("2026-08-13T04:00:00Z")); assertEquals(z, Rdap.parseDate("2026-08-13T09:30:00+05:30")); assertEquals(z, Rdap.parseDate(" 2026-08-13T04:00:00 "))
        assertEquals(java.time.Instant.parse("2026-08-13T00:00:00Z").toEpochMilli(), Rdap.parseDate("2026-08-13"))
        assertEquals(0L, Rdap.parseDate("next tuesday")); assertEquals(0L, Rdap.parseDate(""))
        for (bad in listOf("", "<html>404</html>", "{}", "[]", "{\"errorCode\":404,\"title\":\"Not Found\"}", "{".repeat(5000))) assertNull(bad.take(20), Rdap.parse(bad))
        val sparse = Rdap.parse("{\"ldhName\":\"x.test\",\"events\":[\"junk\",{\"eventAction\":\"expiration\",\"eventDate\":\"soon\"}],\"entities\":[{\"roles\":[\"registrar\"],\"handle\":\"1234\"}],\"nameservers\":[7,{}]}")!!
        assertEquals(0L, sparse.expires); assertEquals("1234", sparse.registrar); assertTrue(sparse.nameServers.isEmpty())
    }

    @Test fun rdapFindings() {
        val base = Rdap.parse(rdapJson)!!
        fun at(days: Int) = Rdap.findings(base.copy(expires = now + days * Uptime.DAY + Uptime.HOUR), now)
        assertEquals(Level.PASS, at(200).first().level); assertEquals(Level.WARN, at(10).first().level); assertEquals(Level.FAIL, at(-3).first().level)
        assertEquals(Level.PASS, at(200).titled("Transfer lock is on")!!.level)
        assertEquals(Level.WARN, Rdap.findings(base.copy(statuses = listOf("active")), now).titled("Transfer lock is not on")!!.level)
        assertEquals(Level.FAIL, Rdap.findings(base.copy(statuses = listOf("client hold")), now).titled("Domain has a problem status")!!.level)
        assertEquals(Level.INFO, Rdap.findings(base.copy(expires = 0), now).first().level)
    }

    // ── PageSpeed Insights ───────────────────────────────────────────────────────────────────────────────────

    private val lighthouse = """"lighthouseResult":{"categories":{"performance":{"score":0.87}},"audits":{
        "largest-contentful-paint":{"title":"Largest Contentful Paint","numericValue":3100.5,"score":0.6},
        "first-contentful-paint":{"numericValue":1500,"score":0.9},
        "cumulative-layout-shift":{"numericValue":0.02,"score":1},
        "total-blocking-time":{"numericValue":350,"score":0.5},
        "server-response-time":{"numericValue":420,"score":1},
        "unused-javascript":{"title":"Reduce unused JavaScript","score":0.4,"displayValue":"Potential savings of 120 KiB","details":{"type":"opportunity","overallSavingsMs":900}},
        "render-blocking-resources":{"title":"Eliminate render-blocking resources","score":0.2,"details":{"type":"opportunity","overallSavingsMs":1500}},
        "uses-text-compression":{"title":"Enable text compression","score":1,"details":{"type":"opportunity","overallSavingsMs":0}},
        "final-screenshot":{"title":"Final Screenshot","score":null,"details":{"type":"screenshot"}},
        "broken":"not an object"}}"""
    private val field = """"loadingExperience":{"metrics":{"LARGEST_CONTENTFUL_PAINT_MS":{"percentile":2100,"category":"FAST"},"INTERACTION_TO_NEXT_PAINT":{"percentile":250,"category":"AVERAGE"},"CUMULATIVE_LAYOUT_SHIFT_SCORE":{"percentile":30,"category":"SLOW"}}}"""

    @Test fun pageSpeedWithFieldData() {
        val r = (Psi.parse("{$field,$lighthouse}", "mobile") as PsiParsed.Ok).result
        assertEquals(87, r.score); assertTrue(r.hasFieldData); assertEquals("mobile", r.strategy)
        assertEquals(listOf("LCP", "INP", "CLS", "FCP", "TTFB"), r.vitals.map { it.key })
        assertEquals(listOf("2.1 s", "250 ms", "0.30", "1.5 s", "420 ms"), r.vitals.map { it.value })
        assertEquals(listOf(Level.PASS, Level.WARN, Level.FAIL, Level.PASS, Level.PASS), r.vitals.map { it.rating })
        assertEquals(listOf(true, true, true, false, false), r.vitals.map { it.field })
        assertEquals(listOf("Eliminate render-blocking resources", "Reduce unused JavaScript"), r.opportunities.map { it.first })
        assertTrue(r.opportunities[1].second.contains("120 KiB")); assertTrue(r.opportunities[0].second.contains("1.5 s"))
    }

    @Test fun pageSpeedLabOnlyIsLabelledAsLab() {
        val r = (Psi.parse("{$lighthouse}", "desktop") as PsiParsed.Ok).result
        assertFalse(r.hasFieldData); assertEquals("desktop", r.strategy); assertTrue(r.vitals.none { it.field })
        assertEquals(listOf("LCP", "TBT", "CLS", "FCP", "TTFB"), r.vitals.map { it.key })
        assertEquals("3.1 s", r.vitals[0].value); assertEquals(Level.WARN, r.vitals[0].rating); assertEquals("0.020", r.vitals[2].value)
        assertTrue("INP cannot come from a lab run", r.vitals[1].label.contains("lab stand-in for INP"))
    }

    @Test fun pageSpeedErrorsAndGarbage() {
        val quota = Psi.parse("""{"error":{"code":429,"message":"Quota exceeded for quota metric 'Queries' and limit 'Queries per day'","status":"RESOURCE_EXHAUSTED"}}""", "mobile") as PsiParsed.Failed
        assertTrue(quota.quota); assertEquals(Psi.QUOTA_MESSAGE, quota.message)
        val key = Psi.parse("""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}""", "mobile") as PsiParsed.Failed
        assertFalse(key.quota); assertTrue(key.message.contains("API key"))
        val unreachable = Psi.parse("""{"error":{"code":500,"message":"Lighthouse returned error: FAILED_DOCUMENT_REQUEST."}}""", "mobile") as PsiParsed.Failed
        assertTrue(unreachable.message.contains("could not load"))
        for (bad in listOf("", "not json", "[]", "{}", "{\"lighthouseResult\":{}}", "{\"lighthouseResult\":7}", "[".repeat(50_000))) assertTrue(bad.take(20), Psi.parse(bad, "mobile") is PsiParsed.Failed)
        val noScore = (Psi.parse("{\"lighthouseResult\":{\"audits\":{}}}", "mobile") as PsiParsed.Ok).result
        assertEquals(-1, noScore.score); assertTrue(noScore.vitals.isEmpty()); assertTrue(noScore.opportunities.isEmpty())
    }

    @Test fun pageSpeedUrlAndKey() {
        val url = Psi.url("https://example.com/a b?x=1&y=2", "mobile", "")
        assertTrue(url.startsWith("https://www.googleapis.com/pagespeedonline/v5/runPagespeed?url=https%3A%2F%2Fexample.com%2Fa+b%3Fx%3D1%26y%3D2&strategy=mobile&category=performance"))
        assertFalse(url.contains("key="))
        assertTrue(Psi.url("https://example.com/", "desktop", "AIzaSyA-1234567890abcdefghijklmnopqrstu").endsWith("&strategy=desktop&category=performance&key=AIzaSyA-1234567890abcdefghijklmnopqrstu"))
        assertTrue(Psi.url("https://example.com/", "tablet&x=1", "").contains("strategy=mobile"))
        assertTrue(Psi.validKey("")); assertTrue(Psi.validKey("AIzaSyA-1234567890abcdefghijklmnopqrstu"))
        assertFalse(Psi.validKey("short")); assertFalse(Psi.validKey("key with spaces 1234567890123456")); assertFalse(Psi.validKey("k".repeat(101))); assertFalse(Psi.validKey("abc&url=http://evil.example/1234"))
    }
}
