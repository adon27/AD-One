package com.adone.app.feature.webadmin

import com.adone.app.feature.webadmin.domain.ChangeDetect
import com.adone.app.feature.webadmin.domain.DiffLine
import com.adone.app.feature.webadmin.domain.Disclosed
import com.adone.app.feature.webadmin.domain.Finding
import com.adone.app.feature.webadmin.domain.HeaderSet
import com.adone.app.feature.webadmin.domain.Html
import com.adone.app.feature.webadmin.domain.Level
import com.adone.app.feature.webadmin.domain.LinkKind
import com.adone.app.feature.webadmin.domain.PageVersion
import com.adone.app.feature.webadmin.domain.Passive
import com.adone.app.feature.webadmin.domain.PixelDiff
import com.adone.app.feature.webadmin.domain.Ports
import com.adone.app.feature.webadmin.domain.ProbeAnswer
import com.adone.app.feature.webadmin.domain.Robots
import com.adone.app.feature.webadmin.domain.SecurityHeaders
import com.adone.app.feature.webadmin.domain.Seo
import com.adone.app.feature.webadmin.domain.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WebPageRulesTest {

    private val page = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <title>  Test &amp; Page </title>
        <meta name="description" content="A description that is long enough to be acceptable for the audit rules used here.">
        <meta name=viewport content="width=device-width, initial-scale=1">
        <meta property="og:title" content="T"><meta property="og:description" content="D"><meta property="og:image" content="https://example.com/i.png">
        <meta name="twitter:card" content="summary">
        <link rel="canonical" href="https://example.com/page">
        <link rel="stylesheet" href="/css/site.css">
        <script type="application/ld+json">{"@type":"Organization","a":"<a href='/fake'>"}</script>
        <script src="/js/app.js"></script>
        <base href="https://example.com/dir/">
        </head>
        <body>
        <!-- <a href="/commented">no</a> -->
        <h1>Heading</h1><h2>Sub</h2><h4>Skip</h4>
        <a href="about.html">About</a>
        <a href='/contact?x=1#frag'>Contact</a>
        <a href=https://other.example.org/x>Other</a>
        <a href="mailto:a@b.c">mail</a><a href="javascript:void(0)">js</a><a href="#top">top</a>
        <img src="/img/a.png" alt="A"><img src="b.png">
        <p>Hello   world</p><script>var x = "<a href='/inscript'>";</script><style>p{color:red}</style>
        <p>Second &lt;line&gt;</p>
        </body></html>
    """.trimIndent()

    private fun headers(vararg h: Pair<String, String>) = HeaderSet(h.toList())
    private fun List<Finding>.titled(prefix: String): Finding? = firstOrNull { it.title.startsWith(prefix) }

    // ── HTML ─────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun factsAreReadFromARealisticPage() {
        val f = Html.facts(page)
        assertEquals("Test & Page", f.title); assertEquals(1, f.titleCount)
        assertTrue(f.metaDescription!!.startsWith("A description"))
        assertEquals(listOf(1, 2, 4), f.headings); assertEquals(1, f.h1Count)
        assertEquals("https://example.com/page", f.canonical)
        assertEquals("en", f.lang)
        assertEquals("width=device-width, initial-scale=1", f.viewport)
        assertEquals(3, f.og.size); assertEquals("summary", f.twitter["twitter:card"])
        assertEquals(2, f.images); assertEquals(1, f.imagesWithAlt)
        assertEquals(1, f.jsonLd); assertEquals(1, f.scripts); assertEquals(1, f.stylesheets)
        assertEquals("https://example.com/dir/", f.baseHref)
    }

    @Test fun linksAreResolvedAndNothingInsideScriptsOrCommentsCounts() {
        val links = Html.links(Html.facts(page), "https://example.com/dir/index.html")
        val urls = links.map { it.url }
        assertEquals(
            listOf(
                "https://example.com/page", "https://example.com/css/site.css", "https://example.com/js/app.js",
                "https://example.com/dir/about.html", "https://example.com/contact?x=1", "https://other.example.org/x",
                "https://example.com/img/a.png", "https://example.com/dir/b.png",
            ),
            urls,
        )
        assertEquals(LinkKind.A, links.first { it.url.endsWith("about.html") }.kind)
        assertEquals(LinkKind.IMG, links.first { it.url.endsWith("b.png") }.kind)
        assertEquals(LinkKind.SCRIPT, links.first { it.url.endsWith("app.js") }.kind)
        assertTrue(urls.none { it.contains("fake") || it.contains("commented") || it.contains("inscript") })
    }

    @Test fun visibleTextDropsMarkupScriptsAndHead() {
        val text = Html.visibleText(page)
        val lines = text.split('\n')
        assertTrue(lines.contains("Heading")); assertTrue(lines.contains("Hello world")); assertTrue(lines.contains("Second <line>"))
        assertFalse(text.contains("var x")); assertFalse(text.contains("color:red")); assertFalse(text.contains("commented")); assertFalse(text.contains("Test & Page"))
        assertFalse(text.contains("Organization"))
        // A page that never closes <head> still has its body read.
        assertEquals("Body text", Html.visibleText("<html><head><title>t</title><body><p>Body text</p>"))
    }

    @Test fun entitiesAreDecoded() {
        assertEquals("&<AB &bogus;&", Html.decodeEntities("&amp;&lt;&#65;&#x42;&nbsp;&bogus;&"))
        assertEquals("no entities", Html.decodeEntities("no entities"))
        assertEquals("&#99999999999;", Html.decodeEntities("&#99999999999;"))
    }

    @Test fun hostileHtmlNeverThrowsOrHangs() {
        val samples = listOf(
            "", "<", "<<<<<<", "<a href=\"x", "<a href='", "<!-- never closed", "<script>while(1){}", "</", "<a/ / / />", "<a =>", "<a b=c d>",
            "<" .repeat(200_000), "<a " + "x=1 ".repeat(20_000) + ">", "<p>".repeat(50_000), "<div " + "\"".repeat(10_001) + ">",
            "<title>" + "t".repeat(500_000), "\u0000<a\u0000href=x>", "<A HREF=\"HTTPS://EXAMPLE.COM/UP\">x</A>",
        )
        for (s in samples) {
            val f = Html.facts(s)
            Html.links(f, "https://example.com/")
            Html.visibleText(s)
        }
        assertEquals("x", Html.facts("<a href=\"x").links.single().href)
        assertEquals(listOf("https://example.com/UP"), Html.links(Html.facts("<A HREF=\"HTTPS://EXAMPLE.COM/UP\">x</A>"), "https://example.com/").map { it.url })
        assertTrue(Html.facts("<title>" + "t".repeat(500_000)).title!!.length <= 200_000)
        assertTrue(Html.visibleText("<p>" + "word ".repeat(200_000)).toByteArray().size <= 200 * 1024)
    }

    // ── robots.txt ───────────────────────────────────────────────────────────────────────────────────────────

    private val robotsTxt = """
        # comment
        User-agent: *
        Disallow: /private/
        Allow: /private/public.html
        Disallow: /*.pdf$
        Disallow: /tmp

        User-agent: adone
        Disallow: /only-adone/

        Sitemap: https://example.com/sitemap.xml
    """.trimIndent()

    @Test fun robotsRulesForAllCrawlers() {
        val r = Robots.parse(robotsTxt, "googlebot")
        assertFalse(r.allows("/private/x")); assertTrue(r.allows("/private/public.html"))
        assertFalse(r.allows("/docs/file.pdf")); assertTrue(r.allows("/docs/file.pdf?x=1"))
        assertFalse(r.allows("/tmp/x")); assertFalse(r.allows("/tmp")); assertTrue(r.allows("/")); assertTrue(r.allows(""))
        assertTrue(r.allows("/only-adone/a"))
        assertEquals(listOf("https://example.com/sitemap.xml"), r.sitemaps)
    }

    @Test fun robotsGroupForThisAppWinsOverTheWildcardGroup() {
        val r = Robots.parse(robotsTxt)
        assertFalse(r.allows("/only-adone/a")); assertTrue(r.allows("/private/x"))
    }

    @Test fun robotsEdgeCases() {
        assertTrue(Robots.parse("User-agent: *\nDisallow:").allows("/anything"))
        assertFalse(Robots.parse("User-agent: *\nDisallow: /").allows("/anything"))
        assertFalse(Robots.parse("User-agent: a\nUser-agent: *\nDisallow: /x").allows("/x/y"))
        assertTrue(Robots.parse("Disallow: /x").allows("/x")) // a rule before any User-agent line belongs to nobody
        assertTrue(Robots.parse("<html><body>Not found</body></html>").allows("/x"))
        assertTrue(Robots.matches("/a*b*c", "/a1b2c3")); assertFalse(Robots.matches("/a*b*c$", "/a1b2c3")); assertTrue(Robots.matches("/a*b*c$", "/a1b2c"))
        assertTrue(Robots.matches("/exact$", "/exact")); assertFalse(Robots.matches("/exact$", "/exact/more"))
        // A huge hostile file is cut off, not processed for ever.
        val big = "User-agent: *\n" + (1..100_000).joinToString("\n") { "Disallow: /p$it" }
        val parsed = Robots.parse(big)
        assertEquals(2000, parsed.rules.size); assertFalse(parsed.allows("/p1999")); assertTrue(parsed.allows("/q1"))
        assertFalse(Robots.matches("/" + "*a".repeat(2000), "/" + "b".repeat(5000)))
    }

    // ── SEO ──────────────────────────────────────────────────────────────────────────────────────────────────

    private fun seoInput(html: String, hdr: HeaderSet = headers("Content-Encoding" to "gzip", "Cache-Control" to "max-age=600"), robotsBlocks: Boolean = false) = Seo.Input(
        url = "https://example.com/dir/index.html", finalUrl = "https://example.com/dir/index.html", status = 200, redirects = 0, headers = hdr, html = html,
        wireBytes = 2000, decodedBytes = html.length.toLong(), truncated = false, robotsFound = true, robotsBlocksPage = robotsBlocks, sitemapFound = true, sitemapsInRobots = 1,
        httpRedirectsToHttps = true,
    )

    @Test fun seoAuditOfTheSamplePage() {
        val f = Seo.audit(seoInput(page))
        assertEquals(Level.WARN, f.titled("Title is very short")!!.level)
        assertEquals(Level.PASS, f.titled("Meta description (")!!.level)
        assertEquals(Level.PASS, f.titled("One <h1> heading")!!.level)
        assertEquals(Level.WARN, f.titled("Heading levels skip from <h2> to <h4>")!!.level)
        assertEquals(Level.PASS, f.titled("Canonical link")!!.level)
        assertEquals(Level.PASS, f.titled("Language declared")!!.level)
        assertEquals(Level.PASS, f.titled("Viewport")!!.level)
        assertEquals(Level.PASS, f.titled("Open Graph tags")!!.level)
        assertEquals(Level.PASS, f.titled("Twitter card")!!.level)
        assertEquals(Level.FAIL, f.titled("1 of 2 images have no alt attribute")!!.level)
        assertEquals(Level.INFO, f.titled("2 internal and 1 external links")!!.level)
        assertEquals(Level.PASS, f.titled("Structured data present")!!.level)
        assertEquals(Level.PASS, f.titled("Compression")!!.level)
        assertEquals(Level.PASS, f.titled("Cache-Control")!!.level)
        assertEquals(Level.PASS, f.titled("robots.txt found")!!.level)
        assertEquals(Level.PASS, f.titled("Sitemap found")!!.level)
        assertTrue("every failure and warning says how to fix it", f.filter { it.level == Level.FAIL || it.level == Level.WARN }.all { it.fix.isNotBlank() })
    }

    @Test fun seoAuditOfAnEmptyAndABlockedPage() {
        val f = Seo.audit(seoInput("", headers()))
        assertEquals(Level.FAIL, f.titled("Title missing")!!.level)
        assertEquals(Level.FAIL, f.titled("No <h1> heading")!!.level)
        assertEquals(Level.FAIL, f.titled("Viewport meta tag missing")!!.level)
        assertEquals(Level.WARN, f.titled("Meta description missing")!!.level)
        assertEquals(Level.WARN, f.titled("No cache headers")!!.level)
        val blocked = Seo.audit(seoInput("<html><head><meta name=robots content='NOINDEX, nofollow'></head></html>", robotsBlocks = true))
        assertEquals(Level.FAIL, blocked.titled("Page asks not to be indexed")!!.level)
        assertEquals(Level.FAIL, blocked.titled("robots.txt blocks this page")!!.level)
        assertNull(Seo.headingSkip(listOf(1, 2, 3, 2, 3))); assertEquals(2 to 4, Seo.headingSkip(listOf(1, 2, 4))); assertNull(Seo.headingSkip(emptyList()))
    }

    // ── Security headers ─────────────────────────────────────────────────────────────────────────────────────

    private val goodHeaders = headers(
        "Strict-Transport-Security" to "max-age=31536000; includeSubDomains; preload",
        "Content-Security-Policy" to "default-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'",
        "X-Content-Type-Options" to "nosniff", "Referrer-Policy" to "strict-origin-when-cross-origin",
        "Permissions-Policy" to "camera=(), microphone=()", "Cross-Origin-Opener-Policy" to "same-origin", "Server" to "nginx",
        "Set-Cookie" to "sid=topsecretvalue; Path=/; Secure; HttpOnly; SameSite=Strict",
    )

    @Test fun wellConfiguredSitePassesEveryRule() {
        val f = SecurityHeaders.analyse(SecurityHeaders.Input(goodHeaders, https = true, httpRedirectsToHttps = true))
        assertTrue(f.filter { it.level == Level.FAIL || it.level == Level.WARN }.joinToString { it.title }, f.none { it.level == Level.FAIL || it.level == Level.WARN })
        assertEquals(100, SecurityHeaders.score(f))
        assertTrue("cookie values are never shown", f.none { it.title.contains("topsecretvalue") || it.detail.contains("topsecretvalue") || it.fix.contains("topsecretvalue") })
    }

    @Test fun bareSiteFailsTheCoreHeaders() {
        val f = SecurityHeaders.analyse(SecurityHeaders.Input(headers("Server" to "Apache/2.2.15 (CentOS) OpenSSL/1.0.1e PHP/5.4.16"), https = true, httpRedirectsToHttps = false))
        for (t in listOf("http:// does not redirect", "Strict-Transport-Security missing", "Content-Security-Policy missing", "Framing not restricted", "X-Content-Type-Options missing")) {
            assertEquals(t, Level.FAIL, f.titled(t)!!.level)
        }
        assertEquals(Level.WARN, f.titled("Software versions disclosed")!!.level)
        assertEquals(3, f.count { it.title == "Appears end-of-life, verify" })
        assertTrue(f.filter { it.level == Level.FAIL || it.level == Level.WARN }.all { it.fix.isNotBlank() })
        assertTrue(SecurityHeaders.score(f) < 40)
        val plain = SecurityHeaders.analyse(SecurityHeaders.Input(headers(), https = false))
        assertNotNull(plain.titled("Page served over plain HTTP")); assertNull("HSTS is meaningless over http", plain.titled("Strict-Transport-Security"))
    }

    @Test fun hstsAndCspDetails() {
        val h = SecurityHeaders.parseHsts("max-age=\"600\" ; IncludeSubDomains")
        assertEquals(600L, h.maxAge); assertTrue(h.includeSubDomains); assertFalse(h.preload)
        assertNull(SecurityHeaders.parseHsts("includeSubDomains").maxAge)
        fun csp(v: String) = SecurityHeaders.analyse(SecurityHeaders.Input(headers("Content-Security-Policy" to v), https = true)).titled("Content-Security-Policy")!!
        val weak = csp("default-src *; script-src 'self' 'unsafe-inline' 'unsafe-eval'")
        assertEquals(Level.WARN, weak.level); assertTrue(weak.detail.contains("unsafe-inline")); assertTrue(weak.detail.contains("unsafe-eval"))
        assertTrue(csp("script-src https: 'self'; object-src 'none'; base-uri 'none'").detail.contains("wildcard"))
        // With a nonce the browser ignores 'unsafe-inline', so it is not a weakness.
        assertEquals(Level.PASS, csp("script-src 'nonce-r4nd0m' 'unsafe-inline'; object-src 'none'; base-uri 'none'").level)
        assertEquals(Level.WARN, csp("img-src 'self'").level)
        val short = SecurityHeaders.analyse(SecurityHeaders.Input(headers("Strict-Transport-Security" to "max-age=300"), https = true)).titled("Strict-Transport-Security")!!
        assertEquals(Level.WARN, short.level)
        val off = SecurityHeaders.analyse(SecurityHeaders.Input(headers("Strict-Transport-Security" to "max-age=0"), https = true)).titled("Strict-Transport-Security")!!
        assertEquals(Level.FAIL, off.level)
        assertEquals(listOf("default-src", "script-src"), SecurityHeaders.parseCsp("default-src 'self';; SCRIPT-SRC a b ; default-src *").keys.toList())
    }

    @Test fun cookieFlags() {
        fun cookie(line: String) = SecurityHeaders.analyse(SecurityHeaders.Input(headers("Set-Cookie" to line), https = true)).first { it.title.startsWith("Cookie ") }
        val missing = cookie("sid=abc123; Path=/; HttpOnly")
        assertEquals(Level.FAIL, missing.level); assertTrue(missing.title.contains("Secure")); assertTrue(missing.title.contains("SameSite")); assertFalse(missing.title.contains("HttpOnly"))
        assertFalse((missing.title + missing.detail + missing.fix).contains("abc123"))
        assertEquals(Level.PASS, cookie("id=1; secure; httponly; samesite=Lax").level)
        assertEquals(Level.WARN, cookie("pref=dark; Secure; SameSite=Lax").level)
        assertTrue(cookie("x=1; SameSite=None").title.contains("SameSite=None without Secure"))
        assertNull(SecurityHeaders.parseCookie("=novalue")); assertNull(SecurityHeaders.parseCookie(""))
    }

    @Test fun versionDisclosureAndEndOfLifeTable() {
        val d = SecurityHeaders.disclosed(headers("Server" to "Apache/2.2.15 (CentOS) OpenSSL/1.0.1e PHP/5.4.16", "X-Powered-By" to "PHP/5.4.16", "X-AspNet-Version" to "4.0.30319"))
        assertEquals(listOf("Apache", "OpenSSL", "PHP", "PHP", "ASP.NET"), d.map { it.product })
        assertEquals("1.0.1e", d[1].version)
        fun eol(product: String, version: String) = SecurityHeaders.endOfLife(Disclosed(product, version, "Server")) != null
        assertTrue(eol("PHP", "7.4.33")); assertTrue(eol("PHP", "8.1.2")); assertFalse(eol("PHP", "8.2.0")); assertFalse(eol("PHP", "8.4.1"))
        assertTrue(eol("Apache", "2.2.34")); assertFalse(eol("Apache", "2.4.58"))
        assertTrue(eol("nginx", "1.18.0")); assertFalse(eol("nginx", "1.20.0")); assertFalse(eol("nginx", "1.27.3"))
        assertTrue(eol("OpenSSL", "1.1.1w")); assertFalse(eol("OpenSSL", "3.0.13"))
        assertTrue(eol("Microsoft-IIS", "8.5")); assertFalse(eol("Microsoft-IIS", "10.0"))
        assertFalse(eol("cloudflare", "1.0")); assertFalse(eol("Unknown", "x.y"))
        assertTrue(SecurityHeaders.disclosed(headers("Server" to "cloudflare")).isEmpty())
    }

    @Test fun watchedHeadersAndMixedContent() {
        assertEquals(listOf("strict-transport-security", "x-frame-options"), SecurityHeaders.present(headers("X-Frame-Options" to "DENY", "STRICT-TRANSPORT-SECURITY" to "max-age=1", "X-Other" to "1")))
        assertEquals(listOf("strict-transport-security"), SecurityHeaders.removed(listOf("strict-transport-security", "content-security-policy", "x-made-up"), listOf("content-security-policy")))
        assertTrue(SecurityHeaders.removed(emptyList(), listOf("x-frame-options")).isEmpty())
        val facts = Html.facts("<script src=\"http://cdn.example.com/a.js\"></script><a href=\"http://example.org\">x</a><img src=\"https://ok.example/x.png\"><link rel=stylesheet href=HTTP://old.example/s.css>")
        assertEquals(listOf("http://cdn.example.com/a.js", "HTTP://old.example/s.css"), SecurityHeaders.mixedContent(facts))
        val f = SecurityHeaders.analyse(SecurityHeaders.Input(goodHeaders, https = true, facts = facts))
        assertEquals(Level.FAIL, f.titled("Mixed content: 2 resources")!!.level)
    }

    // ── Passive assessment ───────────────────────────────────────────────────────────────────────────────────

    private fun answer(path: String, status: Int, type: String, body: String) = ProbeAnswer(path, status, type, body.toByteArray(Charsets.ISO_8859_1))
    private val softNotFound = "<!DOCTYPE html><html><body>Page not found. ref: refs/heads/main APP_KEY=x phpinfo() PK</body></html>"

    @Test fun exposedFilesAreRecognisedBySignature() {
        assertEquals(Severity.HIGH, Passive.judge(answer("/.git/HEAD", 200, "text/plain", "ref: refs/heads/main\n"))!!.severity)
        assertEquals(Severity.HIGH, Passive.judge(answer("/.git/HEAD", 200, "", "0123456789abcdef0123456789abcdef01234567\n"))!!.severity)
        val env = Passive.judge(answer("/.env", 200, "application/octet-stream", "APP_ENV=production\nDB_PASSWORD=hunter2\n"))!!
        assertEquals(Severity.HIGH, env.severity); assertFalse("secrets are never quoted", (env.title + env.detail + env.fix).contains("hunter2"))
        assertEquals(Severity.LOW, Passive.judge(ProbeAnswer("/.DS_Store", 200, "application/octet-stream", byteArrayOf(0, 0, 0, 1, 'B'.code.toByte(), 'u'.code.toByte(), 'd'.code.toByte(), '1'.code.toByte(), 0, 0)))!!.severity)
        assertEquals(Severity.MEDIUM, Passive.judge(answer("/server-status", 200, "text/html", "<html><title>Apache Server Status for example.com</title>"))!!.severity)
        assertEquals(Severity.MEDIUM, Passive.judge(answer("/phpinfo.php", 200, "text/html", "<html><title>phpinfo()</title><h1>PHP Version 7.4.3</h1>"))!!.severity)
        val wp = Passive.judge(answer("/wp-config.php.bak", 200, "text/plain", "<?php define('DB_PASSWORD', 's3cret');"))!!
        assertEquals(Severity.HIGH, wp.severity); assertFalse((wp.title + wp.detail + wp.fix).contains("s3cret"))
        assertEquals(Severity.HIGH, Passive.judge(answer("/backup.zip", 200, "application/zip", "PK\u0003\u0004rest"))!!.severity)
        assertEquals(Level.PASS, Passive.judge(answer("/.well-known/security.txt", 200, "text/plain", "Contact: mailto:security@example.com\nExpires: 2027-01-01T00:00:00Z"))!!.level)
        assertEquals(Severity.LOW, Passive.judge(answer("/readme.html", 200, "text/html", "<html><h1>WordPress</h1>"))!!.severity)
        assertEquals(Severity.LOW, Passive.judge(answer("/xmlrpc.php", 405, "text/plain", "XML-RPC server accepts POST requests only."))!!.severity)
        val users = Passive.judge(answer("/wp-json/wp/v2/users", 200, "application/json", "[{\"id\":1,\"name\":\"sitekeeper\",\"slug\":\"sitekeeper\"}]"))!!
        assertEquals(Severity.MEDIUM, users.severity); assertFalse((users.title + users.detail + users.fix).contains("sitekeeper"))
    }

    @Test fun sitesThatAnswer200ToEverythingAreNotFlagged() {
        for (path in Passive.PATHS + Passive.WORDPRESS_PATHS - "/readme.html") {
            assertNull(path, Passive.judge(answer(path, 200, "text/html; charset=utf-8", softNotFound)))
            assertNull(path, Passive.judge(answer(path, 404, "text/plain", "ref: refs/heads/main\nAPP_KEY=x\nContact: a\nPK\u0003\u0004")))
            assertNull(path, Passive.judge(answer(path, 302, "", "")))
            assertNull(path, Passive.judge(answer(path, 200, "text/plain", "")))
        }
        assertNull(Passive.judge(answer("/made-up", 200, "text/plain", "ref: refs/heads/main")))
        assertTrue("the run stays small", Passive.PATHS.size + Passive.WORDPRESS_PATHS.size + 6 <= Passive.MAX_REQUESTS)
    }

    @Test fun passiveReportOrdersBySeverityAndSaysWhenNothingWasFound() {
        val facts = Html.facts("<html><head><meta name=generator content='WordPress 6.4.2'><title>Home</title></head><body><link href='/wp-content/x.css'></body></html>")
        val headerFindings = SecurityHeaders.analyse(SecurityHeaders.Input(headers("Server" to "nginx/1.14.2"), https = true, httpRedirectsToHttps = true))
        val tls = listOf(Finding(Level.FAIL, "TLSv1 is accepted", "obsolete", "Disable TLS 1.0 and 1.1 on the server."), Finding(Level.PASS, "TLSv1.3 is accepted"))
        val report = Passive.report("<html>/wp-content/</html>", facts, headers("Server" to "nginx/1.14.2"), headerFindings, tls, listOf(
            answer("/.git/HEAD", 200, "text/plain", "ref: refs/heads/main\n"), answer("/.well-known/security.txt", 404, "text/html", "nope"), answer("/security.txt", 404, "text/html", "nope"),
        ))
        assertEquals("Git repository is exposed", report.first().title); assertEquals(Severity.HIGH, report.first().severity)
        assertEquals(Severity.MEDIUM, report.titled("Outdated TLS: TLSv1 is accepted")!!.severity)
        assertEquals(Severity.MEDIUM, report.titled("Appears end-of-life")!!.severity)
        assertNotNull(report.titled("No security.txt")); assertNotNull(report.titled("WordPress detected")); assertNotNull(report.titled("Software versions disclosed"))
        assertNull("passing TLS checks are not findings", report.titled("TLSv1.3"))
        assertTrue(report.all { it.severity != null })
        val severities = report.map { it.severity!!.ordinal }
        assertEquals(severities.sortedDescending(), severities)

        val clean = Passive.report("<html></html>", Html.facts("<html></html>"), headers(), emptyList(), emptyList(), listOf(answer("/.well-known/security.txt", 200, "text/plain", "Contact: mailto:s@example.com")))
        assertNotNull(clean.titled("security.txt is published")); assertNotNull(clean.titled("Nothing notable"))
        assertTrue(Passive.directoryListing("<html><head><title>Index of /</title></head>", Html.facts("<title>Index of /</title>")))
        assertFalse(Passive.directoryListing("<html><title>Home</title>", Html.facts("<title>Home</title>")))
    }

    // ── Ports ────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun portListIsFixedAndFindingsFollowTheBaseline() {
        assertEquals(listOf(21, 22, 23, 25, 53, 80, 110, 143, 443, 465, 587, 993, 995, 1433, 3306, 3389, 5432, 5900, 6379, 8080, 8443, 9200, 27017), Ports.LIST.map { it.port })
        assertEquals(setOf(21, 23, 1433, 3306, 3389, 5432, 5900, 6379, 9200, 27017), Ports.LIST.filter { it.risky }.map { it.port }.toSet())
        assertTrue(Ports.MAX_PARALLEL <= 8); assertEquals(2000, Ports.TIMEOUT_MS)
        assertEquals(listOf(22, 80, 443), Ports.parseBaseline("443, 22 ,80; 99999, abc, 22, 1-1024"))
        fun result(port: Int, state: Ports.State) = Ports.Result(Ports.LIST.first { it.port == port }, state)
        val f = Ports.findings(listOf(result(22, Ports.State.OPEN), result(443, Ports.State.OPEN), result(3306, Ports.State.OPEN), result(80, Ports.State.CLOSED), result(25, Ports.State.NO_ANSWER)), listOf(80, 443))
        assertEquals(Level.FAIL, f.titled("3306 MySQL")!!.level)
        assertEquals(Level.WARN, f.titled("22 SSH is open (not in your expected list)")!!.level)
        assertEquals(Level.PASS, f.titled("443 HTTPS is open")!!.level)
        assertEquals(Level.WARN, f.titled("80 is expected to be open")!!.level)
        assertNotNull(f.titled("1 closed, 1 gave no answer"))
        val none = Ports.findings(listOf(result(22, Ports.State.CLOSED)), emptyList())
        assertNotNull(none.titled("No port of the list is open"))
        assertEquals(Level.PASS, Ports.findings(listOf(result(22, Ports.State.OPEN)), emptyList()).titled("22 SSH is open")!!.level)
    }

    // ── Change detection and pictures ────────────────────────────────────────────────────────────────────────

    @Test fun hashSliceAndVersions() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ChangeDetect.sha256("abc"))
        assertEquals("body text", ChangeDetect.slice("Header NAV Start: body text END footer", "start:", "END"))
        assertEquals("Header NAV Start: body text", ChangeDetect.slice("Header NAV Start: body text END footer", "", "END"))
        assertEquals("whole text", ChangeDetect.slice("  whole text ", "missing-marker", "also-missing"))
        assertEquals("b", ChangeDetect.slice("END a START b", "START", "END")) // a stop marker before the start marker is not used
        assertEquals("Price 10", ChangeDetect.snapshot("<html><body><nav>Menu</nav><p>BEGIN</p><p>Price   10</p><p>FINISH</p><script>t=1</script></body></html>", "BEGIN", "FINISH"))
        var v = emptyList<PageVersion>()
        (1..8).forEach { v = ChangeDetect.addVersion(v, PageVersion(it.toLong(), "h$it", "t")) }
        assertEquals(5, v.size); assertEquals("h4", v.first().hash)
        assertTrue("an unchanged page adds no version", ChangeDetect.addVersion(v, PageVersion(99, "h8", "t")) === v)
    }

    @Test fun lineDiff() {
        val d = ChangeDetect.diff("a\nb\nc", "a\nx\nc")
        assertEquals(1, d.added); assertEquals(1, d.removed); assertFalse(d.approximate)
        assertEquals(listOf(DiffLine(' ', "a"), DiffLine('-', "b"), DiffLine('+', "x"), DiffLine(' ', "c")), d.lines)
        val same = ChangeDetect.diff("a\nb", "a\nb")
        assertEquals(0, same.added); assertEquals(0, same.removed); assertTrue(same.lines.isEmpty())
        val fromEmpty = ChangeDetect.diff("", "x\ny")
        assertEquals(2, fromEmpty.added); assertEquals(0, fromEmpty.removed)
        val moved = ChangeDetect.diff("one\ntwo\nthree\nfour", "one\nthree\nfour\nfive")
        assertEquals(1, moved.added); assertEquals(1, moved.removed)
        assertTrue(moved.lines.contains(DiffLine('-', "two"))); assertTrue(moved.lines.contains(DiffLine('+', "five")))
    }

    @Test fun hugeDiffFallsBackAndStaysBounded() {
        val old = (1..3000).joinToString("\n") { "old line $it" }
        val new = (1..3000).joinToString("\n") { "new line $it" }
        val d = ChangeDetect.diff(old, new)
        assertTrue(d.approximate); assertEquals(3000, d.added); assertEquals(3000, d.removed); assertTrue(d.lines.size <= 401)
        val long = ChangeDetect.diff("x", "y".repeat(10_000))
        assertTrue(long.lines.all { it.text.length <= 300 })
    }

    @Test fun pixelDifference() {
        val before = intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF101010.toInt(), 0xFF808080.toInt())
        val after = intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF151515.toInt(), 0xFF808080.toInt())
        val r = PixelDiff.compare(before, after)
        assertEquals(1, r.changedPixels); assertEquals(25.0, r.percent, 0.0001)
        assertEquals(PixelDiff.MARK, r.highlight[1]); assertEquals(0xFFA0A0A0.toInt(), r.highlight[0])
        assertEquals(0.0, PixelDiff.compare(before, before).percent, 0.0)
        assertEquals(0.0, PixelDiff.compare(IntArray(0), IntArray(0)).percent, 0.0)
        try { PixelDiff.compare(IntArray(4), IntArray(5)); fail("sizes differ") } catch (e: IllegalArgumentException) { /* expected */ }
    }
}
