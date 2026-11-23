package com.adone.app.feature.authenticator.domain

import java.text.Normalizer
import java.util.Locale

/** An issuer name reduced to what can be compared: lower-case letters and digits only. */
class IssuerName(val tokens: List<String>) {
    val key: String = tokens.joinToString("")
    override fun equals(other: Any?): Boolean = other is IssuerName && other.tokens == tokens
    override fun hashCode(): Int = tokens.hashCode()
}

/** A launcher app as far as matching needs it. */
class AppRef(val label: String, val packageName: String)

enum class MatchStrength { NONE, WEAK, STRONG, ALIAS }

/**
 * One well-known service. [names] are normalised issuer spellings (see [IssuerIcons.normalize]); [domain] is the
 * service's own website, the only place an online icon is ever fetched from; [packages] are its official apps.
 */
class IssuerAlias(val names: List<String>, val domain: String?, val packages: List<String>)

/**
 * Pure rules for the icon next to an authenticator account. No Android types, so everything here is unit tested.
 *
 * Only the issuer name is ever looked at: never the account name, the secret or a code.
 * A wrong icon is worse than a letter tile, so every rule errs towards "no match".
 */
object IssuerIcons {
    private const val MAX_INPUT = 200
    private val BRACKETED = Regex("\\([^)]*\\)|\\[[^\\]]*\\]")
    private val HOSTNAME = Regex("^(https?://)?[a-z0-9-]+(\\.[a-z0-9-]+)+/?$")
    private val COMBINING = Regex("\\p{M}+")

    /** Words that say nothing about which service this is; dropped from the end of a name. */
    private val TRAILING_NOISE = setOf("inc", "llc", "ltd", "corp", "corporation", "account", "accounts")

    /** Issuer names too ordinary to pick an installed app by. */
    private val GENERIC_WORDS = setOf(
        "wallet", "mail", "email", "bank", "banking", "cloud", "home", "work", "files", "photos", "drive", "notes",
        "messages", "phone", "camera", "calendar", "settings", "browser", "music", "store", "shop", "games", "game",
        "authenticator", "security", "login", "server", "admin", "test", "vault", "backup", "office", "school",
        "personal", "business", "company", "website", "online", "mobile", "android", "service", "portal", "money",
    )

    // ── normalisation ──

    /**
     * "GitHub", " git-hub ", "GitHub (work)", "github.com" and "GitHub, Inc." all become `github`.
     * Text in brackets is a note the user added; a host name loses `www.` and a `.com` or `.co.xx` ending
     * (other endings are kept, so "fly.io" stays `flyio` and cannot collide with "Fly").
     */
    fun normalize(raw: String): IssuerName {
        val lowered = Normalizer.normalize(raw.take(MAX_INPUT), Normalizer.Form.NFKD)
            .replace(COMBINING, "").lowercase(Locale.ROOT)
        val text = BRACKETED.replace(lowered, " ").trim()
        val tokens: MutableList<String>
        if (HOSTNAME.matches(text)) {
            tokens = text.substringAfter("://").trimEnd('/').split('.').map { clean(it) }.filter { it.isNotEmpty() }.toMutableList()
            if (tokens.size > 1 && tokens.first() == "www") tokens.removeAt(0)
            if (tokens.size > 1 && tokens.last() == "com") {
                tokens.removeAt(tokens.size - 1)
            } else if (tokens.size > 2 && tokens.last().length == 2 && tokens[tokens.size - 2] in setOf("co", "com")) {
                tokens.removeAt(tokens.size - 1)
                tokens.removeAt(tokens.size - 1)
            }
        } else {
            tokens = text.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toMutableList()
            while (tokens.size > 1 && tokens.last() in TRAILING_NOISE) tokens.removeAt(tokens.size - 1)
        }
        return IssuerName(tokens)
    }

    private fun clean(part: String): String = part.filter { it.isLetterOrDigit() }

    // ── alias table ──

    private fun alias(names: String, domain: String?, vararg packages: String) = IssuerAlias(names.split(' '), domain, packages.toList())

