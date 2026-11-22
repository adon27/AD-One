package com.adone.app.feature.nettools

import com.adone.app.feature.nettools.domain.LossVerdict
import com.adone.app.feature.nettools.domain.NetMath
import com.adone.app.feature.nettools.domain.PingLine
import com.adone.app.feature.nettools.domain.PingParser
import com.adone.app.feature.nettools.domain.PingSample
import com.adone.app.feature.nettools.domain.PingTracker
import com.adone.app.feature.nettools.domain.TargetLoss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PingDomainTest {

    private fun reply(line: String): PingLine.Reply = PingParser.parse(line) as PingLine.Reply

    // ── Reply lines ──

    @Test fun iputilsReplyWithHostName() {
        val r = reply("64 bytes from maa05s19-in-f14.1e100.net (142.250.183.14): icmp_seq=1 ttl=117 time=12.3 ms")
        assertEquals(1, r.seq)
        assertEquals(117, r.ttl)
        assertEquals(12.3, r.ms, 1e-9)
        assertEquals("142.250.183.14", r.from)
    }

    @Test fun iputilsReplyNumeric() {
        val r = reply("64 bytes from 8.8.8.8: icmp_seq=42 ttl=118 time=9.87 ms")
        assertEquals(42, r.seq)
        assertEquals(9.87, r.ms, 1e-9)
        assertEquals("8.8.8.8", r.from)
    }

    @Test fun ipv6Reply() {
        val r = reply("64 bytes from 2404:6800:4007:81a::200e: icmp_seq=3 ttl=118 time=11.2 ms")
        assertEquals(3, r.seq)
        assertEquals("2404:6800:4007:81a::200e", r.from)
        val named = reply("64 bytes from maa03s47-in-x0e.1e100.net (2404:6800:4007:81a::200e): icmp_seq=1 ttl=118 time=20 ms")
        assertEquals("2404:6800:4007:81a::200e", named.from)
        assertEquals(20.0, named.ms, 1e-9)
    }

    @Test fun busyboxAndToyboxReply() {
        val busybox = reply("64 bytes from 1.1.1.1: seq=0 ttl=57 time=14.502 ms")
        assertEquals(0, busybox.seq)
        assertEquals(57, busybox.ttl)
        assertEquals(14.502, busybox.ms, 1e-9)
        val toybox = reply("56 bytes from 1.1.1.1: icmp_seq=2 ttl=57 time=8 ms")
        assertEquals(2, toybox.seq)
        assertEquals(8.0, toybox.ms, 1e-9)
    }

    @Test fun subMillisecondAndOtherUnits() {
        assertEquals(1.0, reply("64 bytes from 192.168.1.1: icmp_seq=1 ttl=64 time<1 ms").ms, 1e-9)
        assertEquals(0.045, reply("64 bytes from 127.0.0.1: icmp_seq=1 ttl=64 time=0.045 ms").ms, 1e-9)
        assertEquals(0.5, reply("64 bytes from 127.0.0.1: icmp_seq=1 ttl=64 time=500 usec").ms, 1e-9)
        assertEquals(1500.0, reply("64 bytes from 10.0.0.9: icmp_seq=1 ttl=64 time=1.5 s").ms, 1e-9)
        // A duplicate is still a reply; the tracker decides what to do with it.
        assertEquals(5, reply("64 bytes from 10.0.0.9: icmp_seq=5 ttl=64 time=3.1 ms (DUP!)").seq)
        assertEquals(1, reply("  64 bytes from 10.0.0.9: icmp_seq=1 ttl=64 time=3.1 ms  ").seq)
    }

    // ── Traceroute lines ──

    @Test fun ttlExceededForms() {
        val a = PingParser.parse("From 192.168.1.1: icmp_seq=1 Time to live exceeded") as PingLine.TtlExceeded
        assertEquals("192.168.1.1", a.from)
        assertEquals(1, a.seq)
        val b = PingParser.parse("From 10.20.0.1 icmp_seq=1 Time to live exceeded") as PingLine.TtlExceeded
        assertEquals("10.20.0.1", b.from)
        val c = PingParser.parse("From core1.isp.example (203.0.113.1) icmp_seq=1 Time to live exceeded") as PingLine.TtlExceeded
        assertEquals("203.0.113.1", c.from)
        val d = PingParser.parse("From core1.isp.example (203.0.113.1): icmp_seq=1 Time to live exceeded") as PingLine.TtlExceeded
        assertEquals("203.0.113.1", d.from)
        val v6 = PingParser.parse("From 2001:db8:1::1 icmp_seq=1 Time exceeded: Hop limit") as PingLine.TtlExceeded
        assertEquals("2001:db8:1::1", v6.from)
        val v6colon = PingParser.parse("From 2001:db8:1::1: icmp_seq=1 Time exceeded: Hop limit") as PingLine.TtlExceeded
        assertEquals("2001:db8:1::1", v6colon.from)
    }

    @Test fun unreachableForms() {
        val a = PingParser.parse("From 192.168.1.5 icmp_seq=1 Destination Host Unreachable") as PingLine.Unreachable
        assertEquals("192.168.1.5", a.from)
        val b = PingParser.parse("From 10.0.0.1: icmp_seq=2 Destination Net Unreachable") as PingLine.Unreachable
        assertEquals("10.0.0.1", b.from)
        assertTrue(PingParser.parse("From 10.0.0.1 icmp_seq=1 Packet filtered") is PingLine.Unreachable)
        assertTrue(PingParser.parse("From 10.0.0.1 icmp_seq=1 Dest Unreachable, Admin Prohibited") is PingLine.Unreachable)
        assertEquals(PingLine.Other, PingParser.parse("From 10.0.0.1 icmp_seq=1 Redirect Host(New nexthop: 10.0.0.2)"))
    }

    // ── Summaries ──

    @Test fun summaries() {
        assertEquals(PingLine.Summary(5, 5, 0.0), PingParser.parse("5 packets transmitted, 5 received, 0% packet loss, time 4006ms"))
        assertEquals(PingLine.Summary(10, 7, 30.0), PingParser.parse("10 packets transmitted, 7 received, 30% packet loss, time 9012ms"))
        assertEquals(PingLine.Summary(3, 0, 100.0), PingParser.parse("3 packets transmitted, 0 received, +3 errors, 100% packet loss, time 2003ms"))
        assertEquals(PingLine.Summary(5, 4, 20.0), PingParser.parse("5 packets transmitted, 4 packets received, 20% packet loss"))
        assertEquals(PingLine.Summary(300, 299, 0.333333), PingParser.parse("300 packets transmitted, 299 received, 0.333333% packet loss, time 59880ms"))
        assertEquals(PingLine.Summary(2, 2, null), PingParser.parse("2 packets transmitted, 2 received"))
    }

    @Test fun roundTripLines() {
        assertEquals(PingLine.Rtt(11.921, 12.502, 13.404, 0.522), PingParser.parse("rtt min/avg/max/mdev = 11.921/12.502/13.404/0.522 ms"))
        assertEquals(PingLine.Rtt(11.9, 12.5, 13.4, null), PingParser.parse("round-trip min/avg/max = 11.9/12.5/13.4 ms"))
        assertEquals(PingLine.Rtt(1.1, 2.2, 3.3, 0.4), PingParser.parse("round-trip min/avg/max/stddev = 1.1/2.2/3.3/0.4 ms"))
        assertEquals(PingLine.Other, PingParser.parse("rtt min/avg/max/mdev = a/b/c/d ms"))
    }

    @Test fun timeoutsAndErrors() {
        assertEquals(PingLine.Timeout(3), PingParser.parse("Request timeout for icmp_seq 3"))
        assertEquals(PingLine.Timeout(7), PingParser.parse("no answer yet for icmp_seq=7"))
        assertTrue((PingParser.parse("ping: unknown host nosuch.invalid") as PingLine.Error).message.contains("could not be found"))
        assertTrue((PingParser.parse("ping: nosuch.invalid: Name or service not known") as PingLine.Error).message.contains("could not be found"))
        assertTrue((PingParser.parse("connect: Network is unreachable") as PingLine.Error).message.contains("unreachable"))
        assertTrue((PingParser.parse("ping: socket: Operation not permitted") as PingLine.Error).message.contains("does not allow"))
        assertTrue(PingParser.parse("ping: invalid option -- 'O'") is PingLine.Error)
    }

    @Test fun uninterestingAndHostileLines() {
        val other = listOf(
            "", "   ", "PING google.com (142.250.183.14) 56(84) bytes of data.", "--- google.com ping statistics ---",
            "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=NaN ms", "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=-5 ms",
            "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117", "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=99999999 ms",
            "bytes from 8.8.8.8: time=1 ms", "sixty-four bytes from 8.8.8.8: icmp_seq=1 ttl=5 time=1 ms",
            "x".repeat(5000), "64 bytes from " + "9".repeat(600) + ": icmp_seq=1 ttl=1 time=1 ms",
            "From", "From ", "packets transmitted", "a packets transmitted, b received", "Usage: ping [-aAbBdDfhLnOqrRUvV64] [-c count]",
            "\u0000\u0001\u0002", "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=1e309 ms".replace("1e309", "e309"),
        )
        for (line in other) assertEquals("should be ignored: [${line.take(60)}]", PingLine.Other, PingParser.parse(line))
        // Absurd numbers do not overflow anything: the field is simply left out.
        val odd = reply("64 bytes from 8.8.8.8: icmp_seq=99999999999 ttl=99999 time=1 ms")
        assertNull(odd.seq)
        assertNull(odd.ttl)
    }

    // ── Tracker ──

    private fun s(seq: Int, ms: Double?) = PingSample(seq, ms)

    @Test fun trackerInOrder() {
        val t = PingTracker(intervalMs = 1000, timeoutMs = 2000, count = 5)
        assertEquals(listOf(s(1, 10.0)), t.onReply(1, 10.0))
        assertEquals(listOf(s(2, 11.0)), t.onReply(2, 11.0))
        assertEquals(emptyList<PingSample>(), t.onTick(1500))
        assertEquals(2, t.resolved)
    }

    @Test fun trackerInfersALossFromTheClock() {
        val t = PingTracker(intervalMs = 1000, timeoutMs = 2000, count = 5)
        t.onReply(1, 10.0)
        // Probe 3 answers before probe 2: it is held until probe 2 is decided.
        assertEquals(emptyList<PingSample>(), t.onReply(3, 12.0))
        // Probe 2 went out at 1000 ms and may answer until 3000 ms (+500 ms slack).
        assertEquals(emptyList<PingSample>(), t.onTick(3400))
        assertEquals(listOf(s(2, null), s(3, 12.0)), t.onTick(3600))
        // A reply that turns up after its probe was given up is ignored.
        assertEquals(emptyList<PingSample>(), t.onReply(2, 2900.0))
        assertEquals(3, t.resolved)
    }

    @Test fun trackerOutOfOrderRepliesComeOutInOrder() {
        val t = PingTracker(intervalMs = 200, timeoutMs = 2000, count = 0)
        assertEquals(emptyList<PingSample>(), t.onReply(2, 20.0))
        assertEquals(listOf(s(1, 10.0), s(2, 20.0)), t.onReply(1, 10.0))
        assertEquals(emptyList<PingSample>(), t.onReply(2, 99.0))   // duplicate
        assertEquals(emptyList<PingSample>(), t.onReply(1, 99.0))
    }

    @Test fun trackerZeroBasedSequence() {
        val t = PingTracker(intervalMs = 1000, timeoutMs = 2000, count = 3)
        assertEquals(listOf(s(1, 5.0)), t.onReply(0, 5.0))
        assertEquals(listOf(s(2, 6.0)), t.onReply(1, 6.0))
        assertEquals(listOf(s(3, 7.0)), t.onReply(2, 7.0))
        assertEquals(emptyList<PingSample>(), t.onReply(3, 8.0))    // beyond the count
    }

    @Test fun trackerEverythingLost() {
        val t = PingTracker(intervalMs = 200, timeoutMs = 2000, count = 3)
        assertEquals(emptyList<PingSample>(), t.onTick(2500))
        assertEquals(listOf(s(1, null), s(2, null)), t.onTick(2800))
        assertEquals(listOf(s(3, null)), t.finish(3))
        assertEquals(emptyList<PingSample>(), t.finish(3))
        assertEquals(3, t.resolved)
    }

    @Test fun trackerNeverRunsPastTheCount() {
        val t = PingTracker(intervalMs = 1000, timeoutMs = 2000, count = 2)
        assertEquals(listOf(s(1, null), s(2, null)), t.onTick(10_000_000))
        assertEquals(emptyList<PingSample>(), t.onTick(20_000_000))
        assertEquals(emptyList<PingSample>(), t.onReply(5, 1.0))
        assertEquals(emptyList<PingSample>(), t.finish(50))
    }

    @Test fun trackerFinishUsesTheSummary() {
        val t = PingTracker(intervalMs = 1000, timeoutMs = 2000, count = 5)
        t.onReply(1, 10.0)
        t.onReply(4, 40.0)
        assertEquals(listOf(s(2, null), s(3, null), s(4, 40.0), s(5, null)), t.finish(5))
        val nothing = PingTracker(1000, 2000, 5)
        assertEquals(emptyList<PingSample>(), nothing.finish(null))
        val unknownHost = PingTracker(1000, 2000, 5)
        assertEquals(0, unknownHost.finish(0).size)
    }

    @Test fun trackerSurvivesHostileSequenceNumbers() {
        val t = PingTracker(intervalMs = 200, timeoutMs = 2000, count = 0)
        assertEquals(emptyList<PingSample>(), t.onReply(-5, 1.0))
        assertEquals(emptyList<PingSample>(), t.onReply(Int.MAX_VALUE, 1.0))
        assertEquals(emptyList<PingSample>(), t.onReply(999_999, 1.0))
        for (i in 2..6000) t.onReply(i * 2, 1.0)                     // far more early replies than are ever kept
        assertEquals(listOf(s(1, 1.0)), t.onReply(1, 1.0))
        assertTrue(t.finish(100_000_000).size <= 100_001)
    }

    // ── Statistics ──

    @Test fun statistics() {
        val st = NetMath.stats(listOf(10.0, null, 20.0, 30.0))
        assertEquals(4, st.sent)
        assertEquals(3, st.received)
        assertEquals(1, st.lost)
        assertEquals(25.0, st.lossPercent, 1e-9)
        assertEquals(10.0, st.min!!, 1e-9)
        assertEquals(20.0, st.avg!!, 1e-9)
        assertEquals(30.0, st.max!!, 1e-9)
        assertEquals(20.0, st.median!!, 1e-9)
        assertEquals(10.0, st.jitter!!, 1e-9)
        assertEquals(8.16496580927726, st.stddev!!, 1e-9)
    }

    @Test fun statisticsEdges() {
        val empty = NetMath.stats(emptyList())
        assertEquals(0, empty.sent)
        assertEquals(0.0, empty.lossPercent, 1e-9)
        assertNull(empty.min); assertNull(empty.avg); assertNull(empty.max); assertNull(empty.stddev); assertNull(empty.jitter); assertNull(empty.median)

        val allLost = NetMath.stats(listOf(null, null, null))
        assertEquals(100.0, allLost.lossPercent, 1e-9)
        assertNull(allLost.avg)

        val one = NetMath.stats(listOf(7.5))
        assertEquals(7.5, one.avg!!, 1e-9)
        assertEquals(0.0, one.stddev!!, 1e-9)
        assertNull(one.jitter)

        assertEquals(2.5, NetMath.median(listOf(4.0, 1.0, 3.0, 2.0))!!, 1e-9)
        assertEquals(3.0, NetMath.median(listOf(5.0, 1.0, 3.0))!!, 1e-9)
        assertEquals(4.0, NetMath.jitter(listOf(10.0, 14.0, 10.0, 14.0))!!, 1e-9)
        assertEquals(0.0, NetMath.jitter(listOf(5.0, 5.0, 5.0))!!, 1e-9)
        // NaN from a broken measurement is treated as a loss, not as a number.
        assertEquals(1, NetMath.stats(listOf(Double.NaN, 5.0)).received)
        assertEquals(0.0, NetMath.lossPercent(0, 0), 1e-9)
        assertEquals(0.0, NetMath.lossPercent(5, 9), 1e-9)
        assertEquals(100.0, NetMath.lossPercent(5, -2), 1e-9)
    }

    @Test fun formatting() {
        assertEquals("–", NetMath.ms(null))
        assertEquals("0.45 ms", NetMath.ms(0.45))
        assertEquals("12.3 ms", NetMath.ms(12.3))
        assertEquals("250 ms", NetMath.ms(250.2))
        assertEquals("0%", NetMath.percent(0.0))
        assertEquals("2.5%", NetMath.percent(2.5))
        assertEquals("25%", NetMath.percent(25.0))
        assertEquals("–", NetMath.percent(null))
    }

    // ── Verdict of the packet loss test ──

    @Test fun verdictHealthy() {
        val v = LossVerdict.verdict(TargetLoss(120, 120), TargetLoss(120, 120), null)
        assertTrue(v, v.startsWith("No meaningful packet loss"))
    }

    @Test fun verdictLocalLoss() {
        val v = LossVerdict.verdict(TargetLoss(120, 108), TargetLoss(120, 107), null)
        assertTrue(v, v.contains("local network"))
        assertTrue(v, v.contains("10%"))
        assertTrue(v, v.contains("ISP is not to blame"))
    }

    @Test fun verdictIspLoss() {
        val v = LossVerdict.verdict(TargetLoss(120, 120), TargetLoss(120, 108), null)
        assertTrue(v, v.contains("local network is clean"))
        assertTrue(v, v.contains("ISP"))
    }

    @Test fun verdictBoth() {
        val v = LossVerdict.verdict(TargetLoss(200, 190), TargetLoss(200, 160), null)
        assertTrue(v, v.startsWith("Two problems"))
    }

    @Test fun verdictRouterSilent() {
        val clean = LossVerdict.verdict(TargetLoss(120, 0), TargetLoss(120, 120), null)
        assertTrue(clean, clean.contains("does not answer ping"))
        assertTrue(clean, clean.contains("look healthy"))
        val lossy = LossVerdict.verdict(TargetLoss(120, 0), TargetLoss(120, 100), null)
        assertTrue(lossy, lossy.contains("does not answer ping"))
        assertTrue(lossy, lossy.contains("were lost"))
    }

    @Test fun verdictWithoutGateway() {
        val lossy = LossVerdict.verdict(null, TargetLoss(120, 100), null)
        assertTrue(lossy, lossy.startsWith("No local router was found"))
        val clean = LossVerdict.verdict(null, TargetLoss(120, 120), null)
        assertTrue(clean, clean.startsWith("No packet loss to the internet"))
    }

    @Test fun verdictOnlyTheHost() {
        val v = LossVerdict.verdict(TargetLoss(120, 120), TargetLoss(120, 120), TargetLoss(120, 60), "srv.example")
        assertTrue(v, v.contains("Only srv.example loses packets (50%)"))
        val silent = LossVerdict.verdict(TargetLoss(120, 120), TargetLoss(120, 120), TargetLoss(120, 0), "srv.example")
        assertTrue(silent, silent.contains("did not answer ping at all"))
    }

    @Test fun verdictNeedsData() {
        assertTrue(LossVerdict.verdict(TargetLoss(5, 5), TargetLoss(5, 5), null).startsWith("Not enough probes"))
        assertTrue(LossVerdict.verdict(null, null, null).startsWith("Not enough probes"))
        assertTrue(LossVerdict.verdict(TargetLoss(120, 0), TargetLoss(120, 0), TargetLoss(120, 0)).startsWith("Nothing answered"))
        assertTrue(LossVerdict.verdict(null, TargetLoss(120, 0), null).startsWith("Nothing answered"))
    }
}
