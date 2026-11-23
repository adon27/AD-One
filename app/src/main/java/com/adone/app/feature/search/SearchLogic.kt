package com.adone.app.feature.search

import com.adone.app.core.util.JsonGuard
import com.adone.app.core.util.safelyOrNull
import org.json.JSONObject
import java.util.Locale

/** One line of text fit for a list: no line breaks or control characters, at most [max] characters. */
internal fun tidy(text: String?, max: Int = 120): String {
    if (text.isNullOrEmpty() || max <= 0) return ""
    val out = StringBuilder(minOf(text.length, max))
    var space = false
    for (ch in text) {
        if (ch.isWhitespace() || ch.isISOControl()) { space = true; continue }
        if (space && out.isNotEmpty()) out.append(' ')
        space = false
        out.append(ch)
        if (out.length >= max) break
    }
    return out.toString().take(max).trimEnd()
}

/** A screen that can be found by name. [words] are extra things people type when they mean it. */
data class AppEntry(val route: String, val title: String, val tagline: String = "", val words: String = "")

/** Finding screens and tools by name: typing "ping" or "bills" offers the tool itself. */
object AppSearch {
    const val KIND = "Screens and tools"
    const val MAX_RESULTS = 8
    private const val MAX_QUERY_WORDS = 6

    /** Screens that exist whatever the module and tool lists say. */
    private val ALWAYS = setOf("briefing")

    /** What people type when they mean a module or tool, by route. Entries for a route this build does not have are ignored. */
    val WORDS: Map<String, String> = mapOf(
        "finance" to "money expense expenses income budget bank account spending salary transactions cash",
        "health" to "weight water sleep workout exercise gym steps blood pressure fitness",
        "habits" to "routine streak daily tracker",
        "calendar" to "tasks todo to-do events agenda schedule meeting appointment project deadline",
        "knowledge" to "notes flashcards learning study books courses memo",
        "journal" to "diary mood entries writing",
        "vault" to "passwords logins secrets cards identity secure notes",
        "relationships" to "people contacts birthdays friends family anniversary",
        "vehicle" to "car bike scooter fuel petrol diesel mileage service insurance pollution registration",
        "shopping" to "grocery groceries list inventory stock chores home pantry",
        "travel" to "trips itinerary packing holiday vacation flight hotel",
        "assistant" to "reminders remind inbox quick capture alarm",
        "safety" to "sos emergency contacts check-in checkin help",
        "wellbeing" to "screen time focus timer pomodoro app limits",
        "upi" to "pay payment qr scan gpay phonepe paytm bhim send money",
        "receipts" to "bill invoice gst scan shop purchase warranty",
        "authenticator" to "2fa otp totp two-factor codes verification",
        "wallet" to "id aadhaar pan passport licence license card documents",
        "scanner" to "scan document paper camera pdf",
        "pdftools" to "pdf merge split compress convert pages",
        "imagetools" to "image photo picture resize compress convert crop",
        "recorder" to "voice audio record recording memo microphone",
        "weather" to "forecast rain temperature umbrella sun",
        "places" to "maps navigation directions location address home work",
        "news" to "headlines newspaper kerala india world",
        "smscapture" to "sms bank messages transactions import",
        "reading" to "books ideas summaries library",
        "cleaner" to "storage junk duplicates large files free space cache",
        "nettools" to "network internet speed ping dns wifi wi-fi traceroute ports whois ip",
        "ittools" to "hash json jwt base64 regex password generator qr ssh log timestamp",
        "webadmin" to "website uptime ssl certificate dns mail security domain monitor",
        "briefing" to "today morning briefing summary agenda due overdue",
        "bills" to "bill bills due payment electricity water rent emi subscription recharge",
        "lend" to "lend lent borrow borrowed loan owe owes debt money back",
        "expiry" to "expiry expires expiring renewal renew warranty passport licence insurance",
        "capture" to "capture quick note jot idea inbox",
        "aichat" to "ai chat apertus assistant llm ask question",
        "snippets" to "snippet snippets code commands text templates copy paste",
        "worklog" to "work log timesheet hours time tracking job",
        "clients" to "client clients customers contacts sites companies",
        "runbooks" to "runbook runbooks checklist procedure steps how-to playbook",
    )