    /**
     * Common services: normalised issuer spellings, official website, official app packages (best first).
     * A service whose app would show a misleading icon (a different product of the same company) has no package.
     */
    val ALIASES: List<IssuerAlias> = listOf(
        alias("google googleaccount gmail", "www.google.com", "com.google.android.googlequicksearchbox"),
        alias("microsoft microsoftaccount microsoft365 office365 outlook", "www.microsoft.com"),
        alias("github", "github.com", "com.github.android"),
        alias("gitlab", "gitlab.com"),
        alias("bitbucket bitbucketorg", "bitbucket.org"),
        alias("atlassian", "www.atlassian.com"),
        alias("amazon amazonin", "www.amazon.com", "com.amazon.mShop.android.shopping", "in.amazon.mShop.android.shopping"),
        alias("aws amazonwebservices awsamazon awssso", "aws.amazon.com", "com.amazon.aws.console.mobile"),
        alias("facebook", "www.facebook.com", "com.facebook.katana", "com.facebook.lite"),
        alias("instagram", "www.instagram.com", "com.instagram.android", "com.instagram.lite"),
        alias("whatsapp", "www.whatsapp.com", "com.whatsapp", "com.whatsapp.w4b"),
        alias("x twitter xtwitter twitterx", "x.com", "com.twitter.android"),
        alias("linkedin", "www.linkedin.com", "com.linkedin.android"),
        alias("dropbox", "www.dropbox.com", "com.dropbox.android"),
        alias("slack", "slack.com", "com.Slack"),
        alias("discord", "discord.com", "com.discord"),
        alias("proton protonmail protonme protonaccount", "proton.me", "ch.protonmail.android"),
        alias("cloudflare", "www.cloudflare.com"),
        alias("digitalocean", "www.digitalocean.com"),
        alias("paypal", "www.paypal.com", "com.paypal.android.p2pmobile"),
        alias("zoho zohoaccounts", "www.zoho.com"),
        alias("zerodha zerodhakite", "zerodha.com", "com.zerodha.kite3"),
        alias("groww growwin", "groww.in", "com.nextbillion.groww"),
        alias("paytm", "paytm.com", "net.one97.paytm"),
        alias("phonepe", "www.phonepe.com", "com.phonepe.app"),
        alias("upstox", "upstox.com", "in.upstox.app"),
        alias("angelone angelbroking", "www.angelone.in", "com.msf.angelmobile"),
        alias("dhan", "dhan.co", "com.dhan.live"),
        alias("razorpay", "razorpay.com", "com.razorpay.payments.app"),
        alias("apple appleid icloud", "www.apple.com"),
        alias("twitch twitchtv", "www.twitch.tv", "tv.twitch.android.app"),
        alias("reddit", "www.reddit.com", "com.reddit.frontpage"),
        alias("snapchat", "www.snapchat.com", "com.snapchat.android"),
        alias("telegram telegramorg", "telegram.org", "org.telegram.messenger"),
        alias("signal signalorg", "signal.org", "org.thoughtcrime.securesms"),
        alias("tiktok", "www.tiktok.com", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        alias("pinterest", "www.pinterest.com", "com.pinterest"),
        alias("tumblr", "www.tumblr.com", "com.tumblr"),
        alias("patreon", "www.patreon.com", "com.patreon.android"),
        alias("netflix", "www.netflix.com", "com.netflix.mediaclient"),
        alias("spotify", "www.spotify.com", "com.spotify.music"),
        alias("steam steampowered", "store.steampowered.com", "com.valvesoftware.android.steam.community"),
        alias("epicgames", "www.epicgames.com"),
        alias("nintendo nintendoaccount", "www.nintendo.com"),
        alias("playstation psn playstationnetwork", "www.playstation.com", "com.scee.psxandroid"),
        alias("ubisoft", "www.ubisoft.com"),
        alias("ea electronicarts", "www.ea.com"),
        alias("battlenet blizzard", "battle.net"),
        alias("roblox", "www.roblox.com", "com.roblox.client"),
        alias("binance", "www.binance.com", "com.binance.dev"),
        alias("coinbase", "www.coinbase.com", "com.coinbase.android"),
        alias("kraken", "www.kraken.com"),
        alias("bitwarden", "bitwarden.com", "com.x8bit.bitwarden"),
        alias("1password", "1password.com", "com.onepassword.android"),
        alias("lastpass", "www.lastpass.com", "com.lastpass.lpandroid"),
        alias("dashlane", "www.dashlane.com", "com.dashlane"),
        alias("nordvpn nord nordaccount", "nordvpn.com", "com.nordvpn.android"),
        alias("tailscale", "tailscale.com", "com.tailscale.ipn"),
        alias("okta", "www.okta.com"),
        alias("heroku", "www.heroku.com"),
        alias("vercel", "vercel.com"),
        alias("netlify", "www.netlify.com"),
        alias("npm npmjs", "www.npmjs.com"),
        alias("docker dockerhub", "www.docker.com"),
        alias("pypi pypiorg", "pypi.org"),
        alias("jetbrains", "www.jetbrains.com"),
        alias("huggingface huggingfaceco", "huggingface.co"),
        alias("codeberg codebergorg", "codeberg.org"),
        alias("sentry sentryio", "sentry.io"),
        alias("supabase", "supabase.com"),
        alias("render", "render.com"),
        alias("flyio", "fly.io"),
        alias("hetzner", "www.hetzner.com"),
        alias("linode", "www.linode.com"),
        alias("vultr", "www.vultr.com"),
        alias("namecheap", "www.namecheap.com"),
        alias("godaddy", "www.godaddy.com", "com.godaddy.mobile.android"),
        alias("porkbun", "porkbun.com"),
        alias("gandi gandinet", "www.gandi.net"),
        alias("backblaze", "www.backblaze.com"),
        alias("stripe", "stripe.com", "com.stripe.android.dashboard"),
        alias("shopify", "www.shopify.com", "com.shopify.mobile"),
        alias("wordpress", "wordpress.com", "org.wordpress.android"),
        alias("twilio", "www.twilio.com"),
        alias("mailchimp", "mailchimp.com"),
        alias("salesforce", "www.salesforce.com"),
        alias("openai chatgpt", "openai.com", "com.openai.chatgpt"),
        alias("anthropic claude claudeai", "claude.ai", "com.anthropic.claude"),
        alias("notion notionso", "www.notion.so", "notion.id"),
        alias("figma", "www.figma.com"),
        alias("zoom zoomus", "zoom.us", "us.zoom.videomeetings"),
        alias("evernote", "evernote.com", "com.evernote"),
        alias("adobe adobeid", "www.adobe.com"),
        alias("yahoo", "www.yahoo.com"),
        alias("tuta tutanota", "tuta.com", "de.tutao.tutanota"),
        alias("fastmail", "www.fastmail.com", "com.fastmail.app"),
        alias("mega meganz", "mega.nz", "mega.privacy.android.app"),
        alias("uber", "www.uber.com", "com.ubercab"),
        alias("airbnb", "www.airbnb.com", "com.airbnb.android"),
        alias("ebay", "www.ebay.com", "com.ebay.mobile"),
        alias("wise transferwise", "wise.com", "com.transferwise.android"),
        alias("revolut", "www.revolut.com", "com.revolut.revolut"),
        alias("robinhood", "robinhood.com", "com.robinhood.android"),
        alias("ubiquiti unifi", "ui.com"),
        alias("teamviewer", "www.teamviewer.com"),
        alias("grafana", "grafana.com"),
        alias("datadog", "www.datadoghq.com"),
    )

    private val BY_NAME: Map<String, IssuerAlias> = HashMap<String, IssuerAlias>().apply {
        for (a in ALIASES) for (n in a.names) putIfAbsent(n, a)
    }

    /** The known service this issuer is, by exact normalised name only. */
    fun aliasFor(issuer: IssuerName): IssuerAlias? = if (issuer.key.isEmpty()) null else BY_NAME[issuer.key]

    /**
     * The website an online icon may be fetched from. It comes from the built-in table and from nowhere else:
     * an issuer that is not in the table has no domain, whatever its text looks like.
     */
    fun domainFor(issuer: IssuerName): String? = aliasFor(issuer)?.domain

    // ── installed-app match ──

    /**
     * How well an installed app fits an issuer.
     *  - A known service matches only its listed packages ([MatchStrength.ALIAS]); an app that merely calls
     *    itself "Google" is nothing.
     *  - Any other issuer needs both: a package name part equal to the whole issuer name, and an app label
     *    that starts with the issuer's words ([MatchStrength.STRONG]). One of the two alone is [MatchStrength.WEAK].
     *  - Names under four characters and ordinary words never match.
     */
    fun matchStrength(issuer: IssuerName, app: AppRef): MatchStrength {
        val key = issuer.key
        if (key.isEmpty()) return MatchStrength.NONE
        val alias = aliasFor(issuer)
        if (alias != null) return if (app.packageName in alias.packages) MatchStrength.ALIAS else MatchStrength.NONE
        if (key.length < 4 || key in GENERIC_WORDS) return MatchStrength.NONE
        val packageHit = app.packageName.lowercase(Locale.ROOT).split('.').any { clean(it) == key }
        val labelTokens = normalize(app.label).tokens
        val labelLeads = labelTokens.size >= issuer.tokens.size && labelTokens.subList(0, issuer.tokens.size) == issuer.tokens
        val labelHit = labelLeads || labelTokens.joinToString("") == key
        return when {
            packageHit && labelHit -> MatchStrength.STRONG
            packageHit || labelHit -> MatchStrength.WEAK
            else -> MatchStrength.NONE
        }
    }

    /**
     * The package whose icon to show, or null. A known service takes its first listed package that is installed.
     * Otherwise there must be exactly one strong match: two candidates mean nobody can tell, so neither is used.
     */
    fun bestApp(issuer: IssuerName, apps: List<AppRef>): String? {
        val alias = aliasFor(issuer)
        if (alias != null) {
            val installed = apps.mapTo(HashSet()) { it.packageName }
            return alias.packages.firstOrNull { it in installed }
        }
        val strong = apps.filter { matchStrength(issuer, it) == MatchStrength.STRONG }.map { it.packageName }.distinct()
        return strong.singleOrNull()
    }

    // ── letter tile ──

    /** Hues of the tile colours, spread round the wheel. */
    private val HUES = intArrayOf(0, 22, 40, 95, 140, 165, 190, 210, 230, 260, 290, 330)

    /** The character on the tile: the first letter or digit, upper-cased; "?" when there is none. */
    fun letter(name: String): String {
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase(Locale.ROOT)
            i += Character.charCount(cp)
        }
        return "?"
    }

