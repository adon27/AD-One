package com.adone.app.feature.webadmin.domain

/** What came back for one well-known path. Only the first few kilobytes of the body are ever read. */
class ProbeAnswer(val path: String, val status: Int, val contentType: String, val bodyStart: ByteArray) {
    val text: String get() = String(bodyStart, Charsets.ISO_8859_1)
}

/**
 * Passive assessment: a configuration review built from ordinary GET/HEAD requests and from what the other
 * tools observed. It never sends a payload, never guesses a password and never tries to exploit anything.
 * Every rule checks for a signature in the answer, because many sites answer 200 to any address.
 */
object Passive {
    const val DISCLAIMER = "This is a configuration review, not a penetration test. It only reads what the site hands to any visitor; it sends no attack payloads, guesses no passwords and exploits nothing. A clean result does not prove the site is secure."

    /** Paths requested on every run (plain GET, first 4 KB only). */
    val PATHS = listOf("/.git/HEAD", "/.env", "/.DS_Store", "/server-status", "/phpinfo.php", "/wp-config.php.bak", "/backup.zip", "/.well-known/security.txt")
    /** Requested only when the home page looks like WordPress. */
    val WORDPRESS_PATHS = listOf("/readme.html", "/xmlrpc.php", "/wp-json/wp/v2/users")
    const val MAX_REQUESTS = 25
    const val SPACING_MS = 300L
    const val PROBE_BYTES = 4096

    private fun looksHtml(a: ProbeAnswer): Boolean = a.contentType.contains("html", true) || a.text.trimStart().take(200).lowercase().let { it.startsWith("<!doctype") || it.startsWith("<html") }

    /** Null = nothing notable. The evidence never quotes file contents, which may be secrets. */
    fun judge(a: ProbeAnswer): Finding? {
        val ok = a.status == 200
        val t = a.text
        return when (a.path) {
            "/.git/HEAD" -> if (ok && !looksHtml(a) && (t.trimStart().startsWith("ref: refs/") || Regex("^[0-9a-f]{40}\\s*$").matches(t.trim()))) Finding(
                Level.FAIL, "Git repository is exposed", "GET /.git/HEAD answered 200 with a Git reference. The site's source code and history can be downloaded.",
                "Block access to /.git on the web server and remove the folder from the web root.", Severity.HIGH,
            ) else null
            "/.env" -> if (ok && !looksHtml(a) && Regex("(?m)^\\s*[A-Za-z_][A-Za-z0-9_]*\\s*=").containsMatchIn(t)) Finding(
                Level.FAIL, "Environment file is exposed", "GET /.env answered 200 with KEY=value lines. Such files usually hold database passwords and API keys.",
                "Block /.env on the web server, move it out of the web root, and change every secret it contained.", Severity.HIGH,
            ) else null
            "/.DS_Store" -> if (ok && a.bodyStart.size >= 8 && a.bodyStart[0].toInt() == 0 && a.bodyStart[1].toInt() == 0 && a.bodyStart[2].toInt() == 0 && a.bodyStart[3].toInt() == 1 &&
                String(a.bodyStart, 4, 4, Charsets.ISO_8859_1) == "Bud1") Finding(
                Level.WARN, "macOS .DS_Store file is exposed", "GET /.DS_Store answered 200 with a Finder metadata file; it lists file names in the folder.",
                "Delete the file from the server and block dot-files.", Severity.LOW,
            ) else null
            "/server-status" -> if (ok && t.contains("Apache Server Status", true)) Finding(
                Level.FAIL, "Apache server-status page is public", "GET /server-status answered 200 with the status page; it shows current requests and client addresses.",
                "Restrict mod_status to localhost (Require local).", Severity.MEDIUM,
            ) else null
            // The real page names itself in its <title> ("phpinfo()" or "PHP 8.x - phpinfo()"); a mention elsewhere is not enough.
            "/phpinfo.php" -> if (ok && Regex("<title>[^<]{0,80}phpinfo\\(\\)", RegexOption.IGNORE_CASE).containsMatchIn(t)) Finding(
                Level.FAIL, "phpinfo page is public", "GET /phpinfo.php answered 200 with PHP's configuration page; it reveals paths, modules and settings.",
                "Delete the file.", Severity.MEDIUM,
            ) else null
            "/wp-config.php.bak" -> if (ok && (t.contains("DB_PASSWORD") || t.contains("<?php"))) Finding(
                Level.FAIL, "WordPress configuration backup is exposed", "GET /wp-config.php.bak answered 200 with PHP source. It holds the database password.",
                "Delete the backup file, then change the database password and the WordPress salts.", Severity.HIGH,
            ) else null
            "/backup.zip" -> if (ok && a.bodyStart.size >= 4 && a.bodyStart[0] == 'P'.code.toByte() && a.bodyStart[1] == 'K'.code.toByte() && a.bodyStart[2].toInt() == 3 && a.bodyStart[3].toInt() == 4) Finding(
                Level.FAIL, "Backup archive is downloadable", "GET /backup.zip answered 200 with a ZIP file.",
                "Remove backups from the web root and keep them where the web server cannot serve them.", Severity.HIGH,
            ) else null
            "/.well-known/security.txt", "/security.txt" -> if (ok && !looksHtml(a) && t.contains("Contact:", true)) Finding(
                Level.PASS, "security.txt is published", "Researchers know where to report a problem.", "", Severity.INFO,
            ) else null
            "/readme.html" -> if (ok && t.contains("WordPress", true)) Finding(
                Level.WARN, "WordPress readme.html is public", "GET /readme.html answered 200; it confirms WordPress and can hint at its version.",
                "Delete readme.html (and license.txt) from the site root.", Severity.LOW,
            ) else null
            "/xmlrpc.php" -> if ((a.status == 405 || ok) && t.contains("XML-RPC server accepts POST requests only", true)) Finding(
                Level.WARN, "WordPress XML-RPC is enabled", "GET /xmlrpc.php answered that it accepts POST requests. XML-RPC is often used for password guessing and amplification.",
                "Disable XML-RPC if you do not use the mobile app or Jetpack (block /xmlrpc.php on the web server).", Severity.LOW,
            ) else null
            "/wp-json/wp/v2/users" -> if (ok && t.trimStart().startsWith("[") && t.contains("\"slug\"")) Finding(
                Level.WARN, "WordPress user names can be listed", "GET /wp-json/wp/v2/users answered 200 with a list of accounts. The names themselves are not shown here.",
                "Restrict the users endpoint of the REST API to signed-in users.", Severity.MEDIUM,
            ) else null
            else -> null
        }
    }