    /** Screens one level inside a tool. Only offered when the tool itself ([AppEntry.route] up to the "/") exists. */
    val INSIDE: List<AppEntry> = listOf(
        AppEntry("briefing", "Today", "Your day at a glance", "morning briefing summary agenda due overdue"),
        AppEntry("nettools/speed", "Speed test", "Network Diagnostics", "internet download upload mbps bandwidth"),
        AppEntry("nettools/ping", "Ping", "Network Diagnostics", "latency reachable host response time"),
        AppEntry("nettools/multiping", "Ping several hosts", "Network Diagnostics", "multi ping compare latency"),
        AppEntry("nettools/traceroute", "Traceroute", "Network Diagnostics", "route hops path tracert"),
        AppEntry("nettools/dns", "DNS lookup", "Network Diagnostics", "domain records nslookup dig resolve"),
        AppEntry("nettools/whois", "WHOIS lookup", "Network Diagnostics", "domain owner registrar"),
        AppEntry("nettools/ip", "IP address check", "Network Diagnostics", "public ip my ip isp location"),
        AppEntry("nettools/subnet", "Subnet calculator", "Network Diagnostics", "cidr netmask network range"),
        AppEntry("nettools/ports", "Port checker", "Network Diagnostics", "open port scan tcp"),
        AppEntry("nettools/wifi", "Wi-Fi analyser", "Network Diagnostics", "wifi signal channel strength"),
        AppEntry("nettools/monitor", "Network monitor", "Network Diagnostics", "connection watch drops"),
        AppEntry("nettools/loss", "Packet loss test", "Network Diagnostics", "packets jitter drops"),
        AppEntry("ittools/ip", "IP & MAC lookup", "IT Toolbox", "ipv4 ipv6 vendor oui address"),
        AppEntry("ittools/dns", "DNS diagnostics", "IT Toolbox", "resolver propagation records"),
        AppEntry("ittools/hash", "File hash", "IT Toolbox", "md5 sha checksum verify"),
        AppEntry("ittools/password", "Password generator", "IT Toolbox", "random passphrase pin secure"),
        AppEntry("ittools/qr", "QR generator", "IT Toolbox", "qr code wifi link contact"),
        AppEntry("ittools/json", "JSON formatter", "IT Toolbox", "pretty print validate minify"),
        AppEntry("ittools/base64", "Base64, URL & hex", "IT Toolbox", "encode decode"),
        AppEntry("ittools/jwt", "JWT decoder", "IT Toolbox", "token claims bearer"),
        AppEntry("ittools/regex", "Regex tester", "IT Toolbox", "regular expression pattern match"),
        AppEntry("ittools/log", "Log analyser", "IT Toolbox", "logs errors syslog"),
        AppEntry("ittools/time", "Date & timestamp", "IT Toolbox", "unix epoch cron timezone"),
        AppEntry("ittools/ssh", "SSH connections", "IT Toolbox", "terminal server shell"),
        AppEntry("ittools/remote", "Remote admin", "IT Toolbox", "rdp vnc wake-on-lan router"),
    )

    /**
     * Everything that can be found by name: the modules and tools in [top] with their extra words, plus the
     * screens inside the tools that exist. A route appears once.
     */
    fun catalogue(top: List<AppEntry>): List<AppEntry> {
        val main = top.filter { it.route.isNotBlank() }.distinctBy { it.route }
            .map { it.copy(words = (it.words + " " + WORDS[it.route].orEmpty()).trim()) }
        val known = main.map { it.route }.toSet()
        val inside = INSIDE.filter { it.route !in known && (it.route.substringBefore('/') in known || it.route.substringBefore('/') in ALWAYS) }
        return main + inside
    }

    private fun words(text: String): List<String> = text.lowercase(Locale.ROOT).split(' ', '\t', '\n', '\r', ',', '/', '&', '(', ')', ':').filter { it.isNotEmpty() }

