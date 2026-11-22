package com.adone.app.feature.webadmin

import com.adone.app.feature.webadmin.domain.AlertEvent
import com.adone.app.feature.webadmin.domain.CheckRecord
import com.adone.app.feature.webadmin.domain.ChunkedInputStream
import com.adone.app.feature.webadmin.domain.Expiry
import com.adone.app.feature.webadmin.domain.HttpParse
import com.adone.app.feature.webadmin.domain.Incident
import com.adone.app.feature.webadmin.domain.PageVersion
import com.adone.app.feature.webadmin.domain.Site
import com.adone.app.feature.webadmin.domain.SiteData
import com.adone.app.feature.webadmin.domain.SiteForm
import com.adone.app.feature.webadmin.domain.SiteState
import com.adone.app.feature.webadmin.domain.SiteStatus
import com.adone.app.feature.webadmin.domain.Uptime
import com.adone.app.feature.webadmin.domain.Watch
import com.adone.app.feature.webadmin.domain.WebJson
import com.adone.app.feature.webadmin.domain.WebSettings
import com.adone.app.feature.webadmin.domain.WebUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class WebDomainTest {

    // ── URLs ─────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun normaliseAddsHttpsAndCleansUp() {
        assertEquals("https://example.com/", WebUrls.normalise("example.com"))
        assertEquals("https://example.com/", WebUrls.normalise("  Example.COM  "))
        assertEquals("http://example.com:8080/path?x=1", WebUrls.normalise("HTTP://Example.COM:8080/path?x=1#frag"))
        assertEquals("https://example.com/?q=1", WebUrls.normalise("https://example.com?q=1"))
        assertEquals("https://example.com/", WebUrls.normalise("https://user:secret@example.com/"))
    }

    @Test fun normaliseRefusesWhatIsNotAWebAddress() {
        assertNull(WebUrls.normalise(""))
        assertNull(WebUrls.normalise("not a url"))
        assertNull(WebUrls.normalise("ftp://example.com/file"))
        assertNull(WebUrls.normalise("javascript:alert(1)"))
        assertNull(WebUrls.normalise("https://exa mple.com"))
        assertNull(WebUrls.normalise("https://example.com:99999/"))
        assertNull(WebUrls.normalise("https://a..b/"))
        assertNull(WebUrls.normalise("https://" + "a".repeat(3000) + ".com"))
        assertNull(WebUrls.normalise("-.-"))
    }

    @Test fun parseHandlesPortsAndIpv6() {
        val p = WebUrls.parse("https://[::1]:8443/x")!!
        assertEquals("::1", p.host); assertEquals(8443, p.port); assertEquals("[::1]:8443", p.hostHeader)
        assertEquals("https://[::1]:8443/x", p.toString())
        val q = WebUrls.parse("http://example.com")!!
        assertEquals(80, q.port); assertEquals("/", q.path); assertEquals("example.com", q.hostHeader); assertFalse(q.https)
        assertEquals("http://example.com", q.origin)
    }

    @Test fun resolveRelativeLinks() {
        val base = "https://example.com/a/b.html"
        assertEquals("https://example.com/a/page.html", WebUrls.resolve(base, "page.html"))
        assertEquals("https://example.com/c.png", WebUrls.resolve(base, "../c.png"))
        assertEquals("https://example.com/x?y=1", WebUrls.resolve(base, "/x?y=1#z"))
        assertEquals("https://cdn.example.net/lib.js", WebUrls.resolve(base, "//cdn.example.net/lib.js"))
        assertEquals("http://other.org/", WebUrls.resolve(base, "http://other.org"))
        assertEquals("https://example.com/x", WebUrls.resolve(base, "../../../x"))
        assertEquals("https://example.com/a/with%20space.html", WebUrls.resolve(base, "with space.html"))
    }

    @Test fun resolveSkipsLinksThatAreNotWebPages() {
        val base = "https://example.com/"
        assertNull(WebUrls.resolve(base, "mailto:a@b.c"))
        assertNull(WebUrls.resolve(base, "javascript:void(0)"))
        assertNull(WebUrls.resolve(base, "tel:+911234567890"))
        assertNull(WebUrls.resolve(base, "data:text/html;base64,AAAA"))
        assertNull(WebUrls.resolve(base, "#top"))
        assertNull(WebUrls.resolve(base, ""))
        assertNull(WebUrls.resolve(base, "x".repeat(5000)))
    }

    @Test fun registrableDomainUsesBuiltInSuffixes() {
        assertEquals("example.com", WebUrls.registrableDomain("www.example.com"))
        assertEquals("example.co.in", WebUrls.registrableDomain("shop.example.co.in"))
        assertEquals("example.co.uk", WebUrls.registrableDomain("a.b.example.co.uk"))
        assertEquals("example.com.au", WebUrls.registrableDomain("example.com.au"))
        assertEquals("example.org.in", WebUrls.registrableDomain("mail.example.org.in"))
        assertEquals("example.net.in", WebUrls.registrableDomain("EXAMPLE.net.in."))
        assertEquals("localhost", WebUrls.registrableDomain("localhost"))
        assertEquals("192.168.1.10", WebUrls.registrableDomain("192.168.1.10"))
        assertEquals("co.uk", WebUrls.registrableDomain("co.uk"))
        assertTrue(WebUrls.isIp("10.0.0.1")); assertTrue(WebUrls.isIp("::1")); assertFalse(WebUrls.isIp("1.2.3")); assertFalse(WebUrls.isIp("999.1.1.1"))
        assertTrue(WebUrls.sameSite("www.example.com", "example.com")); assertFalse(WebUrls.sameSite("a.example.com", "example.com"))
    }

    // ── Uptime, incidents, expiry ────────────────────────────────────────────────────────────────────────────

    private val now = 1_700_000_000_000L
    private val site = Site(id = "s1", name = "Site", url = "https://example.com/")

    @Test fun uptimePercentCountsChecksInTheWindow() {
        val h = listOf(
            CheckRecord(now - 40 * Uptime.HOUR, 500, 100, false, "HTTP 500"), // outside 24 h
            CheckRecord(now - 20 * Uptime.HOUR, 200, 100, true),
            CheckRecord(now - 10 * Uptime.HOUR, 0, 100, false, "timeout"),
            CheckRecord(now - 2 * Uptime.HOUR, 200, 100, true),
            CheckRecord(now - Uptime.HOUR, 200, 300, true),
        )
        assertEquals(75.0, Uptime.percent(h, now, Uptime.DAY)!!, 0.0001)
        assertEquals(60.0, Uptime.percent(h, now, 7 * Uptime.DAY)!!, 0.0001)
        assertNull(Uptime.percent(emptyList(), now, Uptime.DAY))
        assertNull(Uptime.percent(h, now - 100 * Uptime.DAY, Uptime.DAY))
        assertEquals("75.00%", Uptime.formatPercent(75.0))
        assertEquals("100%", Uptime.formatPercent(100.0))
        assertEquals("99.99%", Uptime.formatPercent(99.999))
        assertEquals("—", Uptime.formatPercent(null))
        assertEquals(listOf(100L, 100L, 300L), Uptime.recentMs(h))
        assertEquals(166L, Uptime.averageMs(h, now, Uptime.DAY))
    }

    @Test fun oneFailureIsNotAnIncident() {
        var s = Uptime.step(SiteState(), emptyList(), false, now, "timeout")
        assertEquals(Uptime.Event.NONE, s.event); assertFalse(s.state.down); assertEquals(1, s.state.consecutiveFailures)
        s = Uptime.step(s.state, s.incidents, true, now + 1000, "")
        assertEquals(Uptime.Event.NONE, s.event); assertEquals(0, s.state.consecutiveFailures); assertTrue(s.incidents.isEmpty())
    }

    @Test fun twoFailuresOpenAnIncidentDatedFromTheFirstAndRecoveryClosesIt() {
        var s = Uptime.step(SiteState(), emptyList(), false, now, "HTTP 503")
        s = Uptime.step(s.state, s.incidents, false, now + 900_000, "HTTP 503")
        assertEquals(Uptime.Event.WENT_DOWN, s.event); assertTrue(s.state.down)
        assertEquals(listOf(Incident(now, 0, "HTTP 503")), s.incidents)
        // Staying down raises nothing more.
        s = Uptime.step(s.state, s.incidents, false, now + 1_800_000, "HTTP 503")
        assertEquals(Uptime.Event.NONE, s.event); assertEquals(1, s.incidents.size)
        s = Uptime.step(s.state, s.incidents, true, now + 2_700_000, "")
        assertEquals(Uptime.Event.RECOVERED, s.event); assertFalse(s.state.down)
        assertEquals(now + 2_700_000, s.incidents.single().recoveredAt)
        // And a later single failure starts counting from scratch.
        s = Uptime.step(s.state, s.incidents, false, now + 3_600_000, "timeout")
        assertEquals(Uptime.Event.NONE, s.event); assertEquals(now + 3_600_000, s.state.firstFailureAt)
    }

    @Test fun slowAlertNeedsTwoSlowChecksAndFiresOnce() {
        var s = Uptime.slowStep(SiteState(), 5000, 3000)
        assertFalse(s.alert)
        s = Uptime.slowStep(s.state, 4000, 3000)
        assertTrue(s.alert); assertTrue(s.state.slow)
        s = Uptime.slowStep(s.state, 4000, 3000)
        assertFalse(s.alert)
        s = Uptime.slowStep(s.state, 100, 3000)
        assertFalse(s.state.slow); assertEquals(0, s.state.consecutiveSlow)
    }

    @Test fun statusAndDueAndJudge() {
        assertEquals(SiteStatus.UNKNOWN, Uptime.status(site, SiteData()))
        assertEquals(SiteStatus.UP, Uptime.status(site, SiteData(history = listOf(CheckRecord(now, 200, 200, true)))))
        assertEquals(SiteStatus.SLOW, Uptime.status(site, SiteData(history = listOf(CheckRecord(now, 200, 5000, true)))))
        assertEquals(SiteStatus.DOWN, Uptime.status(site, SiteData(history = listOf(CheckRecord(now, 500, 200, false, "HTTP 500")))))
        assertEquals(SiteStatus.UP, Uptime.status(site.copy(watch = Watch(responseTime = false)), SiteData(history = listOf(CheckRecord(now, 200, 5000, true)))))

        assertTrue(Uptime.isDue(site, SiteState(), now))
        assertTrue(Uptime.isDue(site, SiteState(lastCheckAt = now - 59 * 60_000L), now))
        assertFalse(Uptime.isDue(site, SiteState(lastCheckAt = now - 30 * 60_000L), now))
        assertTrue("a clock that went backwards must not stop checks", Uptime.isDue(site, SiteState(lastCheckAt = now + 60_000L), now))

        assertEquals("", Uptime.judge(site, 200, "<p>ok</p>", null))
        assertEquals("HTTP 301 (expected 200)", Uptime.judge(site, 301, "", null))
        assertEquals("", Uptime.judge(site.copy(expectedStatus = 0), 302, "", null))
        assertEquals("HTTP 500", Uptime.judge(site.copy(expectedStatus = 0), 500, "", null))
        assertEquals("", Uptime.judge(site.copy(keyword = "Welcome"), 200, "<h1>welcome back</h1>", null))
        assertTrue(Uptime.judge(site.copy(keyword = "Welcome"), 200, "<h1>maintenance</h1>", null).startsWith("Keyword"))
        assertTrue(Uptime.judge(site.copy(keyword = "Welcome"), 200, null, null).startsWith("Keyword"))
        assertEquals("No answer in time", Uptime.judge(site, 0, null, "No answer in time"))
    }

    @Test fun historyIsBounded() {
        var h = emptyList<CheckRecord>()
        repeat(Site.HISTORY_LIMIT + 50) { h = Uptime.appendHistory(h, CheckRecord(it.toLong(), 200, 1, true)) }
        assertEquals(Site.HISTORY_LIMIT, h.size)
        assertEquals(50L, h.first().at)
    }

    @Test fun expiryThresholdsFireOncePerStep() {
        assertEquals(-1, Expiry.bucket(45)); assertEquals(30, Expiry.bucket(30)); assertEquals(30, Expiry.bucket(15))
        assertEquals(14, Expiry.bucket(14)); assertEquals(7, Expiry.bucket(7)); assertEquals(3, Expiry.bucket(2)); assertEquals(1, Expiry.bucket(1))
        assertEquals(1, Expiry.bucket(0)); assertEquals(0, Expiry.bucket(-3))

        var d = Expiry.due(29, -1)
        assertTrue(d.notify); assertEquals(30, d.notified)
        d = Expiry.due(20, d.notified)
        assertFalse("already announced for 30 days", d.notify); assertEquals(30, d.notified)
        d = Expiry.due(14, d.notified)
        assertTrue(d.notify); assertEquals(14, d.notified)
        d = Expiry.due(-1, 1)
        assertTrue(d.notify); assertEquals(0, d.notified)
        d = Expiry.due(-5, 0)
        assertFalse(d.notify)
        // Renewed: the memory is cleared so the next cycle alerts again.
        d = Expiry.due(80, 14)
        assertFalse(d.notify); assertEquals(-1, d.notified)

        assertEquals(1, Expiry.daysLeft(now + 36 * Uptime.HOUR, now))
        assertEquals(0, Expiry.daysLeft(now + 3 * Uptime.HOUR, now))
        assertEquals(-1, Expiry.daysLeft(now - Uptime.HOUR, now))
        assertEquals("expires today", Expiry.phrase(0)); assertEquals("expired 2 days ago", Expiry.phrase(-2)); assertEquals("expires in 9 days", Expiry.phrase(9))
    }

    // ── Raw HTTP parsing ─────────────────────────────────────────────────────────────────────────────────────

    @Test fun parseHeadReadsStatusAndRepeatedHeaders() {
        val h = HttpParse.parseHead("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nSet-Cookie: a=1\r\nset-cookie: b=2\r\nX-Folded: one\r\n two\r\n\r\n")!!
        assertEquals(200, h.status); assertEquals("OK", h.reason)
        assertEquals(listOf("a=1", "b=2"), h.headers.values("Set-Cookie"))
        assertEquals("text/html; charset=utf-8", h.headers.first("content-type"))
        assertEquals("one two", h.headers.first("x-folded"))
        assertTrue(h.headers.has("SET-COOKIE")); assertFalse(h.headers.has("Server"))
    }

    @Test fun parseHeadToleratesBareLineFeedsAndRefusesWhatIsNotHttp() {
        val h = HttpParse.parseHead("HTTP/1.0 404\nX: y\nbroken line without colon\n: empty name\n\n")!!
        assertEquals(404, h.status); assertEquals("", h.reason); assertEquals(1, h.headers.all.size)
        assertNull(HttpParse.parseHead("SSH-2.0-OpenSSH_8.9\r\n"))
        assertNull(HttpParse.parseHead("HTTP/1.1 abc Nope\r\n\r\n"))
        assertNull(HttpParse.parseHead("HTTP/1.1 999 Odd\r\n\r\n"))
        assertNull(HttpParse.parseHead(""))
        assertNull(HttpParse.parseHead("HTTP/1.1"))
    }

    @Test fun parseHeadCapsTheNumberOfHeaders() {
        val text = "HTTP/1.1 200 OK\r\n" + (1..5000).joinToString("") { "X-$it: v\r\n" } + "\r\n"
        assertEquals(HttpParse.MAX_HEADERS, HttpParse.parseHead(text)!!.headers.all.size)
    }

    @Test fun headEndAndSmallHelpers() {
        val a = "HTTP/1.1 200 OK\r\nA: b\r\n\r\nBODY".toByteArray()
        assertEquals(a.size - 4, HttpParse.headEnd(a, a.size))
        val b = "HTTP/1.1 200 OK\nA: b\n\nBODY".toByteArray()
        assertEquals(b.size - 4, HttpParse.headEnd(b, b.size))
        assertEquals(-1, HttpParse.headEnd(a, 10))
        assertTrue(HttpParse.isRedirect(301)); assertTrue(HttpParse.isRedirect(308)); assertFalse(HttpParse.isRedirect(304)); assertFalse(HttpParse.isRedirect(200))
        assertTrue(HttpParse.hasNoBody("HEAD", 200)); assertTrue(HttpParse.hasNoBody("GET", 204)); assertFalse(HttpParse.hasNoBody("GET", 200))
        assertEquals(Charsets.ISO_8859_1, HttpParse.charsetOf("text/html; charset=ISO-8859-1"))
        assertEquals(Charsets.UTF_8, HttpParse.charsetOf("text/html; charset=no-such-charset-xx"))
        assertEquals(Charsets.UTF_8, HttpParse.charsetOf(null))
        assertTrue(HttpParse.isHtml("Text/HTML; charset=utf-8")); assertFalse(HttpParse.isHtml("application/json")); assertFalse(HttpParse.isHtml(null))
    }

    private fun dechunk(raw: String): String = String(ChunkedInputStream(ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1))).readBytes(), Charsets.ISO_8859_1)

    @Test fun chunkedBodiesAreDecoded() {
        assertEquals("Wikipedia", dechunk("4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n"))
        assertEquals("Wikipedia", dechunk("4;ext=1\r\nWiki\r\n5\r\npedia\r\n0\r\nTrailer: x\r\n\r\n"))
        assertEquals("Wikipedia", dechunk("4\nWiki\n5\npedia\n0\n\n"))
        assertEquals("", dechunk("0\r\n\r\n"))
        assertEquals("A".repeat(255), dechunk("FF\r\n" + "A".repeat(255) + "\r\n0\r\n\r\n"))
    }

    @Test fun malformedChunksFailInsteadOfHangingOrOverReading() {
        for (bad in listOf("zz\r\nabc\r\n0\r\n\r\n", "5\r\nab", "", "-5\r\nabcde\r\n", "FFFFFFFFFFFFFFFFFF\r\nabc", "9".repeat(3000) + "\r\n")) {
            try { dechunk(bad); fail("expected a failure for: ${bad.take(20)}") } catch (e: IOException) { /* expected */ }
        }
    }

    // ── Stored files ─────────────────────────────────────────────────────────────────────────────────────────

    private val full = Site(
        id = "0b6c1c9e-1111-2222-3333-444455556666", name = "Shop", url = "https://shop.example.co.in/", intervalMin = 15,
        watch = Watch(uptime = true, responseTime = false, ssl = true, domain = false, content = true, headers = true),
        slowMs = 1500, expectedStatus = 0, keyword = "Cart", alerts = false, expectedPorts = listOf(80, 443),
        changeStart = "<main>", changeStop = "</main>", dkimSelectors = "s1, google", createdAt = 123L,
    )

    @Test fun sitesSurviveARoundTrip() {
        assertEquals(listOf(full, site), WebJson.sitesFromText(WebJson.sitesToText(listOf(full, site))))
    }

    @Test fun damagedSiteFilesAreReadSafely() {
        assertTrue(WebJson.sitesFromText("not json").isEmpty())
        assertTrue(WebJson.sitesFromText("{}").isEmpty())
        assertTrue(WebJson.sitesFromText("").isEmpty())
        assertTrue(WebJson.sitesFromText("[".repeat(5000)).isEmpty())
        val odd = """[
            {"id":"../../etc/passwd","url":"https://x.com","name":"path"},
            {"id":"ok-1","url":"javascript:alert(1)","name":"bad url"},
            {"id":"ok-2","url":"example.com","name":"","intervalMin":7,"slowMs":-5,"expectedStatus":9000,"expectedPorts":[22,31337,"x"]},
            {"id":"ok-2","url":"https://dup.example.com","name":"duplicate id"},
            "not an object", 42, null
        ]"""
        val sites = WebJson.sitesFromText(odd)
        assertEquals(1, sites.size)
        val s = sites[0]
        assertEquals("ok-2", s.id); assertEquals("https://example.com/", s.url); assertEquals("https://example.com/", s.name)
        assertEquals(60, s.intervalMin); assertEquals(100, s.slowMs); assertEquals(200, s.expectedStatus); assertEquals(listOf(22), s.expectedPorts)
    }

    @Test fun siteDataSurvivesARoundTripAndIsBounded() {
        val data = SiteData(
            SiteState(
                lastCheckAt = now, consecutiveFailures = 2, down = true, firstFailureAt = now - 5, consecutiveSlow = 1, slow = false,
                sslCheckedAt = 1, sslNotAfter = 2, sslFingerprint = "AA:BB", sslIssuer = "R11", sslNotified = 14,
                domainCheckedAt = 3, domainExpiry = 4, domainRegistrar = "Registrar \"Q\"", domainNotified = 30, contentHash = "abc",
                headers = listOf("strict-transport-security"), headersKnown = true, finalUrl = "https://example.com/home",
                mailCheckedAt = 5, spf = "v=spf1 -all", dmarc = "v=DMARC1; p=reject", mailKnown = true, lastTimings = "DNS 1 ms", lastChain = listOf("301  a → b"),
            ),
            listOf(CheckRecord(1, 200, 120, true), CheckRecord(2, 0, 10_000, false, "timeout ☃ \"quoted\""), CheckRecord(3, 503, 80, false, "HTTP 503")),
            listOf(Incident(2, 0, "timeout")),
        )
        assertEquals(data, WebJson.dataFromText(WebJson.dataToText(data)))

        val many = SiteData(history = (1..600).map { CheckRecord(it.toLong(), 200, 1, true) })
        val back = WebJson.dataFromText(WebJson.dataToText(many))
        assertEquals(Site.HISTORY_LIMIT, back.history.size); assertEquals(101L, back.history.first().at)

        assertEquals(SiteData(), WebJson.dataFromText("garbage"))
        assertEquals(SiteData(), WebJson.dataFromText("{\"state\":7,\"history\":\"x\",\"incidents\":{}}"))
        assertEquals(listOf(CheckRecord(1, 200, 5, true, "")), WebJson.dataFromText("{\"history\":[[1,200,5,1,\"\"],\"junk\",{},[]]}").history)
    }

    @Test fun alertsSettingsAndVersionsRoundTrip() {
        val alerts = (1..350).map { AlertEvent("id$it", "s1", "Site", "down", "Site is down", "detail $it", it.toLong(), it % 2 == 0) }
        val back = WebJson.alertsFromText(WebJson.alertsToText(alerts))
        assertEquals(WebJson.MAX_ALERTS, back.size); assertEquals(alerts.last(), back.last()); assertEquals("id51", back.first().id)
        assertTrue(WebJson.alertsFromText("{{{").isEmpty())

        val settings = WebSettings("AIzaSyA-1234567890abcdefghijklmnopqrstu", setOf("example.com", "shop.example.co.in"))
        assertEquals(settings, WebJson.settingsFromText(WebJson.settingsToText(settings)))
        val odd = WebJson.settingsFromText("{\"psiKey\":\"has spaces & symbols\",\"authorisedHosts\":[\"Example.COM\",\"\",5]}")
        assertEquals("", odd.psiKey); assertEquals(setOf("example.com", "5"), odd.authorisedHosts)
        assertEquals(WebSettings(), WebJson.settingsFromText("[]"))

        val versions = (1..8).map { PageVersion(it.toLong(), "h$it", "text $it\nline two { } [ ]") }
        val v = WebJson.versionsFromText(WebJson.versionsToText(versions))
        assertEquals(5, v.size); assertEquals(versions.takeLast(5), v)
    }

    // ── Form ─────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun formValidation() {
        val e = SiteForm(name = " ", url = "not a url").validate()
        assertNotNull(e.name); assertNotNull(e.url); assertNull(e.slowMs); assertNull(e.expectedStatus); assertTrue(e.any)
        assertNotNull(SiteForm(name = "A", url = "example.com", slowMs = "50").validate().slowMs)
        assertNotNull(SiteForm(name = "A", url = "example.com", slowMs = "").validate().slowMs)
        assertNotNull(SiteForm(name = "A", url = "example.com", expectedStatus = "700").validate().expectedStatus)
        assertNotNull(SiteForm(name = "A", url = "example.com", expectedStatus = "abc").validate().expectedStatus)
        assertNotNull(SiteForm(name = "x".repeat(81), url = "example.com").validate().name)
        assertFalse(SiteForm(name = "A", url = "example.com", expectedStatus = "").validate().any)
        assertFalse(SiteForm(name = "A", url = "http://192.168.1.1:8080/admin").validate().any)
    }

    @Test fun formBecomesASiteAndBack() {
        val created = SiteForm(name = " Blog ", url = "example.com", expectedStatus = "", expectedPorts = "443, 22, 7, x").toSite(null, "id-1", 5)
        assertEquals("id-1", created.id); assertEquals("Blog", created.name); assertEquals("https://example.com/", created.url)
        assertEquals(0, created.expectedStatus); assertEquals(listOf(22, 443), created.expectedPorts); assertEquals(5L, created.createdAt)
        assertEquals(full, SiteForm.of(full).toSite(full, "ignored", 999))
        assertEquals(site, SiteForm.of(site).toSite(site, "ignored", 999))
    }
}
