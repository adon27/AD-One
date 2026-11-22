package com.adone.app.feature.nettools

import com.adone.app.feature.nettools.domain.HostKind
import com.adone.app.feature.nettools.domain.HostList
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.PortSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostRulesTest {

    @Test fun acceptsOrdinaryHosts() {
        assertEquals(HostKind.NAME, HostRules.kind("example.com"))
        assertEquals(HostKind.NAME, HostRules.kind("sub-domain.example.co.uk"))
        assertEquals(HostKind.NAME, HostRules.kind("localhost"))
        assertEquals(HostKind.NAME, HostRules.kind("server1"))
        assertEquals(HostKind.NAME, HostRules.kind("xn--bcher-kva.example"))
        assertEquals(HostKind.NAME, HostRules.kind("1-800-flowers.com"))
        assertEquals(HostKind.IPV4, HostRules.kind("8.8.8.8"))
        assertEquals(HostKind.IPV4, HostRules.kind("192.168.0.1"))
        assertEquals(HostKind.IPV6, HostRules.kind("2001:db8::1"))
        assertEquals(HostKind.IPV6, HostRules.kind("::1"))
    }

    @Test fun rejectsAnythingThatIsNotOneHost() {
        val hostile = listOf(
            "", " ", "-c", "--help", "-example.com", "example-.com", "exa mple.com", "example..com", ".example.com",
            "example.com; rm -rf /", "example.com && reboot", "\$(reboot)", "`id`", "a|b", "a>b", "example.com\n8.8.8.8",
            "1.2.3", "256.1.1.1", "01.2.3.4", "1.2.3.4.5", "10.0.0.0/24", "10.0.0.1-50", "10.0.0.1,10.0.0.2", "8.8.8.8 1.1.1.1",
            "ex_ample.com", "exämple.com", "example.com/path", "user@example.com", "example.com:80", "http://example.com",
            "a".repeat(64) + ".com", ("a".repeat(60) + ".").repeat(5) + "com", "2001:db8::1%eth0", "::1 -c 5", "%00", "\u0000",
        )
        for (h in hostile) assertNull("should be refused: [$h]", HostRules.kind(h))
        for (h in hostile) assertNotNull("should have a message: [$h]", HostRules.error(h))
    }

    @Test fun underscoreOnlyForDnsNames() {
        assertFalse(HostRules.isName("_dmarc.example.com"))
        assertTrue(HostRules.isName("_dmarc.example.com", allowUnderscore = true))
        assertFalse(HostRules.isName("_dmarc.example.com;x", allowUnderscore = true))
    }

    @Test fun errorMessagesAreSpecific() {
        assertNull(HostRules.error("example.com"))
        assertEquals("Type a host name or an IP address", HostRules.error(""))
        assertEquals("One host only: no ranges, lists or subnets", HostRules.error("10.0.0.0/24"))
        assertEquals("One host only: no ranges, lists or subnets", HostRules.error("a.example,b.example"))
        assertEquals("That is not a valid host name or IP address", HostRules.error("10.0.0.1-50"))
    }

    @Test fun normaliseTidiesPastedText() {
        assertEquals("example.com", HostRules.normalise("  https://Example.COM:8443/path?x=1#top "))
        assertEquals("example.com", HostRules.normalise("example.com."))
        assertEquals("example.com", HostRules.normalise("EXAMPLE.com:443"))
        assertEquals("2001:db8::1", HostRules.normalise("[2001:DB8::1]:443"))
        assertEquals("2001:db8::1", HostRules.normalise("2001:db8::1"))
        assertEquals("8.8.8.8", HostRules.normalise("8.8.8.8:53"))
        // Normalising never makes something hostile acceptable.
        assertNull(HostRules.kind(HostRules.normalise("example.com; reboot")))
        assertNull(HostRules.kind(HostRules.normalise("x".repeat(5000))))
    }

    @Test fun onlyAddressLiteralsMayReachThePingProgram() {
        assertTrue(HostRules.isSafeIpArgument("192.168.1.1"))
        assertTrue(HostRules.isSafeIpArgument("2606:4700:4700::1111"))
        assertTrue(HostRules.isSafeIpArgument("fe80::1%wlan0"))
        assertFalse(HostRules.isSafeIpArgument("fe80::1%wlan0;reboot"))
        assertFalse(HostRules.isSafeIpArgument("fe80::1%"))
        assertFalse(HostRules.isSafeIpArgument("192.168.1.1%wlan0"))
        assertFalse(HostRules.isSafeIpArgument("-c"))
        assertFalse(HostRules.isSafeIpArgument("example.com"))
        assertFalse(HostRules.isSafeIpArgument("192.168.1.1 -f"))
        assertFalse(HostRules.isSafeIpArgument(""))
    }

    @Test fun domainNeedsTwoLabels() {
        assertTrue(HostRules.isDomain("example.com"))
        assertFalse(HostRules.isDomain("localhost"))
        assertFalse(HostRules.isDomain("8.8.8.8"))
    }

    // ── Ports ──

    private fun ports(text: String): List<Int>? = (PortSpec.parse(text) as? PortSpec.Parsed.Ok)?.ports

    @Test fun parsesPortLists() {
        assertEquals(listOf(22, 80, 443, 8000, 8001, 8002), ports("22, 80 443;8000-8002"))
        assertEquals(listOf(80), ports("80,80, 80"))
        assertEquals(listOf(1, 65535), ports("65535 1"))
        assertEquals(100, ports("1-100")!!.size)
    }

    @Test fun enforcesPortLimits() {
        assertNull(ports(""))
        assertNull(ports(" , "))
        assertNull(ports("0"))
        assertNull(ports("65536"))
        assertNull(ports("80-79"))
        assertNull(ports("1-101"))
        assertNull(ports("1-65535"))
        assertNull(ports("1-100, 200"))
        assertNull(ports("abc"))
        assertNull(ports("80; DROP TABLE"))
        assertNull(ports("-80"))
        assertNull(ports("80-"))
        assertNull(ports("8 0-9 0-"))
        assertNull(ports("999999"))
        assertNull(ports("1,".repeat(2000)))
        assertTrue((PortSpec.parse("1-200") as PortSpec.Parsed.Bad).reason.contains("at most 100"))
    }

    @Test fun presetsAreWithinLimits() {
        assertEquals(listOf(80, 443, 8080, 8443), PortSpec.presets.first { it.label == "Web" }.ports)
        assertEquals(listOf(53), PortSpec.presets.first { it.label == "DNS" }.ports)
        assertTrue(PortSpec.presets.flatMap { it.ports }.all { it in 1..65535 })
        assertTrue(PortSpec.presets.flatMap { it.ports }.distinct().size <= PortSpec.MAX_PORTS)
        assertEquals("HTTPS", PortSpec.serviceName(443))
        assertEquals("", PortSpec.serviceName(4711))
    }

    @Test fun bannerIsMadeSafeToShow() {
        val ssh = "SSH-2.0-OpenSSH_9.6\r\nsecond line".toByteArray()
        assertEquals("SSH-2.0-OpenSSH_9.6", PortSpec.banner(ssh, ssh.size))
        assertEquals("A", PortSpec.banner(byteArrayOf(0, -1, 65), 3))
        assertEquals("", PortSpec.banner(ByteArray(10), 10))
        assertEquals("", PortSpec.banner(ByteArray(0), 0))
        // A length larger than the buffer (a bug elsewhere) must not read past it.
        assertEquals("AB", PortSpec.banner("AB".toByteArray(), 9999))
        assertEquals(120, PortSpec.banner(ByteArray(256) { 'x'.code.toByte() }, 256).length)
    }

    // ── Stored host lists ──

    @Test fun hostListRoundTrip() {
        val hosts = listOf("example.com", "8.8.8.8", "2001:db8::1")
        assertEquals(hosts, HostList.decode(HostList.encode(hosts), HostList.MAX_FAVOURITES))
    }

    @Test fun hostListIgnoresTamperedEntries() {
        val json = """{"v":1,"hosts":["ok.example","bad host","-c","$(x)",5,null,"OK.example","10.0.0.0/24",{"a":1},["x"]]}"""
        assertEquals(listOf("ok.example"), HostList.decode(json, 50))
        assertEquals(emptyList<String>(), HostList.decode("not json", 50))
        assertEquals(emptyList<String>(), HostList.decode("", 50))
        assertEquals(emptyList<String>(), HostList.decode("""{"hosts":"example.com"}""", 50))
        assertEquals(emptyList<String>(), HostList.decode("[".repeat(100_000), 50))
        val many = HostList.encode((1..500).map { "host$it.example" })
        assertEquals(50, HostList.decode(many, 50).size)
    }

    @Test fun toggleAddsAndRemoves() {
        val one = HostList.toggle(emptyList(), "a.example")
        assertEquals(listOf("a.example"), one)
        val two = HostList.toggle(one, "b.example")
        assertEquals(listOf("b.example", "a.example"), two)
        assertEquals(listOf("b.example"), HostList.toggle(two, "a.example"))
        assertEquals(3, HostList.toggle(listOf("a.example", "b.example", "c.example"), "d.example", max = 3).size)
    }
}
