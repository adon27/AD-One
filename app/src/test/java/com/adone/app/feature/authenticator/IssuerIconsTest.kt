package com.adone.app.feature.authenticator

import com.adone.app.feature.authenticator.domain.AppRef
import com.adone.app.feature.authenticator.domain.IconFetchRules
import com.adone.app.feature.authenticator.domain.IssuerIcons
import com.adone.app.feature.authenticator.domain.MatchStrength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class IssuerIconsTest {
    private fun key(raw: String) = IssuerIcons.normalize(raw).key
    private fun strength(issuer: String, label: String, pkg: String) = IssuerIcons.matchStrength(IssuerIcons.normalize(issuer), AppRef(label, pkg))

    // ── normalisation ──

    @Test fun normaliseFoldsCasePunctuationAndSpacing() {
        for (raw in listOf("GitHub", "github", " Git-Hub ", "GIT HUB", "git_hub", "Git.Hub!")) assertEquals(raw, "github", key(raw))
        assertEquals(listOf("trade", "republic"), IssuerIcons.normalize("Trade  Republic").tokens)
    }

    @Test fun normaliseDropsNotesInBracketsAndCompanyWords() {
        assertEquals("github", key("GitHub (work)"))
        assertEquals("github", key("GitHub [personal]"))
        assertEquals("github", key("GitHub, Inc."))
        assertEquals("microsoft", key("Microsoft Account"))
        // A name that is only such a word keeps it.
        assertEquals("account", key("Account"))
    }

    @Test fun normaliseHostNames() {
        assertEquals("github", key("github.com"))
        assertEquals("github", key("https://www.github.com/"))
        assertEquals("amazon", key("amazon.co.uk"))
        assertEquals("awsamazon", key("aws.amazon.com"))
        // Other endings are part of the name, so they cannot collide with an ordinary word.
        assertEquals("flyio", key("fly.io"))
        assertEquals("battlenet", key("Battle.net"))
        assertEquals("protonme", key("proton.me"))
    }

    @Test fun normaliseAccentsEmptyAndLongInput() {
        assertEquals("cafe", key("Café"))
        assertEquals("", key(""))
        assertEquals("", key("   "))
        assertEquals("", key("(work)"))
        assertEquals("", key("!!!"))
        assertTrue(key("a".repeat(5000)).length <= 200)
    }

    // ── alias table ──

    @Test fun aliasTableIsWellFormed() {
        assertTrue(IssuerIcons.ALIASES.size >= 100)
        val seen = HashSet<String>()
        val packagePattern = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")
        for (alias in IssuerIcons.ALIASES) {
            assertTrue(alias.names.isNotEmpty())
            for (name in alias.names) {
                assertEquals("alias names must already be normalised", name, key(name))
                assertTrue("duplicate alias name $name", seen.add(name))
                assertSame(alias, IssuerIcons.aliasFor(IssuerIcons.normalize(name)))
            }
            val domain = alias.domain
            assertNotNull(domain)
            assertTrue("bad domain $domain", IconFetchRules.validDomain(domain!!))
            for (pkg in alias.packages) assertTrue("bad package $pkg", packagePattern.matches(pkg))
        }
    }

    @Test fun aliasLookupFindsCommonServices() {
        fun domain(raw: String) = IssuerIcons.domainFor(IssuerIcons.normalize(raw))
        assertEquals("github.com", domain("GitHub"))
        assertEquals("github.com", domain("github.com"))
        assertEquals("www.google.com", domain("Google"))
        assertEquals("aws.amazon.com", domain("Amazon Web Services"))
        assertEquals("aws.amazon.com", domain("AWS"))
        assertEquals("www.amazon.com", domain("Amazon"))
        assertEquals("x.com", domain("X"))
        assertEquals("x.com", domain("Twitter"))
        assertEquals("www.microsoft.com", domain("Microsoft Account"))
        assertEquals("zerodha.com", domain("Zerodha"))
        assertEquals("groww.in", domain("Groww"))
        assertEquals("paytm.com", domain("Paytm"))
        assertEquals("www.phonepe.com", domain("PhonePe"))
        assertEquals("proton.me", domain("Proton"))
        for (name in listOf("GitLab", "Facebook", "Instagram", "WhatsApp", "LinkedIn", "Dropbox", "Slack", "Discord", "Cloudflare", "DigitalOcean", "PayPal", "Zoho")) {
            assertNotNull(name, domain(name))
        }
    }

    @Test fun aliasLookupIsExactNotFuzzy() {
        fun alias(raw: String) = IssuerIcons.aliasFor(IssuerIcons.normalize(raw))
        for (raw in listOf("", "Githubb", "Git", "My GitHub", "GitHub Enterprise", "Google Workspace", "Goo", "Amazon Music", "Pay", "PayPa", "Xx")) {
            assertNull(raw, alias(raw))
        }
    }

    @Test fun domainNeverComesFromTextThatLooksLikeAnAddress() {
        fun domain(raw: String) = IssuerIcons.domainFor(IssuerIcons.normalize(raw))
        for (raw in listOf("evil.example.com", "https://evil.example/", "github.com.evil.example", "github.com/evil", "github.com@evil.example", "my-bank.co.in", "192.168.1.1")) {
            assertNull(raw, domain(raw))
        }
    }

    // ── installed-app match ──

    @Test fun knownServiceMatchesOnlyItsListedPackages() {
        assertEquals(MatchStrength.ALIAS, strength("GitHub", "GitHub", "com.github.android"))
        assertEquals(MatchStrength.ALIAS, strength("Slack", "Slack", "com.Slack"))
        assertEquals(MatchStrength.ALIAS, strength("Amazon Web Services", "AWS Console", "com.amazon.aws.console.mobile"))
        // Same label, different publisher: not the service.
        assertEquals(MatchStrength.NONE, strength("GitHub", "GitHub", "com.fake.github"))
        assertEquals(MatchStrength.NONE, strength("Google", "Google", "com.evil.google"))
        // Another product of the same company is not the account's icon.
        assertEquals(MatchStrength.NONE, strength("Amazon", "Amazon Music", "com.amazon.mp3"))
        assertEquals(MatchStrength.NONE, strength("Google", "Gmail", "com.google.android.gm"))
    }

    @Test fun unknownServiceNeedsPackageAndLabelTogether() {
        assertEquals(MatchStrength.STRONG, strength("Bitpanda", "Bitpanda", "com.bitpanda.bitpanda"))
        assertEquals(MatchStrength.STRONG, strength("bitpanda.com", "Bitpanda: Buy Bitcoin", "com.bitpanda.bitpanda"))
        assertEquals(MatchStrength.STRONG, strength("Trade Republic", "Trade Republic", "de.traderepublic.app"))
        assertEquals(MatchStrength.STRONG, strength("Firefox", "Firefox Fast & Private Browser", "org.mozilla.firefox"))
        assertEquals(MatchStrength.WEAK, strength("Bitpanda", "Bitpanda", "com.other.app"))
        assertEquals(MatchStrength.WEAK, strength("Bitpanda", "Crypto", "com.bitpanda.bitpanda"))
        assertEquals(MatchStrength.WEAK, strength("Firefox", "Firefox Focus", "org.mozilla.focus"))
    }

    @Test fun nearMissesDoNotMatch() {
        // Part of a longer name.
        assertEquals(MatchStrength.NONE, strength("Panda", "Bitpanda", "com.bitpanda.bitpanda"))
        assertEquals(MatchStrength.NONE, strength("Fire", "Firefox", "org.mozilla.firefox"))
        assertEquals(MatchStrength.NONE, strength("Firefoxy", "Firefox", "org.mozilla.firefox"))
        assertEquals(MatchStrength.NONE, strength("Git", "GitHub", "com.github.android"))
        assertEquals(MatchStrength.NONE, strength("Go", "Google", "com.google.android.googlequicksearchbox"))
        assertEquals(MatchStrength.NONE, strength("Pay", "PayPal", "com.paypal.android.p2pmobile"))
        // Too short to be sure, even when everything agrees.
        assertEquals(MatchStrength.NONE, strength("IBM", "IBM", "com.ibm.ibm"))
        // Ordinary words.
        assertEquals(MatchStrength.NONE, strength("Wallet", "Wallet", "com.google.android.apps.wallet"))
        assertEquals(MatchStrength.NONE, strength("Bank", "Bank", "com.some.bank"))
        // Nothing to compare.
        assertEquals(MatchStrength.NONE, strength("", "GitHub", "com.github.android"))
        assertEquals(MatchStrength.NONE, strength("(work)", "Work", "com.work.work"))
    }

    @Test fun bestAppPrefersListedPackagesInOrder() {
        val amazon = IssuerIcons.normalize("Amazon")
        val apps = listOf(
            AppRef("Amazon Music", "com.amazon.mp3"),
            AppRef("Amazon", "in.amazon.mShop.android.shopping"),
            AppRef("Amazon Shopping", "com.amazon.mShop.android.shopping"),
        )
        assertEquals("com.amazon.mShop.android.shopping", IssuerIcons.bestApp(amazon, apps))
        assertEquals("in.amazon.mShop.android.shopping", IssuerIcons.bestApp(amazon, apps.take(2)))
        assertNull(IssuerIcons.bestApp(amazon, apps.take(1)))
        assertNull(IssuerIcons.bestApp(amazon, emptyList()))
        // A known service without a listed app never takes a look-alike.
        assertNull(IssuerIcons.bestApp(IssuerIcons.normalize("GitLab"), listOf(AppRef("GitLab", "com.gitlab.gitlab"))))
    }

    @Test fun bestAppNeedsExactlyOneStrongCandidate() {
        val firefox = IssuerIcons.normalize("Firefox")
        val real = AppRef("Firefox", "org.mozilla.firefox")
        val focus = AppRef("Firefox Focus", "org.mozilla.focus")
        val clone = AppRef("Firefox", "com.clone.firefox")
        assertEquals("org.mozilla.firefox", IssuerIcons.bestApp(firefox, listOf(focus, real)))
        assertNull(IssuerIcons.bestApp(firefox, listOf(focus)))
        assertNull("two candidates: nobody can tell", IssuerIcons.bestApp(firefox, listOf(real, clone)))
        assertNull(IssuerIcons.bestApp(IssuerIcons.normalize(""), listOf(real)))
    }

    // ── letter tile ──

    @Test fun letterIsFirstLetterOrDigit() {
        assertEquals("G", IssuerIcons.letter("GitHub"))
        assertEquals("G", IssuerIcons.letter("  github"))
        assertEquals("1", IssuerIcons.letter("1Password"))
        assertEquals("M", IssuerIcons.letter("(my) bank"))
        assertEquals("É", IssuerIcons.letter("élan"))
        assertEquals("?", IssuerIcons.letter(""))
        assertEquals("?", IssuerIcons.letter("--- !"))
    }

    @Test fun colourIsStableForAName() {
        // Pinned: the colour of an account must not change between releases, devices or runs.
        assertEquals(2, IssuerIcons.colourIndex("GitHub"))
        assertEquals(9, IssuerIcons.colourIndex("Amazon"))
        for (raw in listOf("github", " GitHub ", "GITHUB", "Git-Hub", "github.com")) {
            assertEquals(raw, IssuerIcons.colourIndex("GitHub"), IssuerIcons.colourIndex(raw))
            assertEquals(raw, IssuerIcons.tileArgb("GitHub", false), IssuerIcons.tileArgb(raw, false))
        }
        assertNotEquals(IssuerIcons.colourIndex("GitHub"), IssuerIcons.colourIndex("Amazon"))
        // Names without letters or digits still get a colour.
        assertTrue(IssuerIcons.colourIndex("") in 0..11)
        assertTrue(IssuerIcons.colourIndex("!!!") in 0..11)
    }

    @Test fun coloursAreSpreadOpaqueAndReadableInBothThemes() {
        val names = IssuerIcons.ALIASES.map { it.names.first() }
        assertTrue(names.map { IssuerIcons.colourIndex(it) }.toSet().size >= 10)
        for (name in names) {
            for (light in listOf(false, true)) {
                val background = IssuerIcons.tileArgb(name, light)
                assertEquals(0xFF, background ushr 24)
                val text = IssuerIcons.onTileArgb(background)
                assertTrue(text == 0xFFFFFFFF.toInt() || text == 0xFF000000.toInt())
                assertTrue("$name light=$light", IssuerIcons.contrast(text, background) >= 4.5)
            }
            assertNotEquals(IssuerIcons.tileArgb(name, false), IssuerIcons.tileArgb(name, true))
        }
    }

    @Test fun hslConversionAndContrastAreCorrect() {
        assertEquals(0xFFFF0000.toInt(), IssuerIcons.hslToArgb(0f, 1f, 0.5f))
        assertEquals(0xFF00FF00.toInt(), IssuerIcons.hslToArgb(120f, 1f, 0.5f))
        assertEquals(0xFF0000FF.toInt(), IssuerIcons.hslToArgb(240f, 1f, 0.5f))
        assertEquals(0xFFFFFFFF.toInt(), IssuerIcons.hslToArgb(77f, 0.5f, 1f))
        assertEquals(21.0, IssuerIcons.contrast(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.001)
        assertEquals(1.0, IssuerIcons.contrast(0xFF123456.toInt(), 0xFF123456.toInt()), 0.001)
        assertEquals(0xFF000000.toInt(), IssuerIcons.onTileArgb(0xFFFFFF00.toInt()))
        assertEquals(0xFFFFFFFF.toInt(), IssuerIcons.onTileArgb(0xFF000080.toInt()))
    }

    // ── online icon: cache keys ──

    @Test fun cacheKeyIsTheDomainAndNothingElse() {
        assertEquals("github.com.png", IconFetchRules.cacheKey("github.com"))
        assertEquals("miss_github.com", IconFetchRules.missKey("github.com"))
        for (alias in IssuerIcons.ALIASES) {
            val domain = alias.domain!!
            assertEquals("$domain.png", IconFetchRules.cacheKey(domain))
            assertEquals("miss_$domain", IconFetchRules.missKey(domain))
            assertEquals("https://$domain/favicon.ico", IconFetchRules.faviconUrl(domain))
        }
    }

    @Test fun cacheKeyRefusesAnythingThatIsNotAPlainHostName() {
        val bad = listOf(
            "", "localhost", "GitHub.com", "github.com/x", "../github.com", "..", "a..b.com", "github.com:8443", "user@github.com",
            "github.com?x=1", "github.com#f", "git hub.com", "-a.com", "a-.com", ".github.com", "github.com.", "gïthub.com",
            "a\\b.com", "a\u0000.com", "x".repeat(101) + ".com",
        )
        for (domain in bad) {
            assertNull(domain, IconFetchRules.cacheKey(domain))
            assertNull(domain, IconFetchRules.missKey(domain))
            assertNull(domain, IconFetchRules.faviconUrl(domain))
            assertNull(domain, IconFetchRules.homeUrl(domain))
            assertFalse(domain, IconFetchRules.allowedHost(domain, domain))
        }
    }

    // ── online icon: misses ──

    @Test fun missIsRememberedForThirtyDays() {
        val day = 24L * 60 * 60 * 1000
        val now = 1_800_000_000_000L
        assertEquals(30 * day, IconFetchRules.MISS_TTL_MS)
        assertTrue(IconFetchRules.missStillValid(now, now))
        assertTrue(IconFetchRules.missStillValid(now - day, now))
        assertTrue(IconFetchRules.missStillValid(now - 30 * day + 1, now))
        assertFalse(IconFetchRules.missStillValid(now - 30 * day, now))
        assertFalse(IconFetchRules.missStillValid(now - 400 * day, now))
        // Never recorded.
        assertFalse(IconFetchRules.missStillValid(0L, now))
        assertFalse(IconFetchRules.missStillValid(-5L, now))
        // Recorded "in the future" (the clock was changed): does not block for ever.
        assertFalse(IconFetchRules.missStillValid(now + 1, now))
    }

    // ── online icon: where a request may go ──

    @Test fun onlyTheSiteItselfIsAnAllowedHost() {
        assertTrue(IconFetchRules.allowedHost("github.com", "github.com"))
        assertTrue(IconFetchRules.allowedHost("github.com", "www.github.com"))
        assertTrue(IconFetchRules.allowedHost("github.com", "GitHub.COM"))
        assertTrue(IconFetchRules.allowedHost("www.google.com", "google.com"))
        for (host in listOf("github.githubassets.com", "evilgithub.com", "github.com.evil.io", "api.github.com", "github.co", "com", "")) {
            assertFalse(host, IconFetchRules.allowedHost("github.com", host))
        }
        assertFalse(IconFetchRules.allowedHost("github.com", null))
        assertFalse(IconFetchRules.allowedHost("www.google.com", "accounts.google.com"))
    }

    @Test fun redirectsAndLinksStayOnTheSiteOverHttps() {
        val base = "https://github.com/favicon.ico"
        assertEquals("https://github.com/x.png", IconFetchRules.resolveAllowed("github.com", base, "/x.png"))
        assertEquals("https://github.com/x.png", IconFetchRules.resolveAllowed("github.com", base, "x.png"))
        assertEquals("https://www.github.com/b.png?v=1", IconFetchRules.resolveAllowed("github.com", base, "https://www.github.com/a/../b.png?v=1#frag"))
        assertEquals("https://github.com/", IconFetchRules.resolveAllowed("github.com", base, "https://github.com"))
        val refused = listOf(
            "http://github.com/x.png", "//cdn.example.com/x.png", "https://github.githubassets.com/x.png", "https://github.com:8443/x.png",
            "https://user@github.com/x.png", "https://github.com@evil.example/x.png", "https://github.com.evil.example/x.png",
            "javascript:alert(1)", "data:image/png;base64,AAAA", "ftp://github.com/x.png", "https://evil.example/?u=https://github.com/",
            "https://[::1]/x.png", "https://github.com\\@evil.example/",
        )
        for (target in refused) assertNull(target, IconFetchRules.resolveAllowed("github.com", base, target))
    }

    @Test fun declaredIconPicksAUsableOneFromTheSameSite() {
        val html = """
            <html><head><title>x</title>
            <link rel="stylesheet" href="/a.css">
            <link rel="icon" sizes="16x16" href="/f16.png">
            <link rel="icon" sizes="192x192" href="/f192.png?v=2&amp;x=1">
            <link rel="apple-touch-icon" href="https://cdn.other.example/touch.png">
            <link rel="mask-icon" href="/mask.png">
            <link rel="icon" type="image/svg+xml" href="/icon.svg">
            <link rel="icon" href="data:image/png;base64,AAAA">
            </head><body></body></html>
        """.trimIndent()
        assertEquals("https://example.com/f192.png?v=2&x=1", IconFetchRules.declaredIcon(html, "example.com"))

        val sizes = """<link rel="icon" sizes="512x512" href="/512.png"><link rel="icon" sizes="96x96" href="/96.png"><link rel="apple-touch-icon" sizes="180x180" href="/180.png">"""
        assertEquals("https://example.com/96.png", IconFetchRules.declaredIcon(sizes, "example.com"))

        assertEquals("https://example.com/fav.png", IconFetchRules.declaredIcon("<LINK REL='shortcut icon' HREF=/fav.png>", "example.com"))
        assertEquals("https://example.com/touch.png", IconFetchRules.declaredIcon("""<link href="touch.png" rel="apple-touch-icon">""", "example.com"))
    }

    @Test fun declaredIconIgnoresOtherHostsAndRubbish() {
        assertNull(IconFetchRules.declaredIcon("", "example.com"))
        assertNull(IconFetchRules.declaredIcon("<html><head></head></html>", "example.com"))
        assertNull(IconFetchRules.declaredIcon("""<link rel="icon" href="https://cdn.example.net/i.png">""", "example.com"))
        assertNull(IconFetchRules.declaredIcon("""<link rel="icon" href="http://example.com/i.png">""", "example.com"))
        assertNull(IconFetchRules.declaredIcon("""<link rel="icon" href="//static.example.com/i.png">""", "example.com"))
        assertNull(IconFetchRules.declaredIcon("""<link rel="icon" href="/i.svg">""", "example.com"))
        assertNull(IconFetchRules.declaredIcon("""<link rel="icon" href="">""", "example.com"))
        assertNull(IconFetchRules.declaredIcon("""<link rel="icon" href="/i.png">""", "not a domain"))
        // A page of nothing but broken markup is survived.
        assertNull(IconFetchRules.declaredIcon("<link ".repeat(20_000), "example.com"))
    }

    @Test fun sampleSizeBringsPicturesNearTileSize() {
        assertEquals(1, IconFetchRules.sampleSize(32, 32))
        assertEquals(1, IconFetchRules.sampleSize(96, 96))
        assertEquals(1, IconFetchRules.sampleSize(180, 180))
        assertEquals(2, IconFetchRules.sampleSize(192, 192))
        assertEquals(8, IconFetchRules.sampleSize(1024, 512))
        assertEquals(16, IconFetchRules.sampleSize(2048, 2048))
        assertEquals(200 * 1024, IconFetchRules.MAX_ICON_BYTES)
    }
}
