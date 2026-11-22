package com.adone.app.feature.vault.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDomainsTest {
    private fun match(page: String, stored: String) = WebDomains.match(page, stored)

    // ── host parsing ──

    @Test fun hostOfAcceptsHostsAndHttpAddresses() {
        assertEquals("example.com", WebDomains.hostOf("example.com"))
        assertEquals("example.com", WebDomains.hostOf("  EXAMPLE.com  "))
        assertEquals("example.com", WebDomains.hostOf("https://example.com"))
        assertEquals("www.example.com", WebDomains.hostOf("http://www.example.com/login?next=/a#top"))
        assertEquals("example.com", WebDomains.hostOf("example.com/path"))
        assertEquals("example.com", WebDomains.hostOf("example.com."))
    }

    @Test fun portsAreDropped() {
        assertEquals("example.com", WebDomains.hostOf("https://example.com:8443/x"))
        assertEquals("example.com", WebDomains.hostOf("example.com:8080"))
        assertEquals("localhost", WebDomains.hostOf("http://localhost:3000"))
        assertNull(WebDomains.hostOf("example.com:"))
        assertNull(WebDomains.hostOf("example.com:80a"))
        assertEquals(SiteMatch.EXACT, match("example.com", "https://example.com:8443/admin"))
    }

    @Test fun userPartNeverBecomesTheHost() {
        assertEquals("evil.net", WebDomains.hostOf("https://example.com@evil.net/"))
        assertEquals("evil.net", WebDomains.hostOf("https://example.com:pw@evil.net/"))
        assertEquals(SiteMatch.NONE, match("example.com", "https://example.com@evil.net/"))
        // A backslash ends the host, as it does in browsers.
        assertEquals("evil.net", WebDomains.hostOf("https://evil.net\\@example.com/"))
    }

    @Test fun emptyAndGarbageAddressesHaveNoHost() {
        for (bad in listOf("", "   ", "http://", "https:///path", "not a url", "exa mple.com", "???", "mailto:me@example.com", "me@example.com",
            "javascript:alert(1)", "ftp://example.com", "androidapp://com.example.app", "file:///sdcard/x", "http://exa\u0000mple.com",
            "-bad-.com", "a..b.com", ".", "http://[::1", "x".repeat(3000))) {
            assertNull("\"$bad\"", WebDomains.hostOf(bad))
            assertEquals("\"$bad\"", SiteMatch.NONE, match("example.com", bad))
            assertEquals("\"$bad\"", SiteMatch.NONE, match(bad, "example.com"))
        }
    }

    @Test fun schemeOf() {
        assertEquals("https", WebDomains.schemeOf("HTTPS://example.com"))
        assertEquals("http", WebDomains.schemeOf("http://example.com"))
        assertEquals("", WebDomains.schemeOf("example.com"))
        assertEquals("", WebDomains.schemeOf("ftp://example.com"))
        assertEquals("", WebDomains.schemeOf(""))
    }

    @Test fun internationalNamesCompareInAsciiForm() {
        assertEquals("xn--bcher-kva.de", WebDomains.hostOf("https://bücher.de/"))
        assertEquals(SiteMatch.EXACT, match("xn--bcher-kva.de", "bücher.de"))
    }

    // ── matching ──

    @Test fun exactHost() {
        assertEquals(SiteMatch.EXACT, match("example.com", "https://example.com/login"))
        assertEquals(SiteMatch.EXACT, match("EXAMPLE.com", "example.com"))
    }

    @Test fun wwwAndSubdomainsAreTheSameSite() {
        assertEquals(SiteMatch.SAME_SITE, match("www.example.com", "https://example.com"))
        assertEquals(SiteMatch.SAME_SITE, match("example.com", "https://www.example.com"))
        assertEquals(SiteMatch.SAME_SITE, match("login.example.com", "https://accounts.example.com/x"))
        assertEquals(SiteMatch.SAME_SITE, match("a.b.c.example.com", "example.com"))
    }

    @Test fun differentRegistrableDomainNeverMatches() {
        assertEquals(SiteMatch.NONE, match("evil-example.com", "https://example.com"))
        assertEquals(SiteMatch.NONE, match("example.com.evil.net", "https://example.com"))
        assertEquals(SiteMatch.NONE, match("example.com", "https://example.com.evil.net"))
        assertEquals(SiteMatch.NONE, match("examp1e.com", "example.com"))
        assertEquals(SiteMatch.NONE, match("example.org", "example.com"))
        assertEquals(SiteMatch.NONE, match("notexample.com", "example.com"))
        assertEquals(SiteMatch.NONE, match("com", "example.com"))
    }

    @Test fun multiPartSuffixes() {
        assertEquals("example.co.uk", WebDomains.registrableDomain("login.example.co.uk"))
        assertEquals("example.co.in", WebDomains.registrableDomain("www.example.co.in"))
        assertEquals("example.com.au", WebDomains.registrableDomain("example.com.au"))
        assertEquals("example.com", WebDomains.registrableDomain("a.b.example.com"))
        assertNull(WebDomains.registrableDomain("co.uk"))
        assertEquals(SiteMatch.SAME_SITE, match("www.bank.co.in", "https://netbanking.bank.co.in"))
        // Two different owners under the same country suffix.
        assertEquals(SiteMatch.NONE, match("evil.co.uk", "https://bank.co.uk"))
        assertEquals(SiteMatch.NONE, match("evil.co.in", "https://bank.co.in"))
        assertEquals(SiteMatch.NONE, match("evil.com.au", "https://bank.com.au"))
        // The suffix itself is nobody's site.
        assertEquals(SiteMatch.NONE, match("co.uk", "https://bank.co.uk"))
    }

    @Test fun sharedHostingSubdomainsAreDifferentSites() {
        assertEquals(SiteMatch.NONE, match("attacker.github.io", "https://victim.github.io"))
        assertEquals(SiteMatch.EXACT, match("victim.github.io", "https://victim.github.io/app"))
        assertEquals("bucket.s3.amazonaws.com", WebDomains.registrableDomain("bucket.s3.amazonaws.com"))
        assertEquals(SiteMatch.NONE, match("a.s3.amazonaws.com", "b.s3.amazonaws.com"))
    }

    @Test fun ipAddressesOnlyMatchThemselves() {
        assertEquals(SiteMatch.EXACT, match("192.168.1.10", "http://192.168.1.10:8080/admin"))
        assertEquals(SiteMatch.NONE, match("192.168.1.11", "http://192.168.1.10"))
        assertEquals(SiteMatch.NONE, match("10.168.1.10", "http://192.168.1.10"))
        assertEquals(SiteMatch.NONE, match("evil.168.1.10", "http://192.168.1.10"))
        assertEquals("[::1]", WebDomains.hostOf("http://[::1]:8080/"))
        assertEquals(SiteMatch.EXACT, match("[::1]", "http://[::1]:8080/"))
        assertEquals(SiteMatch.NONE, match("[::2]", "http://[::1]"))
    }

    @Test fun singleNamesOnlyMatchThemselves() {
        assertEquals(SiteMatch.EXACT, match("localhost", "http://localhost:3000"))
        assertEquals(SiteMatch.NONE, match("router", "http://localhost"))
    }

    // ── choosing logins for a page ──

    private val logins = listOf(
        LoginRef("sub", listOf("https://accounts.example.com")),
        LoginRef("exact", listOf("https://other.net", "https://example.com/login")),
        LoginRef("phish", listOf("https://example.com.evil.net")),
        LoginRef("none", emptyList()),
        LoginRef("plain", listOf("http://example.com")),
        LoginRef("bare", listOf("example.com")),
    )

    @Test fun onlyLoginsOfThePageAreOfferedExactFirst() {
        val hits = LoginMatcher.forWeb("example.com", "https", logins)
        assertEquals(listOf("exact", "plain", "bare", "sub"), hits.map { it.id })
        assertEquals(SiteMatch.SAME_SITE, hits.last().match)
        assertTrue(hits.none { it.downgraded })
        assertTrue(LoginMatcher.forWeb("evil-example.com", "https", logins).isEmpty())
        assertEquals(listOf("phish"), LoginMatcher.forWeb("example.com.evil.net", "https", logins).map { it.id })
    }

    @Test fun plainHttpPageWarnsForLoginsSavedAsHttps() {
        val hits = LoginMatcher.forWeb("example.com", "http", logins).associateBy { it.id }
        assertTrue(hits.getValue("exact").downgraded)
        assertTrue(hits.getValue("sub").downgraded)
        assertTrue(hits.getValue("bare").downgraded)   // no scheme stored: treated as the safe one
        assertFalse(hits.getValue("plain").downgraded) // the user saved it for http
    }

    @Test fun sameSite() {
        assertTrue(LoginMatcher.sameSite("www.example.com", listOf("https://x.org", "example.com")))
        assertFalse(LoginMatcher.sameSite("www.example.com", listOf("https://x.org")))
        assertFalse(LoginMatcher.sameSite("www.example.com", emptyList()))
    }

    // ── which apps may speak for a web address ──

    @Test fun webAddressIsTrustedFromKnownBrowsersOnly() {
        val browser = AutofillTarget("com.android.chrome", "Accounts.Example.com", "https")
        assertEquals("accounts.example.com", browser.webHost)
        assertNull(browser.claimedHost)
        assertFalse(browser.insecure)

        val app = AutofillTarget("com.evil.app", "accounts.example.com", "https")
        assertNull(app.webHost)
        assertEquals("accounts.example.com", app.claimedHost)

        val nativeScreenOfBrowser = AutofillTarget("org.mozilla.firefox")
        assertNull(nativeScreenOfBrowser.webHost)
        assertNull(nativeScreenOfBrowser.claimedHost)

        assertTrue(AutofillTarget("com.android.chrome", "example.com", "http").insecure)
    }
}