    /**
     * The entries that fit [query], best first. Every word typed must be found in the entry's title, tagline
     * or extra words; a match in the title counts for more, and the start of a word for more than its middle.
     */
    fun match(query: String, catalogue: List<AppEntry>, limit: Int = MAX_RESULTS): List<AppEntry> {
        val typed = query.trim().take(100)
        if (typed.length < SearchQuery.MIN_LENGTH || limit <= 0) return emptyList()
        val wanted = words(typed).take(MAX_QUERY_WORDS)
        if (wanted.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<AppEntry, Int>>()
        for (entry in catalogue) {
            val title = entry.title.lowercase(Locale.ROOT)
            val titleWords = words(entry.title)
            val rest = entry.tagline.lowercase(Locale.ROOT) + " " + entry.words.lowercase(Locale.ROOT)
            val restWords = words(rest)
            var score = 0
            var all = true
            for (w in wanted) {
                score += when {
                    titleWords.any { it == w } -> 100
                    titleWords.any { it.startsWith(w) } -> 60
                    title.contains(w) -> 40
                    restWords.any { it == w } -> 30
                    restWords.any { it.startsWith(w) } -> 20
                    rest.contains(w) -> 10
                    else -> { all = false; 0 }
                }
                if (!all) break
            }
            if (all) scored += entry to score
        }
        return scored.sortedWith(compareByDescending<Pair<AppEntry, Int>> { it.second }.thenBy { it.first.title.lowercase(Locale.ROOT) }).take(limit).map { it.first }
    }
}

/**
 * The only thing search ever reads from a vault item: its title. The item's decrypted text is JSON; the
 * title is taken out of it and everything else (user names, passwords, card numbers, notes) is left unread.
 */
object VaultTitles {
    const val KIND = "Vault"
    /** How many vault items one search looks at. */
    const val MAX_ITEMS = 500
    const val MAX_TITLE = 80
    private const val MAX_JSON_CHARS = 400_000
    private const val MAX_DEPTH = 16

    /** The title inside a decrypted vault item, or null when there is none or the text cannot be read. */
    fun titleOf(json: String?): String? = safelyOrNull {
        if (json.isNullOrEmpty() || json.length > MAX_JSON_CHARS || JsonGuard.tooDeep(json, MAX_DEPTH)) null
        else (JSONObject(json).opt("title") as? String)?.let { tidy(it, MAX_TITLE) }?.takeIf { it.isNotEmpty() }
    }

    fun matches(title: String, query: String): Boolean {
        val q = query.trim()
        return q.length >= SearchQuery.MIN_LENGTH && title.contains(q, ignoreCase = true)
    }

    /** What kind of vault item it is, from the one thing stored unencrypted. */
    fun label(category: String?): String = when (category) {
        "LOGIN" -> "Login"
        "CARD" -> "Card"
        "IDENTITY" -> "Identity"
        "NOTE" -> "Secure note"
        else -> "Vault item"
    }
}

/** One thing found. [route] is the screen that shows it. */
data class SearchResult(val kind: String, val title: String, val subtitle: String, val route: String, val updatedAt: Long = 0L)

/** Results of one kind ("Task", "Bill", "Vault"). [total] may be larger than the number of [results] kept. */
data class SearchGroup(val kind: String, val total: Int, val results: List<SearchResult>)

object SearchGrouping {
    const val MAX_PER_GROUP = 25
    const val MAX_GROUPS = 40
    const val OTHER = "Other"

    /**
     * Groups what was found by kind. [first] (screens and tools) keeps its order and comes first; the rest is
     * grouped by kind, newest first inside a group, and the group with the newest item first.
     */
    fun group(first: List<SearchResult>, rest: List<SearchResult>, perGroup: Int = MAX_PER_GROUP): List<SearchGroup> {
        val keep = perGroup.coerceAtLeast(1)
        val out = ArrayList<SearchGroup>()
        if (first.isNotEmpty()) out += SearchGroup(first[0].kind, first.size, first.take(keep))
        val byKind = LinkedHashMap<String, MutableList<SearchResult>>()
        val names = HashMap<String, String>()
        for (r in rest) {
            val name = tidy(r.kind, 40).ifEmpty { OTHER }
            val key = name.lowercase(Locale.ROOT)
            names.getOrPut(key) { name }
            byKind.getOrPut(key) { ArrayList() }.add(r)
        }
        val groups = byKind.map { (key, items) ->
            val sorted = items.sortedByDescending { it.updatedAt }
            SearchGroup(names[key] ?: OTHER, sorted.size, sorted.take(keep))
        }.sortedWith(compareByDescending<SearchGroup> { it.results.firstOrNull()?.updatedAt ?: 0L }.thenBy { it.kind.lowercase(Locale.ROOT) })
        out += groups
        return out.take(MAX_GROUPS)
    }

    fun total(groups: List<SearchGroup>): Int = groups.sumOf { it.total }

    /** "1 result", "12 results". */
    fun countLabel(total: Int): String = if (total == 1) "1 result" else "$total results"
}
