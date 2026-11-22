package com.adone.app.feature.nettools

import com.adone.app.feature.nettools.domain.Ip4
import com.adone.app.feature.nettools.domain.Ip6
import com.adone.app.feature.nettools.domain.SubnetCalc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpSubnetTest {

    private fun ip(s: String): Long = Ip4.parse(s)!!

    @Test fun ipv4ParseAndFormat() {
        assertEquals(3232235786L, Ip4.parse("192.168.1.10"))
        assertEquals(0L, Ip4.parse("0.0.0.0"))
        assertEquals(4294967295L, Ip4.parse("255.255.255.255"))
        assertEquals("192.168.1.10", Ip4.format(3232235786L))
        assertEquals("255.255.255.255", Ip4.format(Ip4.MAX))
        assertEquals("11000000.10101000.00000001.00001010", Ip4.binary(ip("192.168.1.10")))
    }

    @Test fun ipv4RejectsLooseForms() {
        for (bad in listOf("", "1.2.3", "1.2.3.4.5", "256.1.1.1", "1.2.3.256", "01.2.3.4", "1.2.3.04", "1..2.3", "1.2.3.", ".1.2.3", "a.b.c.d", "1.2.3.4 ", " 1.2.3.4", "1,2,3,4", "0x7f.0.0.1", "127.1", "2130706433", "1.2.3.-4", "1.2.3.4/24", "١.٢.٣.٤")) {
            assertNull("should be refused: [$bad]", Ip4.parse(bad))
        }
    }

    @Test fun masksAndPrefixes() {
        assertEquals("255.255.255.0", Ip4.format(Ip4.maskOf(24)))
        assertEquals("0.0.0.0", Ip4.format(Ip4.maskOf(0)))
        assertEquals("255.255.255.255", Ip4.format(Ip4.maskOf(32)))
        assertEquals("255.255.252.0", Ip4.format(Ip4.maskOf(22)))
        assertEquals("128.0.0.0", Ip4.format(Ip4.maskOf(1)))
        for (p in 0..32) assertEquals(p, Ip4.prefixOfMask(Ip4.maskOf(p)))
        assertNull(Ip4.prefixOfMask(ip("255.0.255.0")))
        assertNull(Ip4.prefixOfMask(ip("0.0.0.255")))
        assertNull(Ip4.prefixOfMask(ip("255.255.255.1")))
    }

    @Test fun classicSlash24() {
        val net = SubnetCalc.parse4("192.168.1.10/24")!!
        assertEquals("192.168.1.0/24", net.cidr)
        assertEquals("192.168.1.0", Ip4.format(net.network))
        assertEquals("192.168.1.255", Ip4.format(net.broadcast))
        assertEquals("255.255.255.0", Ip4.format(net.mask))
        assertEquals("0.0.0.255", Ip4.format(net.wildcard))
        assertEquals("192.168.1.1", Ip4.format(net.firstHost))
        assertEquals("192.168.1.254", Ip4.format(net.lastHost))
        assertEquals(254L, net.hostCount)
        assertEquals(256L, net.total)
    }

    @Test fun maskNotationAndOddSizes() {
        val a = SubnetCalc.parse4("10.0.0.5 255.255.252.0")!!
        assertEquals(22, a.prefix)
        assertEquals("10.0.0.0", Ip4.format(a.network))
        assertEquals("10.0.3.255", Ip4.format(a.broadcast))
        assertEquals(1022L, a.hostCount)
        assertEquals(a, SubnetCalc.parse4("10.0.0.5/255.255.252.0"))
        assertEquals(a, SubnetCalc.parse4("  10.0.0.5   /22 "))

        val b = SubnetCalc.parse4("172.16.5.130/27")!!
        assertEquals("172.16.5.128", Ip4.format(b.network))
        assertEquals("172.16.5.159", Ip4.format(b.broadcast))
        assertEquals("172.16.5.129", Ip4.format(b.firstHost))
        assertEquals("172.16.5.158", Ip4.format(b.lastHost))
        assertEquals(30L, b.hostCount)
    }

    @Test fun edgePrefixes() {
        val p2p = SubnetCalc.parse4("10.1.1.4/31")!!
        assertEquals(2L, p2p.hostCount)
        assertEquals("10.1.1.4", Ip4.format(p2p.firstHost))
        assertEquals("10.1.1.5", Ip4.format(p2p.lastHost))

        val host = SubnetCalc.parse4("10.1.1.4/32")!!
        assertEquals(1L, host.hostCount)
        assertEquals(1L, host.total)
        assertEquals(host.network, host.broadcast)

        val all = SubnetCalc.parse4("8.8.8.8/0")!!
        assertEquals("0.0.0.0", Ip4.format(all.network))
        assertEquals("255.255.255.255", Ip4.format(all.broadcast))
        assertEquals(4294967296L, all.total)
        assertEquals(4294967294L, all.hostCount)

        val top = SubnetCalc.parse4("255.255.255.255/30")!!
        assertEquals("255.255.255.252", Ip4.format(top.network))
        assertEquals("255.255.255.255", Ip4.format(top.broadcast))
    }

    @Test fun containment() {
        val net = SubnetCalc.parse4("192.168.1.0/24")!!
        assertTrue(net.contains(ip("192.168.1.0")))
        assertTrue(net.contains(ip("192.168.1.77")))
        assertTrue(net.contains(ip("192.168.1.255")))
        assertFalse(net.contains(ip("192.168.2.1")))
        assertFalse(net.contains(ip("192.168.0.255")))
        assertTrue(SubnetCalc.parse4("0.0.0.0/0")!!.contains(ip("203.0.113.9")))
    }

    @Test fun splitting() {
        val net = SubnetCalc.parse4("192.168.1.0/24")!!
        val four = net.split(4)!!
        assertEquals(26, four.prefix)
        assertEquals(4, four.count)
        assertEquals(listOf("192.168.1.0/26", "192.168.1.64/26", "192.168.1.128/26", "192.168.1.192/26"), four.subnets.map { it.cidr })
        assertEquals(62L, four.subnets[0].hostCount)

        // Three does not divide evenly: the next power of two is used.
        assertEquals(4, net.split(3)!!.count)
        assertEquals(2, net.split(2)!!.count)
        assertEquals(27, net.split(5)!!.prefix)

        assertNull(net.split(1))
        assertNull(net.split(0))
        assertNull(net.split(-4))
        assertNull(net.split(257))                                   // /24 holds 256 addresses at most
        assertEquals(256, net.split(256)!!.count)
        assertNull(SubnetCalc.parse4("10.0.0.0/30")!!.split(8))
        assertNull(net.split(1_000_000))

        val big = SubnetCalc.parse4("10.0.0.0/8")!!.split(65536, limit = 64)!!
        assertEquals(65536, big.count)
        assertEquals(64, big.subnets.size)
        assertEquals("10.0.63.0/24", big.subnets.last().cidr)
    }

    @Test fun parse4RejectsNonsense() {
        for (bad in listOf("", "192.168.1.10", "192.168.1.10/33", "192.168.1.10/-1", "192.168.1/24", "a/24", "192.168.1.10/2a", "192.168.1.10/", "/24", "192.168.1.10/24/8", "192.168.1.10 255.0.255.0", "192.168.1.10/024x", "192.168.1.10/999")) {
            assertNull("should be refused: [$bad]", SubnetCalc.parse4(bad))
        }
    }

    @Test fun ipv4Scopes() {
        assertEquals("Private (RFC 1918)", Ip4.scope(ip("10.1.2.3")))
        assertEquals("Private (RFC 1918)", Ip4.scope(ip("172.31.255.255")))
        assertEquals("Public", Ip4.scope(ip("172.32.0.1")))
        assertEquals("Private (RFC 1918)", Ip4.scope(ip("192.168.100.1")))
        assertEquals("Public", Ip4.scope(ip("8.8.8.8")))
        assertTrue(Ip4.scope(ip("100.64.0.1")).startsWith("Carrier-grade NAT"))
        assertTrue(Ip4.scope(ip("169.254.10.10")).startsWith("Link-local"))
        assertEquals("Loopback", Ip4.scope(ip("127.0.0.1")))
        assertEquals("Multicast", Ip4.scope(ip("224.0.0.251")))
        assertTrue(Ip4.isPrivate(ip("10.0.0.1")))
        assertFalse(Ip4.isPrivate(ip("1.1.1.1")))
    }

    // ── IPv6 ──

    private fun six(s: String): String = Ip6.format(Ip6.parse(s)!!)

    @Test fun ipv6ParseAndShortestForm() {
        assertEquals("2001:db8::1", six("2001:db8::1"))
        assertEquals("2001:db8::1", six("2001:0DB8:0000:0000:0000:0000:0000:0001"))
        assertEquals("::", six("::"))
        assertEquals("::1", six("::1"))
        assertEquals("1::", six("1::"))
        assertEquals("fe80::1", six("fe80:0:0:0:0:0:0:1"))
        // Two runs of equal length: the first one is shortened (RFC 5952).
        assertEquals("2001:db8::1:0:0:1", six("2001:db8:0:0:1:0:0:1"))
        // A single zero group is never written as "::".
        assertEquals("2001:db8:0:1:1:1:1:1", six("2001:db8:0:1:1:1:1:1"))
        assertEquals("::ffff:c0a8:101", six("::ffff:192.168.1.1"))
        assertEquals("64:ff9b::c000:221", six("64:ff9b::192.0.2.33"))
        assertEquals("2001:0db8:0000:0000:0000:0000:0000:0001", Ip6.expanded(Ip6.parse("2001:db8::1")!!))
        assertEquals("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff", six("FFFF:FFFF:FFFF:FFFF:FFFF:FFFF:FFFF:FFFF"))
    }

    @Test fun ipv6RejectsMalformed() {
        for (bad in listOf("", ":", "2001:db8", "1:2:3:4:5:6:7:8:9", "2001::db8::1", ":::", "12345::", "g::1", "1.2.3.4", "::1.2.3", "1:2:3:4:5:6:7::8", ":1:2:3:4:5:6:7", "1:2:3:4:5:6:7:", "1.2.3.4::", "::1%eth0", "::1/64", "2001:db8::1 ", "[::1]", "::256.1.1.1", "1:2:3:4:5:6:1.2.3.4:7")) {
            assertNull("should be refused: [$bad]", Ip6.parse(bad))
        }
    }

    @Test fun ipv6Prefix() {
        val net = SubnetCalc.parse6("2001:db8:abcd:12::1/48")!!
        assertEquals("2001:db8:abcd::/48", net.cidr)
        assertEquals("2001:db8:abcd::", Ip6.format(net.network))
        assertEquals("2001:db8:abcd:ffff:ffff:ffff:ffff:ffff", Ip6.format(net.last))
        assertEquals("2^80 addresses", net.countText())
        assertEquals("65,536", net.lansText())
        assertTrue(net.contains(Ip6.parse("2001:db8:abcd:99::5")!!))
        assertFalse(net.contains(Ip6.parse("2001:db8:abce::1")!!))

        assertEquals("2^64 addresses", SubnetCalc.parse6("fd00::/64")!!.countText())
        assertEquals("1", SubnetCalc.parse6("fd00::/64")!!.lansText())
        assertEquals("256", SubnetCalc.parse6("fd00::1/120")!!.countText())
        assertEquals("", SubnetCalc.parse6("fd00::1/120")!!.lansText())
        assertEquals("1", SubnetCalc.parse6("fd00::1/128")!!.countText())
        assertEquals("::", Ip6.format(SubnetCalc.parse6("2001:db8::1/0")!!.network))
        assertTrue(SubnetCalc.parse6("::/0")!!.contains(Ip6.parse("2606:4700:4700::1111")!!))
    }

    @Test fun parse6RejectsNonsense() {
        for (bad in listOf("", "2001:db8::1", "2001:db8::1/129", "2001:db8::1/", "2001:db8::1/-1", "2001:db8::1/6x", "/64", "2001:db8/32", "2001:db8::1/1000")) {
            assertNull("should be refused: [$bad]", SubnetCalc.parse6(bad))
        }
        assertNotNull(SubnetCalc.parse6(" 2001:db8::1 / 64 "))
        assertTrue(SubnetCalc.looksLikeV6("fe80::1/64"))
        assertFalse(SubnetCalc.looksLikeV6("10.0.0.1/8"))
    }

    @Test fun ipv6Scopes() {
        assertEquals("Loopback", Ip6.scope(Ip6.parse("::1")!!))
        assertEquals("Unspecified", Ip6.scope(Ip6.parse("::")!!))
        assertTrue(Ip6.scope(Ip6.parse("fe80::1")!!).startsWith("Link-local"))
        assertTrue(Ip6.scope(Ip6.parse("fd12:3456::1")!!).startsWith("Unique local"))
        assertEquals("Multicast", Ip6.scope(Ip6.parse("ff02::1")!!))
        assertEquals("Documentation range", Ip6.scope(Ip6.parse("2001:db8::1")!!))
        assertEquals("Global (public)", Ip6.scope(Ip6.parse("2606:4700:4700::1111")!!))
    }
}
