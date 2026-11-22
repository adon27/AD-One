package com.adone.app.feature.nettools

import com.adone.app.feature.nettools.domain.Dns
import com.adone.app.feature.nettools.domain.DnsAnswer
import com.adone.app.feature.nettools.domain.DnsResolver
import com.adone.app.feature.nettools.domain.DnsType
import com.adone.app.feature.nettools.domain.IpParse
import com.adone.app.feature.nettools.domain.NetParsed
import com.adone.app.feature.nettools.domain.Rdap
import com.adone.app.feature.nettools.domain.RdapInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LookupDomainTest {

    private fun dns(json: String): DnsAnswer = (Dns.parse(json) as NetParsed.Ok).value

    // ── DNS over HTTPS ──

    @Test fun cloudflareAnswer() {
        val a = dns(
            """{"Status":0,"TC":false,"RD":true,"RA":true,"AD":true,"CD":false,
               "Question":[{"name":"example.com","type":1}],
               "Answer":[{"name":"example.com","type":1,"TTL":300,"data":"93.184.215.14"},
                         {"name":"example.com","type":1,"TTL":300,"data":"93.184.215.15"}]}"""
        )
        assertEquals(0, a.status)
        assertEquals("OK", a.statusText)
        assertTrue(a.authenticated)
        assertFalse(a.truncated)
        assertEquals(2, a.records.size)
        assertEquals("example.com", a.records[0].name)
        assertEquals("A", a.records[0].type)
        assertEquals(300L, a.records[0].ttl)
        assertEquals("93.184.215.14", a.records[0].data)
    }

    @Test fun googleAnswerWithCnameChainAndTrailingDots() {
        val a = dns(
            """{"Status":0,"TC":false,"AD":false,"Question":[{"name":"www.example.org.","type":28}],
               "Answer":[{"name":"www.example.org.","type":5,"TTL":3600,"data":"edge.cdn.example.net."},
                         {"name":"edge.cdn.example.net.","type":28,"TTL":60,"data":"2001:db8::10"}],
               "Comment":"Response from 203.0.113.53."}"""
        )
        assertEquals(listOf("CNAME", "AAAA"), a.records.map { it.type })
        assertEquals("www.example.org", a.records[0].name)
        assertEquals("edge.cdn.example.net", a.records[0].data)
        assertEquals("2001:db8::10", a.records[1].data)
    }

    @Test fun nxdomainCarriesTheAuthority() {
        val a = dns(
            """{"Status":3,"TC":false,"Question":[{"name":"nosuch.example.com","type":1}],
               "Authority":[{"name":"example.com","type":6,"TTL":900,"data":"ns1.example.com. hostmaster.example.com. 2026112201 7200 3600 1209600 3600"}]}"""
        )
        assertEquals(3, a.status)
        assertTrue(a.statusText.contains("NXDOMAIN"))
        assertTrue(a.records.isEmpty())
        assertEquals("SOA", a.authority[0].type)
        assertEquals("Primary ns1.example.com · contact hostmaster.example.com · serial 2026112201 · refresh 7200 s · retry 3600 s · expire 1209600 s · minimum 3600 s", a.authority[0].data)
    }

    @Test fun recordDataIsMadeReadable() {
        assertEquals("v=spf1 include:_spf.example.com ~all", Dns.txt("\"v=spf1 include:_spf.example.com ~all\""))
        assertEquals("abcdef", Dns.txt("\"abc\" \"def\""))
        assertEquals("say \"hi\"", Dns.txt("\"say \\\"hi\\\"\""))
        assertEquals("unquoted text", Dns.txt("unquoted text"))
        assertEquals("", Dns.txt("\"\""))
        assertEquals("10 mail.example.com", Dns.pretty(15, "10 mail.example.com."))
        assertEquals("ns1.example.com", Dns.pretty(2, "ns1.example.com."))
        assertEquals("not seven fields", Dns.soa("not seven fields"))
    }

    @Test fun caaInCloudflaresRawForm() {
        // flags 0, tag "issue", value "letsencrypt.org"
        val raw = "\\# 22 00 05 69 73 73 75 65 6c 65 74 73 65 6e 63 72 79 70 74 2e 6f 72 67"
        assertEquals("0 issue \"letsencrypt.org\"", Dns.caa(raw))
        assertEquals("0 issue \"letsencrypt.org\"", Dns.pretty(257, raw))
        assertEquals("0 issue \"letsencrypt.org\"", Dns.caa("\\# 22 000569737375656c657473656e63727970742e6f7267"))
        // Google already sends it readable.
        assertEquals("0 issue \"letsencrypt.org\"", Dns.caa("0 issue \"letsencrypt.org\""))
        // Damaged raw data is shown as it came rather than guessed at.
        for (bad in listOf("\\# 3 zz", "\\#", "\\# 5", "\\# 2 00 ff", "\\# 3 00 05 69", "\\# 1 0", "\\# 4 00 00 41 42")) assertEquals(bad, Dns.caa(bad))
    }

    @Test fun queryNames() {
        assertEquals("example.com", Dns.queryName("Example.com.", DnsType.A))
        assertEquals("example.com", Dns.queryName("https://example.com/page", DnsType.MX))
        assertEquals("_dmarc.example.com", Dns.queryName("_dmarc.example.com", DnsType.TXT))
        assertEquals("8.8.4.4.in-addr.arpa", Dns.queryName("4.4.8.8", DnsType.PTR))
        assertEquals("4.4.8.8.in-addr.arpa", Dns.queryName("4.4.8.8.in-addr.arpa", DnsType.PTR))
        assertNull(Dns.queryName("8.8.8.8", DnsType.A))
        assertNull(Dns.queryName("example.com", DnsType.PTR))
        assertNull(Dns.queryName("bad host", DnsType.A))
        assertNull(Dns.queryName("example.com&type=ANY", DnsType.A))
        assertNull(Dns.queryName("", DnsType.A))
    }

    @Test fun reverseNames() {
        assertEquals("4.4.8.8.in-addr.arpa", Dns.reverseName("8.8.4.4"))
        assertEquals("1." + "0.".repeat(23) + "8.b.d.0.1.0.0.2.ip6.arpa", Dns.reverseName("2001:db8::1"))
        assertNull(Dns.reverseName("example.com"))
        assertNull(Dns.reverseName("1.2.3"))
    }

    @Test fun urls() {
        assertEquals("https://cloudflare-dns.com/dns-query?name=example.com&type=MX", Dns.url(DnsResolver.CLOUDFLARE, "example.com", DnsType.MX))
        assertEquals("https://dns.google/resolve?name=example.com&type=CAA", Dns.url(DnsResolver.GOOGLE, "example.com", DnsType.CAA))
        // Even if something odd reached this point, it could not add a parameter.
        assertEquals("https://dns.google/resolve?name=a%26type%3DANY&type=A", Dns.url(DnsResolver.GOOGLE, "a&type=ANY", DnsType.A))
    }

    @Test fun dnsSurvivesHostileAnswers() {
        for (bad in listOf("", "not json", "[1,2]", "{", "{\"Status\":0", "<html>blocked by the hotel wifi</html>", "{".repeat(5000), "{\"a\":" + "[".repeat(100_000))) {
            assertTrue("should fail cleanly: [${bad.take(40)}]", Dns.parse(bad) is NetParsed.Failed)
        }
        assertEquals("Not allowed here", (Dns.parse("""{"error":"Not allowed here"}""") as NetParsed.Failed).reason)
        assertEquals(-1, dns("""{"Status":"x"}""").status)

        val odd = dns("""{"Status":0,"Answer":[{"name":5,"type":"A","TTL":-4,"data":""},{"data":"1.2.3.4","type":1},"x",null,{"type":1},{"type":99999,"TTL":-7,"data":"z"}],"Authority":"none"}""")
        assertEquals(2, odd.records.size)
        assertEquals("", odd.records[0].name)
        assertEquals("A", odd.records[0].type)
        assertNull(odd.records[0].ttl)
        assertEquals("TYPE99999", odd.records[1].type)
        assertNull(odd.records[1].ttl)
        assertTrue(odd.authority.isEmpty())

        val many = "{\"Status\":0,\"Answer\":[" + (1..500).joinToString(",") { "{\"type\":1,\"TTL\":1,\"data\":\"10.0.0.$it\"}" } + "]}"
        assertEquals(100, dns(many).records.size)
        val long = dns("{\"Status\":0,\"Answer\":[{\"type\":16,\"TTL\":1,\"data\":\"" + "t".repeat(50_000) + "\"}]}")
        assertEquals(2000, long.records[0].data.length)
    }

    @Test fun comparingResolvers() {
        val a = dns("""{"Status":0,"Answer":[{"type":1,"TTL":300,"data":"1.1.1.1"},{"type":1,"TTL":300,"data":"1.0.0.1"}]}""")
        val b = dns("""{"Status":0,"Answer":[{"type":1,"TTL":12,"data":"1.0.0.1"},{"type":1,"TTL":12,"data":"1.1.1.1"}]}""")
        val c = dns("""{"Status":0,"Answer":[{"type":1,"TTL":12,"data":"9.9.9.9"}]}""")
        val d = dns("""{"Status":3}""")
        assertTrue(Dns.agree(a, b, DnsType.A))
        assertFalse(Dns.agree(a, c, DnsType.A))
        assertFalse(Dns.agree(a, d, DnsType.A))
        assertTrue(Dns.agree(d, d, DnsType.A))
    }

    @Test fun ttlAndTypeNames() {
        assertEquals("–", Dns.ttlText(null))
        assertEquals("30 s", Dns.ttlText(30))
        assertEquals("5 min", Dns.ttlText(300))
        assertEquals("2 h", Dns.ttlText(7200))
        assertEquals("2 d", Dns.ttlText(172_800))
        assertEquals("MX", Dns.typeName(15))
        assertEquals("CAA", Dns.typeName(257))
        assertEquals("RRSIG", Dns.typeName(46))
        assertEquals("TYPE4711", Dns.typeName(4711))
        assertTrue(Dns.statusText(2).contains("SERVFAIL"))
        assertTrue(Dns.statusText(5).contains("REFUSED"))
        assertEquals("DNS error code 42", Dns.statusText(42))
    }

    // ── RDAP ──

    private val today = LocalDate.of(2026, 11, 22).toEpochDay()

    private fun rdap(json: String): RdapInfo = (Rdap.parse(json, today) as NetParsed.Ok).value

    private val domainJson = """
        {"objectClassName":"domain","handle":"2336799_DOMAIN_COM-VRSN","ldhName":"EXAMPLE.COM",
         "links":[{"value":"https://rdap.verisign.com/com/v1/domain/EXAMPLE.COM","rel":"self","href":"https://rdap.verisign.com/com/v1/domain/EXAMPLE.COM","type":"application/rdap+json"}],
         "status":["client delete prohibited","client transfer prohibited"],
         "entities":[{"objectClassName":"entity","handle":"376","roles":["registrar"],
            "publicIds":[{"type":"IANA Registrar ID","identifier":"376"}],
            "vcardArray":["vcard",[["version",{},"text","4.0"],["fn",{},"text","Example Registrar, Inc."]]],
            "entities":[{"objectClassName":"entity","roles":["abuse"],
               "vcardArray":["vcard",[["version",{},"text","4.0"],["fn",{},"text",""],["tel",{"type":"voice"},"uri","tel:+1.5555550100"],["email",{},"text","abuse@registrar.example"]]]}]}],
         "events":[{"eventAction":"registration","eventDate":"1995-08-14T04:00:00Z"},
                   {"eventAction":"expiration","eventDate":"2027-08-13T04:00:00Z"},
                   {"eventAction":"last changed","eventDate":"2026-08-14T07:01:39Z"},
                   {"eventAction":"last update of RDAP database","eventDate":"2026-11-20T10:00:00Z"}],
         "secureDNS":{"delegationSigned":true},
         "nameservers":[{"objectClassName":"nameserver","ldhName":"A.IANA-SERVERS.NET"},{"objectClassName":"nameserver","ldhName":"B.IANA-SERVERS.NET."}],
         "port43":"whois.verisign-grs.com",
         "notices":[{"title":"Terms of Use","description":["Service subject to Terms of Use."]}]}
    """.trimIndent()

    @Test fun rdapDomain() {
        val d = rdap(domainJson)
        assertTrue(d.isDomain)
        assertEquals("example.com", d.title)
        assertEquals("Example Registrar, Inc.", d.registrar)
        assertEquals("376", d.registrarId)
        assertEquals("1995-08-14", d.created)
        assertEquals("2026-08-14", d.updated)
        assertEquals("2027-08-13", d.expires)
        assertEquals(264L, d.daysToExpiry)
        assertEquals(listOf("client delete prohibited", "client transfer prohibited"), d.status)
        assertEquals(listOf("a.iana-servers.net", "b.iana-servers.net"), d.nameServers)
        assertEquals("Signed", d.dnssec)
        assertTrue(d.extra.contains("Registrar abuse contact" to "abuse@registrar.example"))
        assertTrue(d.extra.contains("WHOIS server" to "whois.verisign-grs.com"))
    }

    @Test fun rdapIpNetwork() {
        val n = rdap(
            """{"objectClassName":"ip network","handle":"NET-8-8-8-0-2","startAddress":"8.8.8.0","endAddress":"8.8.8.255","ipVersion":"v4",
                "name":"GOGL","type":"DIRECT ALLOCATION","parentHandle":"NET-8-0-0-0-0","country":"US",
                "cidr0_cidrs":[{"v4prefix":"8.8.8.0","length":24}],
                "events":[{"eventAction":"last changed","eventDate":"2023-12-28T17:24:56-05:00"},{"eventAction":"registration","eventDate":"2023-12-28T17:24:33-05:00"}],
                "entities":[{"handle":"GOGL","roles":["registrant"],"vcardArray":["vcard",[["version",{},"text","4.0"],["fn",{},"text","Google LLC"],["kind",{},"text","org"]]]},
                            {"handle":"ABUSE5250-ARIN","roles":["abuse"],"vcardArray":["vcard",[["fn",{},"text","Abuse"],["email",{},"text","network-abuse@google.example"]]]}]}"""
        )
        assertFalse(n.isDomain)
        assertEquals("net-8-8-8-0-2", n.title)
        assertEquals("NET-8-8-8-0-2", n.handle)
        assertEquals("2023-12-28", n.created)
        assertEquals("", n.expires)
        assertNull(n.daysToExpiry)
        assertTrue(n.extra.contains("Range" to "8.8.8.0 – 8.8.8.255"))
        assertTrue(n.extra.contains("CIDR" to "8.8.8.0/24"))
        assertTrue(n.extra.contains("Network name" to "GOGL"))
        assertTrue(n.extra.contains("Country" to "US"))
        assertTrue(n.extra.contains("Organisation" to "Google LLC"))
        assertTrue(n.extra.contains("Abuse contact" to "network-abuse@google.example"))
    }

    @Test fun rdapErrorsAndHostileInput() {
        val notFound = Rdap.parse("""{"errorCode":404,"title":"Not Found","description":["Object not found"]}""", today) as NetParsed.Failed
        assertTrue(notFound.reason.contains("no record"))
        assertEquals("Bad Request", (Rdap.parse("""{"errorCode":400,"title":"Bad Request"}""", today) as NetParsed.Failed).reason)
        for (bad in listOf("", "[]", "null", "<html>", "{\"a\":1}", "{".repeat(100_000), "{\"objectClassName\":\"autnum\"}")) {
            assertTrue("should fail cleanly: [${bad.take(30)}]", Rdap.parse(bad, today) is NetParsed.Failed)
        }
        // Wrong types everywhere: still an answer, just an empty one.
        val odd = rdap("""{"objectClassName":"domain","ldhName":5,"events":"x","entities":[1,2,{"roles":"registrar"},{"roles":["registrar"],"vcardArray":"nope"}],"status":{"a":1},"nameservers":[{"ldhName":null},7],"secureDNS":[]}""")
        assertTrue(odd.isDomain)
        assertEquals("5", odd.title)
        assertEquals("", odd.registrar)
        assertEquals("", odd.created)
        assertTrue(odd.status.isEmpty())
        assertTrue(odd.nameServers.isEmpty())
        assertEquals("", odd.dnssec)
        assertNull(odd.daysToExpiry)
        // Dates that are not dates do not become dates.
        val dates = rdap("""{"objectClassName":"domain","ldhName":"x.example","events":[{"eventAction":"expiration","eventDate":"soon"},{"eventAction":"registration","eventDate":"2020-13-45T00:00:00Z"}]}""")
        assertEquals("", dates.expires)
        assertEquals("2020-13-45", dates.created)
        assertNull(dates.daysToExpiry)
    }

    @Test fun rdapHelpers() {
        assertEquals("https://rdap.org/domain/example.com", Rdap.domainUrl("example.com"))
        assertNull(Rdap.domainUrl("localhost"))
        assertNull(Rdap.domainUrl("example.com/../ip/1.1.1.1"))
        assertEquals("https://rdap.org/ip/8.8.8.8", Rdap.ipUrl("8.8.8.8"))
        assertEquals("https://rdap.org/ip/2001:db8::1", Rdap.ipUrl("2001:0db8:0:0:0:0:0:1"))
        assertNull(Rdap.ipUrl("example.com"))
        assertEquals("example.co.uk", Rdap.parentDomain("www.example.co.uk"))
        assertEquals("example.com", Rdap.parentDomain("www.example.com"))
        assertNull(Rdap.parentDomain("example.com"))
        assertEquals("1997-09-15", Rdap.date("1997-09-15T04:00:00Z"))
        assertEquals("", Rdap.date("garbage"))
        assertEquals("", Rdap.date("1997/09/15"))
        assertEquals(0L, Rdap.daysUntil("2026-11-22", today))
        assertEquals(-3L, Rdap.daysUntil("2026-11-19", today))
        assertNull(Rdap.daysUntil("2020-13-45", today))
        assertEquals("expired 3 days ago", Rdap.expiryText(-3))
        assertEquals("expires today", Rdap.expiryText(0))
        assertEquals("expires in 20 days", Rdap.expiryText(20))
        assertEquals("expires in 8 months", Rdap.expiryText(264))
        assertEquals("expires in 3 years", Rdap.expiryText(1200))
        assertEquals("", Rdap.expiryText(null))
        assertTrue(Rdap.statusHint("client transfer prohibited").contains("locked"))
        assertEquals("", Rdap.statusHint("something new"))
    }

    // ── Public IP ──

    @Test fun cloudflareTrace() {
        val t = IpParse.trace(
            "fl=29f123\nh=www.cloudflare.com\nip=203.0.113.7\nts=1700000000.123\nvisit_scheme=https\nuag=ADONE\ncolo=MAA\nsliver=none\nhttp=http/2\nloc=IN\ntls=TLSv1.3\nsni=plaintext\nwarp=off\ngateway=off\n"
        )!!
        assertEquals("203.0.113.7", t.ip)
        assertEquals("MAA", t.colo)
        assertEquals("IN", t.country)
        assertEquals("TLSv1.3", t.tls)
        assertEquals("http/2", t.http)
        assertEquals("off", t.warp)
        assertEquals("2001:db8::7", IpParse.trace("ip=2001:db8::7\r\ncolo=FRA\r\n")!!.ip)
        assertEquals("", IpParse.trace("ip=1.2.3.4")!!.colo)
        assertNull(IpParse.trace("<html>captive portal</html>"))
        assertNull(IpParse.trace("ip=not-an-ip\ncolo=MAA"))
        assertNull(IpParse.trace(""))
        assertNull(IpParse.trace("ip=1.2.3.4\n" + "x".repeat(10_000)))
        assertEquals("MAA", IpParse.trace("ip=1.2.3.4\ncolo=MA\u0007A")!!.colo)
    }

    @Test fun ipinfo() {
        val d = IpParse.ipinfo(
            """{"ip":"203.0.113.7","hostname":"host-7.example.net","city":"Chennai","region":"Tamil Nadu","country":"IN","loc":"13.0878,80.2785",
                "org":"AS9498 BHARTI Airtel Ltd.","postal":"600001","timezone":"Asia/Kolkata","readme":"https://ipinfo.io/missingauth"}"""
        )!!
        assertEquals("203.0.113.7", d.ip)
        assertEquals("AS9498", d.asn)
        assertEquals("BHARTI Airtel Ltd.", d.isp)
        assertEquals("Chennai", d.city)
        assertEquals("Asia/Kolkata", d.timezone)

        val bare = IpParse.ipinfo("""{"ip":"203.0.113.7","city":null}""")!!
        assertEquals("", bare.city)
        assertEquals("", bare.asn)
        assertEquals("", bare.isp)

        assertNull(IpParse.ipinfo("""{"ip":"x"}"""))
        assertNull(IpParse.ipinfo("""{"status":429,"error":{"title":"Rate limit exceeded"}}"""))
        assertNull(IpParse.ipinfo("rate limited"))
        assertEquals("" to "Some ISP", IpParse.splitOrg("Some ISP"))
        assertEquals("AS13335" to "Cloudflare, Inc.", IpParse.splitOrg("AS13335 Cloudflare, Inc."))
        assertEquals("" to "ASTRAL Networks", IpParse.splitOrg("ASTRAL Networks"))
        assertEquals("" to "", IpParse.splitOrg(""))
    }
}