    fun looksWordPress(html: String, facts: PageFacts, headers: HeaderSet): Boolean =
        facts.generator?.contains("WordPress", true) == true || html.contains("/wp-content/") || html.contains("/wp-includes/") ||
            headers.values("Link").any { it.contains("wp-json") } || headers.has("X-Pingback")

    fun directoryListing(html: String, facts: PageFacts): Boolean =
        facts.title?.startsWith("Index of /", true) == true || html.take(2000).contains("<h1>Index of /", true)

    private fun severityOfHeader(f: Finding): Severity = when {
        f.title.startsWith("Appears end-of-life") -> Severity.MEDIUM
        f.title.startsWith("Mixed content") || f.title.contains("does not redirect") || f.title.startsWith("Page served over plain HTTP") -> Severity.MEDIUM
        f.title.startsWith("Strict-Transport-Security missing") || f.title.startsWith("Content-Security-Policy missing") -> Severity.LOW
        f.level == Level.FAIL -> Severity.LOW
        else -> Severity.INFO
    }

    /**
     * Puts the report together. Inputs are observations only: the home page (headers, HTML), the header
     * findings, the TLS findings and grade when HTTPS was inspected, and the answers for the well-known paths.
     */
    fun report(
        html: String,
        facts: PageFacts,
        headers: HeaderSet,
        headerFindings: List<Finding>,
        tlsFindings: List<Finding>,
        probes: List<ProbeAnswer>,
    ): List<Finding> {
        val out = ArrayList<Finding>()
        probes.mapNotNull { judge(it) }.forEach { out += it }
        if (probes.any { it.path.endsWith("security.txt") } && out.none { it.title.startsWith("security.txt") }) {
            out += Finding(Level.WARN, "No security.txt", "Neither /.well-known/security.txt nor /security.txt has a Contact: line.", "Publish /.well-known/security.txt with a Contact: address (see securitytxt.org).", Severity.INFO)
        }
        if (directoryListing(html, facts)) out += Finding(Level.FAIL, "Directory listing on the home page", "The page at / is an automatic file index.", "Switch off directory indexes (Apache: Options -Indexes; nginx: autoindex off).", Severity.MEDIUM)
        if (looksWordPress(html, facts, headers)) {
            val version = facts.generator?.takeIf { it.contains("WordPress", true) }
            out += Finding(Level.INFO, "WordPress detected", version?.let { "The page names its generator: ${it.take(60)}" } ?: "The page loads files from /wp-content/ or /wp-includes/.", if (version != null) "Remove the generator meta tag so the version is not advertised." else "", Severity.INFO)
        }
        tlsFindings.filter { it.level == Level.FAIL }.forEach { f ->
            val sev = when {
                f.title.contains("expired") || f.title.contains("does not match") || f.title.startsWith("Self-signed") || f.title.contains("not trusted") -> Severity.HIGH
                f.title.contains("is accepted") || f.title.contains("weak") -> Severity.MEDIUM
                else -> Severity.LOW
            }
            out += f.copy(severity = sev, title = if (f.title.contains("is accepted")) "Outdated TLS: ${f.title}" else f.title)
        }
        headerFindings.filter { it.level == Level.FAIL || it.title.startsWith("Software versions disclosed") }.forEach { f -> out += f.copy(severity = severityOfHeader(f)) }
        if (out.none { it.level == Level.FAIL || it.level == Level.WARN }) out += Finding(Level.PASS, "Nothing notable was found by these checks", "", "", Severity.INFO)
        return out.sortedWith(compareByDescending<Finding> { it.severity?.ordinal ?: 0 }.thenBy { it.level.ordinal })
    }
}

