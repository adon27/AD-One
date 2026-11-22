package com.adone.app.feature.ittools

import com.adone.app.feature.ittools.domain.DnsAnswer
import com.adone.app.feature.ittools.domain.DnsDomain
import com.adone.app.feature.ittools.domain.DnsType
import com.adone.app.feature.ittools.domain.DohResolver
import com.adone.app.feature.ittools.domain.HostRules
import com.adone.app.feature.ittools.domain.IpKind
import com.adone.app.feature.ittools.domain.IpTools
import com.adone.app.feature.ittools.domain.ItVault
import com.adone.app.feature.ittools.domain.JsonError
import com.adone.app.feature.ittools.domain.MacTools
import com.adone.app.feature.ittools.domain.OuiTable
import com.adone.app.feature.ittools.domain.RemoteKind
import com.adone.app.feature.ittools.domain.RemoteShortcut
import com.adone.app.feature.ittools.domain.RemoteTools
import com.adone.app.feature.ittools.domain.SshConnection
import com.adone.app.feature.ittools.domain.SshTools
import com.adone.app.feature.ittools.domain.VaultCodec
import com.adone.app.feature.ittools.domain.WakeOnLan
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ItNetworkDomainTest {
    private fun kind4(ip: String) = IpTools.classifyV4(IpTools.parseV4(ip)!!).first
    private fun kind6(ip: String) = IpTools.classifyV6(IpTools.parseV6(ip)!!).first
    private fun row(ip: String, label: String) = IpTools.describe(ip)!!.rows.first { it.first == label }.second

    // ── IPv4 ──

    @Test fun parsesDottedIntegerAndHexForms() {
        assertEquals(3232235777L, IpTools.parseV4("192.168.1.1"))
        assertEquals(3232235777L, IpTools.parseV4("3232235777"))
        assertEquals(3232235777L, IpTools.parseV4("0xC0A80101"))
        assertEquals(134744072L, IpTools.parseV4(" 8.8.8.8 "))
        assertEquals(4294967295L, IpTools.parseV4("255.255.255.255"))
    }

    @Test fun rejectsWhatIsNotAnIpv4Address() {
        for (bad in listOf("", "256.1.1.1", "1.2.3", "1.2.3.4.5", "1.2.3.x", "1..3.4", "4294967296", "0x1FFFFFFFF", "1.2.3.4444", "-1")) assertNull(bad, IpTools.parseV4(bad))
    }

    @Test fun convertsIpv4ToEveryForm() {
        val r = IpTools.describe("192.168.1.1")!!
        assertEquals(4, r.version)
        assertEquals("192.168.1.1", r.canonical)
        assertEquals("3232235777", row("192.168.1.1", "Integer"))
        assertEquals("0xC0A80101", row("192.168.1.1", "Hex"))
        assertEquals("11000000.10101000.00000001.00000001", row("192.168.1.1", "Binary"))
        assertEquals("::ffff:c0a8:101", row("192.168.1.1", "IPv4-mapped IPv6"))
        assertEquals("1.1.168.192.in-addr.arpa", row("192.168.1.1", "Reverse DNS name"))
        assertEquals("0x08080808", row("8.8.8.8", "Hex"))
    }

    @Test fun classifiesIpv4Ranges() {
        assertEquals(IpKind.PRIVATE, kind4("10.1.2.3"))
        assertEquals(IpKind.PRIVATE, kind4("172.16.0.0"))
        assertEquals(IpKind.PRIVATE, kind4("172.31.255.255"))
        assertEquals(IpKind.PUBLIC, kind4("172.32.0.0"))
        assertEquals(IpKind.PUBLIC, kind4("172.15.255.255"))
        assertEquals(IpKind.PRIVATE, kind4("192.168.0.1"))
        assertEquals(IpKind.PUBLIC, kind4("192.169.0.1"))
        assertEquals(IpKind.CGNAT, kind4("100.64.0.1"))
        assertEquals(IpKind.CGNAT, kind4("100.127.255.255"))
        assertEquals(IpKind.PUBLIC, kind4("100.128.0.0"))
        assertEquals(IpKind.LOOPBACK, kind4("127.0.0.1"))
        assertEquals(IpKind.LINK_LOCAL, kind4("169.254.1.1"))
        assertEquals(IpKind.MULTICAST, kind4("224.0.0.251"))
        assertEquals(IpKind.MULTICAST, kind4("239.255.255.250"))
        assertEquals(IpKind.DOCUMENTATION, kind4("192.0.2.5"))
        assertEquals(IpKind.DOCUMENTATION, kind4("198.51.100.7"))
        assertEquals(IpKind.DOCUMENTATION, kind4("203.0.113.9"))
        assertEquals(IpKind.PUBLIC, kind4("8.8.8.8"))
        assertEquals(IpKind.PUBLIC, kind4("1.1.1.1"))
        assertEquals(IpKind.UNSPECIFIED, kind4("0.0.0.0"))
        assertEquals(IpKind.BROADCAST, kind4("255.255.255.255"))
        assertEquals(IpKind.RESERVED, kind4("240.0.0.1"))
        assertEquals(IpKind.RESERVED, kind4("198.18.0.1"))
    }

    // ── IPv6 ──

    @Test fun expandsAndCompressesIpv6() {
        val a = IpTools.parseV6("2001:db8::ff00:42:8329")!!
        assertEquals("2001:0db8:0000:0000:0000:ff00:0042:8329", IpTools.expandV6(a))
        assertEquals("2001:db8::ff00:42:8329", IpTools.compressV6(a))
        assertEquals("2001:db8::1:0:0:1", IpTools.compressV6(IpTools.parseV6("2001:0db8:0000:0000:0001:0000:0000:0001")!!))
        assertEquals("1:0:0:2::3", IpTools.compressV6(IpTools.parseV6("1:0:0:2:0:0:0:3")!!))
        assertEquals("::", IpTools.compressV6(IpTools.parseV6("0:0:0:0:0:0:0:0")!!))
        assertEquals("::1", IpTools.compressV6(IpTools.parseV6("0:0:0:0:0:0:0:1")!!))
        assertEquals("1::", IpTools.compressV6(IpTools.parseV6("1:0:0:0:0:0:0:0")!!))
        // A single zero group is not shortened (RFC 5952 4.2.2).
        assertEquals("2001:db8:0:1:1:1:1:1", IpTools.compressV6(IpTools.parseV6("2001:db8:0:1:1:1:1:1")!!))
        assertEquals("FE80::1 in capitals", "fe80::1", IpTools.compressV6(IpTools.parseV6("FE80:0:0:0:0:0:0:1")!!))
    }

    @Test fun readsIpv6WithZoneBracketsAndEmbeddedIpv4() {
        assertEquals("fe80::1", IpTools.compressV6(IpTools.parseV6("fe80::1%eth0")!!))
        assertEquals("::1", IpTools.compressV6(IpTools.parseV6("[::1]")!!))
        assertEquals("0000:0000:0000:0000:0000:ffff:c0a8:0101", IpTools.expandV6(IpTools.parseV6("::ffff:192.168.1.1")!!))
        assertEquals(3232235777L, IpTools.mappedV4(IpTools.parseV6("::ffff:192.168.1.1")!!))
    }

    @Test fun rejectsWhatIsNotAnIpv6Address() {
        for (bad in listOf("", ":", "1::2::3", "12345::", "g::1", "1:2:3:4:5:6:7", "1:2:3:4:5:6:7:8:9", ":::", "::ffff:999.1.1.1", "1:2:3:4:5:6:7:8::")) assertNull(bad, IpTools.parseV6(bad))
    }

    @Test fun describesIpv6() {
        val r = IpTools.describe("2001:0DB8::FF00:42:8329")!!
        assertEquals(6, r.version)
        assertEquals("2001:db8::ff00:42:8329", r.canonical)
        assertEquals("42540766411282592856904265327123268393", row("2001:db8::ff00:42:8329", "Integer"))
        assertEquals("9.2.3.8.2.4.0.0.0.0.f.f.0.0.0.0.0.0.0.0.0.0.0.0.8.b.d.0.1.0.0.2.ip6.arpa", row("2001:db8::ff00:42:8329", "Reverse DNS name"))
        assertEquals("0x20010db8000000000000ff0000428329", row("2001:db8::ff00:42:8329", "Hex"))
    }

    @Test fun classifiesIpv6Ranges() {
        assertEquals(IpKind.LOOPBACK, kind6("::1"))
        assertEquals(IpKind.UNSPECIFIED, kind6("::"))
        assertEquals(IpKind.LINK_LOCAL, kind6("fe80::1"))
        assertEquals(IpKind.PRIVATE, kind6("fd12:3456:789a::1"))
        assertEquals(IpKind.MULTICAST, kind6("ff02::1"))
        assertEquals(IpKind.DOCUMENTATION, kind6("2001:db8::1"))
        assertEquals(IpKind.PUBLIC, kind6("2606:4700:4700::1111"))
        assertEquals(IpKind.PRIVATE, kind6("::ffff:192.168.1.1"))
        assertEquals(IpKind.PUBLIC, kind6("::ffff:8.8.8.8"))
        assertNull(IpTools.describe("not an address"))
    }

    @Test fun readsTheIpinfoReply() {
        val rows = IpTools.parseIpInfo("""{"ip":"8.8.8.8","hostname":"dns.google","city":"Mountain View","country":"US","org":"AS15169 Google LLC","readme":"x"}""")!!
        assertEquals(listOf("Address" to "8.8.8.8", "Host name" to "dns.google", "ASN / provider" to "AS15169 Google LLC", "City" to "Mountain View", "Country" to "US"), rows)
        assertNull(IpTools.parseIpInfo("<html>rate limited</html>"))
        assertNull(IpTools.parseIpInfo("{}"))
    }

    // ── MAC ──

    @Test fun normalisesEveryMacNotation() {
        for (form in listOf("00:1A:2B:3C:4D:5E", "00-1a-2b-3c-4d-5e", "001a.2b3c.4d5e", "001A2B3C4D5E", " 00 1a 2b 3c 4d 5e ")) {
            val m = MacTools.describe(form)!!
            assertEquals("00:1A:2B:3C:4D:5E", m.colon)
            assertEquals("00-1A-2B-3C-4D-5E", m.dash)
            assertEquals("001a.2b3c.4d5e", m.cisco)
            assertEquals("001A2B3C4D5E", m.bare)
            assertEquals("001A2B", m.oui)
            assertFalse(m.multicast); assertFalse(m.local); assertFalse(m.broadcast)
        }
        for (bad in listOf("", "00:1A:2B:3C:4D", "00:1A:2B:3C:4D:5E:6F", "zz:1A:2B:3C:4D:5E", "00:1A:2B:3C:4D:5G")) assertNull(bad, MacTools.describe(bad))
    }

    @Test fun readsTheMulticastAndLocalBits() {
        MacTools.describe("01:00:5E:00:00:FB")!!.let { assertTrue(it.multicast); assertFalse(it.local) }
        MacTools.describe("02:42:AC:11:00:02")!!.let { assertFalse(it.multicast); assertTrue(it.local) }
        MacTools.describe("DA:A1:19:00:00:01")!!.let { assertFalse(it.multicast); assertTrue(it.local) }
        MacTools.describe("FF:FF:FF:FF:FF:FF")!!.let { assertTrue(it.multicast); assertTrue(it.broadcast) }
    }

    @Test fun readsBothTableLayouts() {
        val t = OuiTable.parse("# comment\nAcme Corp\tAABBCC ddeeff\n001122\tOther Ltd\nno tab here\nBroken\tXYZ123 12345\n")
        assertEquals(3, t.size)
        assertEquals("Acme Corp", t.vendor("aabbcc"))
        assertEquals("Acme Corp", t.vendor("DDEEFF"))
        assertEquals("Other Ltd", t.vendor("001122"))
        assertNull(t.vendor("XYZ123"))
        assertNull(t.vendor("FFFFFF"))
    }

    @Test fun bundledVendorTableIsUsable() {
        val file = File("src/main/assets/ittools/oui.tsv")
        assumeTrue(file.exists())
        val t = OuiTable.parse(file.readText())
        assertTrue("prefixes: ${t.size}", t.size >= 300)
        assertEquals("VMware", t.vendor("000C29"))
        assertEquals("Oracle VirtualBox", t.vendor("080027"))
        assertEquals("Raspberry Pi", t.vendor("B827EB"))
        assertEquals("Cisco", t.vendor("00000C"))
        assertEquals("Microsoft Hyper-V", t.vendor(MacTools.describe("00:15:5d:01:02:03")!!.oui))
    }

    // ── DNS ──

    @Test fun buildsTheNameToAsk() {
        assertEquals("example.com", DnsDomain.queryName("Example.COM.", DnsType.A))
        assertEquals("www.example.com", DnsDomain.queryName("https://www.example.com/path?q=1", DnsType.A))
        assertEquals("example.com", DnsDomain.queryName("example.com:443", DnsType.MX))
        assertEquals("8.8.8.8.in-addr.arpa", DnsDomain.queryName("8.8.8.8", DnsType.PTR))
        assertEquals("1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.ip6.arpa", DnsDomain.queryName("::1", DnsType.PTR))
        assertEquals("xn--mnchen-3ya.de", DnsDomain.queryName("münchen.de", DnsType.A))
        assertEquals("_dmarc.example.com", DnsDomain.queryName("_dmarc.example.com", DnsType.TXT))
        for (bad in listOf("", "bad host!", "-bad.com", "a..b", "a b.com", "x".repeat(64) + ".com")) assertNull(bad, DnsDomain.queryName(bad, DnsType.A))
    }

    @Test fun buildsTheQueryUrl() {
        assertEquals("https://cloudflare-dns.com/dns-query?name=example.com&type=MX", DnsDomain.queryUrl(DohResolver.CLOUDFLARE, "example.com", DnsType.MX))
        assertEquals("https://dns.google/resolve?name=_dmarc.example.com&type=TXT", DnsDomain.queryUrl(DohResolver.GOOGLE, "_dmarc.example.com", DnsType.TXT))
    }

    @Test fun readsADnsJsonReply() {
        val a = DnsDomain.parse(
            """{"Status":0,"TC":false,"RD":true,"RA":true,"AD":true,"CD":false,"Question":[{"name":"example.com","type":1}],
               "Answer":[{"name":"example.com","type":5,"TTL":60,"data":"edge.example.net."},{"name":"edge.example.net","type":1,"TTL":300,"data":"93.184.216.35"},{"name":"edge.example.net","type":1,"TTL":300,"data":"93.184.216.34"}]}""",
        )!!
        assertEquals(0, a.status)
        assertTrue(a.authenticated)
        assertEquals(3, a.answers.size)
        assertEquals(300L, a.answers[1].ttl)
        assertEquals(listOf("93.184.216.34", "93.184.216.35"), DnsDomain.values(a, DnsType.A))
        assertEquals(listOf("edge.example.net"), DnsDomain.values(a, DnsType.CNAME))
        val nx = DnsDomain.parse("""{"Status":3,"Authority":[{"name":"com","type":6,"TTL":900,"data":"a.gtld-servers.net. nstld.verisign-grs.com. 1 2 3 4 5"}]}""")!!
        assertEquals(3, nx.status)
        assertTrue(nx.answers.isEmpty())
        assertEquals(1, nx.authority.size)
        assertTrue(DnsDomain.statusName(3).startsWith("NXDOMAIN"))
        assertEquals("NOERROR", DnsDomain.statusName(0))
        assertNull(DnsDomain.parse("<html>"))
        assertNull(DnsDomain.parse("""{"Answer":[]}"""))
        assertEquals("AAAA", DnsType.ofCode(28))
        assertEquals("TYPE65", DnsType.ofCode(65))
    }

    @Test fun makesRecordValuesComparable() {
        assertEquals("10 mail.example.com", DnsDomain.canonical("10 Mail.Example.COM.", DnsType.MX.code))
        assertEquals("v=spf1 include:_spf.example.com -all", DnsDomain.canonical("\"v=spf1 include:_spf.example.com -all\"", DnsType.TXT.code))
        assertEquals("2606:4700::1111", DnsDomain.canonical("2606:4700:0:0:0:0:0:1111", DnsType.AAAA.code))
        assertEquals("ns1.example.com", DnsDomain.canonical("NS1.example.com.", DnsType.NS.code))
    }

    @Test fun spotsResolversThatDisagree() {
        assertTrue(DnsDomain.compare(mapOf("A" to listOf("1.1.1.1"), "B" to listOf("1.1.1.1"), "C" to null)) is DnsDomain.Verdict.Same)
        assertTrue(DnsDomain.compare(mapOf("A" to listOf("1.1.1.1"), "B" to null)) is DnsDomain.Verdict.NotEnough)
        val d = DnsDomain.compare(mapOf("Cloudflare" to listOf("1.1.1.1", "2.2.2.2"), "Phone" to listOf("10.0.0.5", "1.1.1.1"), "Google" to emptyList())) as DnsDomain.Verdict.Different
        assertEquals(listOf("Cloudflare also has: 1.1.1.1, 2.2.2.2", "Phone also has: 1.1.1.1, 10.0.0.5", "Google: no records"), d.detail)
        val split = DnsDomain.compare(mapOf("Cloudflare" to listOf("1.1.1.1"), "Phone" to listOf("1.1.1.1", "10.0.0.5"))) as DnsDomain.Verdict.Different
        assertEquals(listOf("Cloudflare: only the shared records", "Phone also has: 10.0.0.5"), split.detail)
        @Suppress("UNUSED_VARIABLE") val unused: DnsAnswer? = null
    }

    // ── SSH ──

    private val web = SshConnection("1", "web-1", "10.0.0.5", 2222, "deploy", "~/.ssh/id_ed25519", listOf("prod", "web"), "bastion.example.com", "Main web server")
    private val db = SshConnection("2", "db", "db.internal")

    @Test fun buildsSshUriAndCommand() {
        assertEquals("ssh://deploy@10.0.0.5:2222", SshTools.uri(web))
        assertEquals("ssh://db.internal:22", SshTools.uri(db))
        assertEquals("ssh://root@[2001:db8::1]:22", SshTools.uri(SshConnection("3", "v6", "2001:db8::1", user = "root")))
        assertEquals("ssh -p 2222 -i ~/.ssh/id_ed25519 -J bastion.example.com deploy@10.0.0.5", SshTools.command(web))
        assertEquals("ssh db.internal", SshTools.command(db))
        assertEquals("ssh admin@host", SshTools.command(SshConnection("4", "x", "host", user = "admin", keyNote = "the blue yubikey")))
        assertEquals("ssh -i '/keys/my key' host", SshTools.command(SshConnection("5", "x", "host", keyNote = "/keys/my key")))
    }

    @Test fun sshConfigRoundTrip() {
        val text = SshTools.exportConfig(listOf(web, db))
        assertTrue(text, text.contains("Host web-1\n    HostName 10.0.0.5\n    Port 2222\n    User deploy\n    IdentityFile ~/.ssh/id_ed25519\n    ProxyJump bastion.example.com\n"))
        assertTrue(text, text.contains("Host db\n    HostName db.internal\n"))
        assertFalse("default port is not written", text.contains("Port 22\n"))
        var n = 0
        val back = SshTools.importConfig(text) { (++n).toString() }
        assertEquals(listOf(web, db), back)
    }

    @Test fun exportMakesAliasesValidAndUnique() {
        val text = SshTools.exportConfig(listOf(SshConnection("1", "My Server", "a.example"), SshConnection("2", "my server", "b.example")))
        assertTrue(text, text.contains("Host My-Server\n"))
        assertTrue(text, text.contains("Host my-server-2\n"))
    }

    @Test fun importsARealWorldConfig() {
        val text = """
            # global defaults
            Host *
                ServerAliveInterval 60
                User nobody

            Host alpha beta
              HostName=192.168.1.10
              Port = 2200
              User admin
              IdentityFile "C:\Users\me\keys\my key"
              IdentityFile ~/.ssh/second
              ForwardAgent yes

            host gamma
                proxyjump jump@bastion:2222
                user root

            Match host *.corp
                User corp

            Host *.lan !printer.lan
                User lan
            Host bad
                HostName not a host
        """.trimIndent()
        var n = 0
        val list = SshTools.importConfig(text) { "id${++n}" }
        assertEquals(2, list.size)
        assertEquals(SshConnection("id1", "alpha", "192.168.1.10", 2200, "admin", "C:\\Users\\me\\keys\\my key"), list[0])
        assertEquals(SshConnection("id2", "gamma", "gamma", 22, "root", jumpHost = "jump@bastion:2222"), list[1])
        assertTrue(SshTools.importConfig("", { "x" }).isEmpty())
        assertTrue(SshTools.importConfig("random text\nwithout any host", { "x" }).isEmpty())
    }

    @Test fun validatesAConnection() {
        assertTrue(SshTools.validate("web", "example.com", "22", "root", "").ok)
        assertTrue(SshTools.validate("web", "2001:db8::1", "22", "", "user@jump:2222,second.example").ok)
        val e = SshTools.validate(" ", "bad host", "70000", "ro ot", "a b")
        assertNotNull(e.name); assertNotNull(e.host); assertNotNull(e.port); assertNotNull(e.user); assertNotNull(e.jump)
        assertFalse(e.ok)
        assertNotNull(SshTools.validate("x", "h", "abc", "", "").port)
        assertTrue(HostRules.validHost("srv-01.corp.example"))
        assertFalse(HostRules.validHost("-srv"))
        assertFalse(HostRules.validHost("a/b"))
        assertTrue(SshTools.looksLikePath("~/.ssh/id_rsa"))
        assertFalse(SshTools.looksLikePath("key is on the yubikey"))
    }

    // ── remote shortcuts ──

    @Test fun buildsHandOffAddresses() {
        assertEquals("rdp://full%20address=s:10.0.0.9:3389&username=s:CORP%5Cadmin", RemoteTools.uri(RemoteShortcut("1", "srv", RemoteKind.RDP, "10.0.0.9", 3389, "CORP\\admin")))
        assertEquals("rdp://full%20address=s:pc.lan:3390", RemoteTools.uri(RemoteShortcut("1", "pc", RemoteKind.RDP, "pc.lan", 3390)))
        assertEquals("vnc://nas.lan:5900", RemoteTools.uri(RemoteShortcut("2", "nas", RemoteKind.VNC, "nas.lan")))
        assertEquals("telnet://switch.lan:23", RemoteTools.uri(RemoteShortcut("3", "sw", RemoteKind.TELNET, "switch.lan")))
        assertEquals("sftp://www@web.example:22/var/www/my%20site", RemoteTools.uri(RemoteShortcut("4", "w", RemoteKind.SFTP, "web.example", 22, "www", "/var/www/my site")))
        assertEquals("ftp://[2001:db8::2]:2121", RemoteTools.uri(RemoteShortcut("5", "f", RemoteKind.FTP, "2001:db8::2", 2121)))
        assertEquals("https://router.lan", RemoteTools.uri(RemoteShortcut("6", "r", RemoteKind.WEB, target = "router.lan")))
        assertEquals("http://192.168.1.1:8080/admin", RemoteTools.uri(RemoteShortcut("7", "r", RemoteKind.WEB, target = "http://192.168.1.1:8080/admin")))
        assertEquals("https://pve.lan:8006", RemoteTools.uri(RemoteShortcut("8", "p", RemoteKind.WEB, target = "https://pve.lan:8006")))
        assertNull(RemoteTools.uri(RemoteShortcut("9", "x", RemoteKind.WEB, target = "ftp://files.lan")))
        assertNull(RemoteTools.uri(RemoteShortcut("9", "x", RemoteKind.WEB, target = "file:///etc/passwd")))
        assertNull(RemoteTools.uri(RemoteShortcut("10", "a", RemoteKind.ANYDESK, target = "123 456 789")))
        assertNull(RemoteTools.uri(RemoteShortcut("11", "w", RemoteKind.WOL, target = "00:11:22:33:44:55")))
        assertEquals("com.anydesk.anydeskandroid", RemoteTools.packageOf(RemoteKind.ANYDESK))
        assertNull(RemoteTools.packageOf(RemoteKind.RDP))
    }

    @Test fun validatesShortcutsByKind() {
        assertTrue(RemoteTools.validate(RemoteKind.RDP, "srv", "10.0.0.9", "3389", "admin", "", "").ok)
        assertNotNull(RemoteTools.validate(RemoteKind.RDP, "srv", "", "3389", "", "", "").host)
        assertNotNull(RemoteTools.validate(RemoteKind.VNC, "srv", "h", "0", "", "", "").port)
        assertTrue(RemoteTools.validate(RemoteKind.WEB, "nas", "", "", "", "nas.lan:5001", "").ok)
        assertNotNull(RemoteTools.validate(RemoteKind.WEB, "nas", "", "", "", "not a url", "").target)
        assertTrue(RemoteTools.validate(RemoteKind.WOL, "pc", "", "9", "", "00-11-22-33-44-55", "192.168.1.255").ok)
        assertNotNull(RemoteTools.validate(RemoteKind.WOL, "pc", "", "9", "", "00-11-22", "192.168.1.255").target)
        assertNotNull(RemoteTools.validate(RemoteKind.WOL, "pc", "", "9", "", "00-11-22-33-44-55", "everyone").broadcast)
        assertTrue(RemoteTools.validate(RemoteKind.ANYDESK, "mum", "", "", "", "123 456 789", "").ok)
        assertNotNull(RemoteTools.validate(RemoteKind.TEAMVIEWER, "mum", "", "", "", "", "").target)
        assertEquals("00:11:22:33:44:55 via 192.168.1.255", RemoteTools.summary(RemoteShortcut("1", "pc", RemoteKind.WOL, target = "001122334455", broadcast = "192.168.1.255")))
        assertEquals("admin@10.0.0.9:3389", RemoteTools.summary(RemoteShortcut("1", "srv", RemoteKind.RDP, "10.0.0.9", 0, "admin")))
    }

    @Test fun buildsTheMagicPacket() {
        val mac = MacTools.parse("00:11:22:33:44:55")!!
        val p = WakeOnLan.magicPacket(mac)
        assertEquals(102, p.size)
        assertEquals("ffffffffffff" + "001122334455".repeat(16), p.joinToString("") { "%02x".format(it.toInt() and 255) })
        assertArrayEquals(mac, p.copyOfRange(96, 102))
        try { WakeOnLan.magicPacket(ByteArray(5)); org.junit.Assert.fail("a short address must be refused") } catch (e: IllegalArgumentException) { /* expected */ }
    }

    @Test fun savedItemsSurviveEncodingAndDecoding() {
        val vault = ItVault(
            listOf(web, db, SshConnection("3", "quote \"me\"", "h.example", notes = "line 1\nline 2 \\ end")),
            listOf(
                RemoteShortcut("a", "srv", RemoteKind.RDP, "10.0.0.9", 3389, "CORP\\admin", group = "Office", notes = "n"),
                RemoteShortcut("b", "pc", RemoteKind.WOL, port = 7, target = "00:11:22:33:44:55", broadcast = "192.168.1.255"),
                RemoteShortcut("c", "mum", RemoteKind.ANYDESK, target = "123 456 789"),
            ),
        )
        assertEquals(vault, VaultCodec.decode(VaultCodec.encode(vault)))
        assertEquals(ItVault(), VaultCodec.decode("{}"))
        assertEquals(ItVault(), VaultCodec.decode("[1,2]"))
        // Entries without an id, a host or a known kind are dropped rather than half-read.
        val partial = VaultCodec.decode("""{"ssh":[{"id":"","host":"x"},{"id":"1","host":""},{"id":"2","host":"ok","port":99999}],"remote":[{"id":"1","kind":"TELEPORT"},{"id":"2","kind":"VNC","host":"h"}]}""")
        assertEquals(listOf(SshConnection("2", "", "ok", 22)), partial.ssh)
        assertEquals(listOf(RemoteShortcut("2", "", RemoteKind.VNC, "h")), partial.remote)
        try { VaultCodec.decode("not json"); org.junit.Assert.fail("garbage must not decode") } catch (e: JsonError) { /* expected */ }
    }
}