    /** Stable across runs, devices and spellings of the same name ("GitHub", "github "). */
    fun colourIndex(name: String): Int {
        val basis = normalize(name).key.ifEmpty { name.trim().lowercase(Locale.ROOT) }
        var hash = 0x811C9DC5.toInt() // FNV-1a, so the result never depends on a platform's String.hashCode
        for (ch in basis) {
            hash = hash xor ch.code
            hash *= 16777619
        }
        return Math.floorMod(hash, HUES.size)
    }

    /** Tile background as opaque ARGB; slightly deeper on a light theme so it stands off the page. */
    fun tileArgb(name: String, lightTheme: Boolean): Int = hslToArgb(HUES[colourIndex(name)].toFloat(), 0.55f, if (lightTheme) 0.40f else 0.48f)

    /** Black or white, whichever reads better on [background]: the contrast is always at least 4.5 to 1. */
    fun onTileArgb(background: Int): Int {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        return if (contrast(white, background) >= contrast(black, background)) white else black
    }

    /** WCAG contrast ratio of two opaque colours. */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(argb shr 16 and 0xFF) + 0.7152 * channel(argb shr 8 and 0xFF) + 0.0722 * channel(argb and 0xFF)
    }

    internal fun hslToArgb(hue: Float, saturation: Float, lightness: Float): Int {
        val c = (1 - Math.abs(2 * lightness - 1)) * saturation
        val h = (hue % 360 + 360) % 360 / 60f
        val x = c * (1 - Math.abs(h % 2 - 1))
        val (r, g, b) = when (h.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = lightness - c / 2
        fun byte(v: Float) = Math.round((v + m) * 255).coerceIn(0, 255)
        return (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }
}