/** The fixed list of ports the audit may connect to, and what an open one means. */
object Ports {
    class Info(val port: Int, val service: String, val risky: Boolean, val advice: String)

    const val MAX_PARALLEL = 8
    const val TIMEOUT_MS = 2000

    private const val DB = "Databases should listen only on localhost or a private network; reach them through a VPN or SSH tunnel."
    val LIST: List<Info> = listOf(
        Info(21, "FTP", true, "FTP sends passwords in clear text. Use SFTP and close this port."),
        Info(22, "SSH", false, "Fine when needed: allow keys only, no root login, and limit by address if you can."),
        Info(23, "Telnet", true, "Telnet is unencrypted remote login. Disable it and use SSH."),
        Info(25, "SMTP", false, "Expected on a mail server only."),
        Info(53, "DNS", false, "Expected on a name server only; make sure it is not an open resolver."),
        Info(80, "HTTP", false, "Expected; it should only redirect to HTTPS."),
        Info(110, "POP3", false, "Unencrypted mail retrieval; prefer 995 (POP3S)."),
        Info(143, "IMAP", false, "Prefer 993 (IMAPS)."),
        Info(443, "HTTPS", false, "Expected."),
        Info(465, "SMTPS", false, "Mail submission over TLS."),
        Info(587, "Submission", false, "Mail submission."),
        Info(993, "IMAPS", false, "Mail over TLS."),
        Info(995, "POP3S", false, "Mail over TLS."),
        Info(1433, "Microsoft SQL Server", true, DB),
        Info(3306, "MySQL / MariaDB", true, DB),
        Info(3389, "Remote Desktop (RDP)", true, "RDP is attacked constantly. Close it to the internet and use a VPN or gateway."),
        Info(5432, "PostgreSQL", true, DB),
        Info(5900, "VNC", true, "VNC is weakly protected remote control. Close it to the internet and tunnel it."),
        Info(6379, "Redis", true, "Redis has no real access control by default. Bind it to localhost."),
        Info(8080, "HTTP (alternate)", false, "Often an admin panel or app server; check it is meant to be public."),
        Info(8443, "HTTPS (alternate)", false, "Often an admin panel; check it is meant to be public."),
        Info(9200, "Elasticsearch", true, "Elasticsearch gives full data access when exposed. Bind it to a private address."),
        Info(27017, "MongoDB", true, DB),
    )

    enum class State { OPEN, CLOSED, NO_ANSWER }
    class Result(val info: Info, val state: State)

    /** "22, 80,443" as the ports of the fixed list it names; anything else is dropped. */
    fun parseBaseline(text: String): List<Int> =
        text.split(',', ' ', ';', '\n').mapNotNull { it.trim().toIntOrNull() }.filter { p -> LIST.any { it.port == p } }.distinct().sorted()

    fun findings(results: List<Result>, expected: List<Int>): List<Finding> {
        val out = ArrayList<Finding>()
        val open = results.filter { it.state == State.OPEN }
        open.forEach { r ->
            val unexpected = expected.isNotEmpty() && r.info.port !in expected
            out += when {
                r.info.risky -> Finding(Level.FAIL, "${r.info.port} ${r.info.service} is open", (if (unexpected) "Not in your expected list. " else "") + "This service should not normally face the internet.", r.info.advice)
                unexpected -> Finding(Level.WARN, "${r.info.port} ${r.info.service} is open (not in your expected list)", "", r.info.advice)
                else -> Finding(Level.PASS, "${r.info.port} ${r.info.service} is open", r.info.advice)
            }
        }
        expected.filter { p -> results.any { it.info.port == p && it.state != State.OPEN } }.forEach { p ->
            out += Finding(Level.WARN, "$p is expected to be open but did not answer", "", "Check the service and the firewall.")
        }
        if (open.isEmpty()) out += Finding(Level.INFO, "No port of the list is open", "Either everything is closed or a firewall drops connections from this network.")
        val silent = results.count { it.state == State.NO_ANSWER }
        out += Finding(Level.INFO, "${results.count { it.state == State.CLOSED }} closed, $silent gave no answer", if (silent > 0) "No answer within 2 seconds usually means a firewall is dropping the connection." else "")
        return out
    }
}
