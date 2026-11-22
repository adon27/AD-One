package com.adone.app.feature.nettools

import com.adone.app.feature.nettools.domain.ServerChoice
import com.adone.app.feature.nettools.domain.SpeedHistory
import com.adone.app.feature.nettools.domain.SpeedMath
import com.adone.app.feature.nettools.domain.SpeedMode
import com.adone.app.feature.nettools.domain.SpeedRecord
import com.adone.app.feature.nettools.domain.SpeedServer
import com.adone.app.feature.nettools.domain.SpeedUrls
import com.adone.app.feature.nettools.domain.ThroughputMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SpeedDomainTest {

    // ── Throughput ──

    @Test fun megabitsPerSecond() {
        assertEquals(100.0, SpeedMath.mbps(12_500_000, 1000), 1e-9)
        assertEquals(8.0, SpeedMath.mbps(1_000_000, 1000), 1e-9)
        assertEquals(0.0, SpeedMath.mbps(1_000_000, 0), 1e-9)
        assertEquals(0.0, SpeedMath.mbps(-5, 1000), 1e-9)
        assertEquals(0.0, SpeedMath.mbps(5, -1000), 1e-9)
    }

    /** A line that crawls at 8 Mbps for the first second (TCP ramp-up) and then carries a steady 100 Mbps. */
    private fun rampThenSteady(): ThroughputMeter {
        val m = ThroughputMeter()
        var t = 200L
        while (t <= 10_000) {
            m.add(t, if (t <= 1000) t * 1000 else 1_000_000 + (t - 1000) * 12_500)
            t += 200
        }
        return m
    }

    @Test fun firstSecondIsLeftOut() {
        val m = rampThenSteady()
        assertEquals(100.0, m.mbps(), 1e-6)
        // Counting the ramp-up would report less than the line carries.
        // (113.3 MB between the first reading at 0.2 s and the last at 10 s = 92.49 Mbps.)
        assertEquals(92.49, m.mbps(discardMs = 0), 0.01)
        assertEquals(100.0, m.instant(), 1e-6)
        assertEquals(113_500_000L, m.totalBytes)
        assertEquals(10_000L, m.elapsedMs)
    }

    @Test fun shortRunsFallBackToTheWholeRun() {
        val m = ThroughputMeter()
        assertEquals(0.0, m.mbps(), 1e-9)
        assertEquals(0.0, m.instant(), 1e-9)
        m.add(200, 100_000)
        assertEquals(0.0, m.mbps(), 1e-9)
        m.add(400, 200_000)
        assertEquals(4.0, m.mbps(), 1e-9)
        // 1200 ms in all: only 200 ms lie after the first second, too little to stand on its own.
        m.add(1000, 500_000)
        m.add(1200, 600_000)
        assertEquals(4.0, m.mbps(), 1e-9)
    }

    @Test fun meterIgnoresReadingsThatGoBackwards() {
        val m = ThroughputMeter()
        m.add(200, 1000)
        m.add(200, 5000)        // same instant
        m.add(100, 9000)        // earlier
        m.add(400, 500)         // counter went down
        assertEquals(1000L, m.totalBytes)
        assertEquals(200L, m.elapsedMs)
        m.add(400, 3000)
        assertEquals(3000L, m.totalBytes)
    }

    @Test fun stalledTransferReadsZeroInstantly() {
        val m = ThroughputMeter()
        m.add(200, 1_000_000)
        m.add(400, 2_000_000)
        for (t in 600L..3000L step 200) m.add(t, 2_000_000)
        assertEquals(0.0, m.instant(), 1e-9)
    }

    // ── Data use ──

    @Test fun dataEstimates() {
        assertEquals(150_000_000L, SpeedMath.estimateBytes(SpeedMode.STANDARD, 1, 100.0, 20.0))
        assertEquals(750_000_000L, SpeedMath.estimateBytes(SpeedMode.STABILITY_5, 1, 100.0, 20.0))
        assertEquals(2_250_000_000L, SpeedMath.estimateBytes(SpeedMode.MONITOR_15, 1, 100.0, 20.0))
        assertEquals(900_000_000L, SpeedMath.estimateBytes(SpeedMode.STRESS, 1, 100.0, 20.0))
        assertEquals(4_500_000_000L, SpeedMath.estimateBytes(SpeedMode.STRESS, 5, 100.0, 20.0))
        assertEquals(13_500_000_000L, SpeedMath.estimateBytes(SpeedMode.STRESS, 15, 100.0, 20.0))
        // Out-of-range input is clamped, not trusted.
        assertEquals(SpeedMath.estimateBytes(SpeedMode.STRESS, 15, 100.0, 20.0), SpeedMath.estimateBytes(SpeedMode.STRESS, 9999, 100.0, 20.0))
        assertEquals(0L, SpeedMath.estimateBytes(SpeedMode.STANDARD, 1, -50.0, -1.0))
        assertEquals(10 to 10, SpeedMath.seconds(SpeedMode.STANDARD, 1))
        assertEquals(150 to 150, SpeedMath.seconds(SpeedMode.MONITOR_15, 1))
    }

    @Test fun modesDescribeTheirSchedule() {
        assertEquals(0, SpeedMode.STANDARD.bursts)
        assertEquals(10, SpeedMode.STABILITY_5.bursts)   // every 30 s for 5 minutes
        assertEquals(30, SpeedMode.MONITOR_15.bursts)    // every 30 s for 15 minutes
        assertEquals(5 * 60, SpeedMode.STABILITY_5.bursts * SpeedMode.BURST_EVERY_S)
        assertEquals(15 * 60, SpeedMode.MONITOR_15.bursts * SpeedMode.BURST_EVERY_S)
        assertEquals(SpeedMode.STANDARD, SpeedMode.of("nonsense"))
        assertEquals(SpeedMode.STRESS, SpeedMode.of("STRESS"))
    }

    @Test fun burstStatistics() {
        val s = SpeedMath.burstStats(listOf(100.0, 100.0, 40.0, null, 0.0, 100.0))!!
        assertEquals(6, s.samples)
        assertEquals(2, s.outages)
        assertEquals(1, s.dips)
        assertEquals(40.0, s.min, 1e-9)
        assertEquals(85.0, s.avg, 1e-9)
        assertEquals(100.0, s.max, 1e-9)
        assertEquals(25.98076211353316, s.stddev, 1e-9)

        assertNull(SpeedMath.burstStats(emptyList()))
        val dead = SpeedMath.burstStats(listOf(null, null, Double.NaN))!!
        assertEquals(3, dead.outages)
        assertEquals(0.0, dead.avg, 1e-9)
        val steady = SpeedMath.burstStats(listOf(50.0, 51.0, 49.0))!!
        assertEquals(0, steady.dips)
        assertEquals(0, steady.outages)
    }

    @Test fun formatting() {
        assertEquals("999 B", SpeedMath.formatBytes(999))
        assertEquals("2 kB", SpeedMath.formatBytes(2000))
        assertEquals("1.5 MB", SpeedMath.formatBytes(1_500_000))
        assertEquals("150 MB", SpeedMath.formatBytes(150_000_000))
        assertEquals("2.00 GB", SpeedMath.formatBytes(2_000_000_000))
        assertEquals("–", SpeedMath.formatMbps(null))
        assertEquals("5.13", SpeedMath.formatMbps(5.126))
        assertEquals("55.4", SpeedMath.formatMbps(55.4))
        assertEquals("250", SpeedMath.formatMbps(250.4))
    }

    @Test fun gaugeScale() {
        assertEquals(0f, SpeedMath.gaugeFraction(0.0), 1e-6f)
        assertEquals(0f, SpeedMath.gaugeFraction(-3.0), 1e-6f)
        assertEquals(0f, SpeedMath.gaugeFraction(Double.NaN), 1e-6f)
        assertEquals(1f, SpeedMath.gaugeFraction(1000.0), 1e-6f)
        assertEquals(1f, SpeedMath.gaugeFraction(50_000.0), 1e-6f)
        assertTrue(SpeedMath.gaugeFraction(10.0) < SpeedMath.gaugeFraction(100.0))
        assertTrue(SpeedMath.gaugeFraction(1.0) > 0.05f)
    }

    // ── Server choice ──

    private fun base(text: String): String? = ((SpeedUrls.choose(text) as? ServerChoice.Ok)?.server as? SpeedServer.Libre)?.base

    @Test fun emptyServerMeansCloudflare() {
        assertEquals(ServerChoice.Ok(SpeedServer.Cloudflare), SpeedUrls.choose(""))
        assertEquals(ServerChoice.Ok(SpeedServer.Cloudflare), SpeedUrls.choose("   "))
        assertEquals("speed.cloudflare.com", SpeedUrls.host(SpeedServer.Cloudflare))
        assertEquals("https://speed.cloudflare.com/__down?bytes=25000000", SpeedUrls.down(SpeedServer.Cloudflare, 25_000_000, 1))
        assertEquals("https://speed.cloudflare.com/__down?bytes=100000000", SpeedUrls.down(SpeedServer.Cloudflare, 9_999_999_999, 1))
        assertEquals("https://speed.cloudflare.com/__up", SpeedUrls.up(SpeedServer.Cloudflare, 1))
        assertEquals("https://speed.cloudflare.com/__down?bytes=0", SpeedUrls.ping(SpeedServer.Cloudflare, 1))
    }

    @Test fun customServerIsNormalised() {
        assertEquals("https://speed.example.com/backend/", base("speed.example.com/backend"))
        assertEquals("https://speed.example.com/backend/", base("https://Speed.Example.com/backend/"))
        assertEquals("https://speed.example.com:8443/backend/", base("https://speed.example.com:8443/backend/"))
        assertEquals("https://speed.example.com/", base("https://speed.example.com:443"))
        assertEquals("https://203.0.113.5/", base("203.0.113.5"))
        val server = SpeedServer.Libre("https://speed.example.com:8443/backend/")
        assertEquals("speed.example.com", SpeedUrls.host(server))
        assertEquals("https://speed.example.com:8443/backend/garbage.php?ckSize=23&r=7", SpeedUrls.down(server, 25_000_000, 7))
        assertEquals("https://speed.example.com:8443/backend/garbage.php?ckSize=1&r=7", SpeedUrls.down(server, 10, 7))
        assertEquals("https://speed.example.com:8443/backend/empty.php?r=7", SpeedUrls.up(server, 7))
        assertEquals("https://speed.example.com:8443/backend/empty.php?r=8", SpeedUrls.ping(server, 8))
    }

    @Test fun customServerRefusesAnythingUnsafe() {
        val bad = listOf(
            "http://speed.example.com", "ftp://speed.example.com", "https://user:pw@speed.example.com", "https://speed.example.com/x?y=1",
            "https://speed.example.com/x#frag", "https://speed.example.com/../etc", "https://speed.example.com/a//b", "https://exa mple.com",
            "javascript:alert(1)", "https://", "https:///backend", "https://speed.example.com:99999/", "https://speed.example.com/<script>",
            "https://-bad-.example.com/", "https://speed.example.com/%2e%2e/", "x".repeat(300), "https://speed.example.com/\u0000",
        )
        for (b in bad) assertTrue("should be refused: [$b]", SpeedUrls.choose(b) is ServerChoice.Bad)
    }

    // ── History ──

    private val full = SpeedRecord(1_700_000_000_000, "STANDARD", "Wi-Fi · Home", 94.256, 18.1, 12.0, 1.5, 0.0, 150_000_000)
    private val partial = SpeedRecord(1_700_000_100_000, "STRESS", "Mobile data", 20.5, null, null, null, null, 5_000_000)

    @Test fun historyRoundTrip() {
        assertEquals(listOf(full, partial), SpeedHistory.decode(SpeedHistory.encode(listOf(full, partial))))
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode(SpeedHistory.encode(emptyList())))
    }

    @Test fun historyIsCappedAndOrdered() {
        var list = emptyList<SpeedRecord>()
        for (i in 1..250) list = SpeedHistory.add(list, full.copy(time = i.toLong()))
        assertEquals(SpeedHistory.MAX, list.size)
        assertEquals(250L, list.last().time)
        assertEquals(51L, list.first().time)
        val shuffled = SpeedHistory.encode(listOf(full.copy(time = 30), full.copy(time = 10), full.copy(time = 20)))
        assertEquals(listOf(10L, 20L, 30L), SpeedHistory.decode(shuffled).map { it.time })
    }

    @Test fun historySurvivesDamagedFiles() {
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode(""))
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode("not json at all"))
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode("[1,2,3]"))
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode("""{"items":"x"}"""))
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode("{\"items\":" + "[".repeat(50_000)))
        assertEquals(emptyList<SpeedRecord>(), SpeedHistory.decode("x".repeat(2_000_000)))

        val odd = """{"v":1,"items":[{"t":"x"},{"t":5,"m":"STANDARD","n":"Wi-Fi","d":1e99,"u":-5,"p":"abc","j":null,"b":-3},7,null,{"t":-1}]}"""
        val list = SpeedHistory.decode(odd)
        assertEquals(1, list.size)
        assertEquals(SpeedRecord(5, "STANDARD", "Wi-Fi", null, null, null, null, null, 0), list[0])

        val longName = """{"items":[{"t":9,"m":"STANDARD","n":"${"n".repeat(500)}"}]}"""
        assertEquals(60, SpeedHistory.decode(longName)[0].network.length)
    }

    @Test fun csvExport() {
        val csv = SpeedHistory.csv(listOf(full.copy(time = 0, network = "Wi-Fi · Home, 5G", loss = null), partial.copy(time = 86_400_000)), ZoneId.of("UTC"))
        val lines = csv.split("\r\n")
        assertEquals("date,mode,network,download_mbps,upload_mbps,ping_ms,jitter_ms,packet_loss_percent,data_used_bytes", lines[0])
        assertEquals("1970-01-01 00:00:00,Standard,\"Wi-Fi · Home, 5G\",94.26,18.10,12.00,1.50,,150000000", lines[1])
        assertEquals("1970-01-02 00:00:00,Stress test,Mobile data,20.50,,,,,5000000", lines[2])
        assertEquals("", lines[3])
        assertEquals(4, lines.size)
    }

    @Test fun csvCellsCannotBecomeFormulasOrBreakRows() {
        assertEquals("plain", SpeedHistory.cell("plain"))
        assertEquals("\"'=cmd()\"", SpeedHistory.cell("=cmd()"))
        assertEquals("\"'+1+1\"", SpeedHistory.cell("+1+1"))
        assertEquals("\"'@SUM(A1)\"", SpeedHistory.cell("@SUM(A1)"))
        assertEquals("\"'-2\"", SpeedHistory.cell("-2"))
        assertEquals("\"a\"\"b\"", SpeedHistory.cell("a\"b"))
        assertEquals("\"a,b\"", SpeedHistory.cell("a,b"))
        assertEquals("linebreak", SpeedHistory.cell("line\r\nbreak"))
        assertEquals(80, SpeedHistory.cell("y".repeat(500)).length)
        assertEquals("", SpeedHistory.cell(""))
    }
}
