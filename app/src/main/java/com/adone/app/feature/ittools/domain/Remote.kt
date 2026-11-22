package com.adone.app.feature.ittools.domain

/**
 * A saved SSH target. By design there is no field for a password or a private key: [keyNote] only says which key
 * file to use on the machine that connects (for example "~/.ssh/id_ed25519").
 */
data class SshConnection(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 22,
    val user: String = "",
    val keyNote: String = "",
    val tags: List<String> = emptyList(),
    val jumpHost: String = "",
    val notes: String = "",
)

enum class RemoteKind(val label: String, val defaultPort: Int, val needsHost: Boolean) {
    RDP("Remote Desktop (RDP)", 3389, true),
    VNC("VNC", 5900, true),
    WEB("Web console", 443, false),
    SFTP("SFTP", 22, true),
    FTP("FTP", 21, true),
    TELNET("Telnet", 23, true),
    ANYDESK("AnyDesk", 0, false),
    TEAMVIEWER("TeamViewer", 0, false),
    RUSTDESK("RustDesk", 0, false),
    WOL("Wake-on-LAN", 9, false);

    /** Kinds that are an id to type into another app, not an address to open. */
    val isIdBased: Boolean get() = this == ANYDESK || this == TEAMVIEWER || this == RUSTDESK
}

/**
 * A saved launcher. Which fields matter depends on [kind]: [target] is the web address for WEB, the remote id for the
 * id-based kinds, the MAC address for WOL and an optional path for SFTP/FTP; [broadcast] is used by WOL only.
 */
data class RemoteShortcut(
    val id: String,
    val name: String,
    val kind: RemoteKind,
    val host: String = "",
    val port: Int = 0,
    val user: String = "",
    val target: String = "",
    val broadcast: String = "255.255.255.255",
    val group: String = "",
    val notes: String = "",
)

data class ItVault(val ssh: List<SshConnection> = emptyList(), val remote: List<RemoteShortcut> = emptyList())

object HostRules {
    private val HOST = Regex("^[A-Za-z0-9_]([A-Za-z0-9_.-]{0,251}[A-Za-z0-9_])?$")

    /** A host name, an IPv4 address or an IPv6 address (with or without brackets). */
    fun validHost(host: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || h.length > 253) return false
        return HOST.matches(h) || IpTools.parseV6(h) != null
    }

    fun isV6(host: String): Boolean = host.contains(':') && IpTools.parseV6(host) != null

    /** IPv6 literals need brackets inside a URI. */
    fun forUri(host: String): String {
        val h = host.trim().removePrefix("[").removeSuffix("]")
        return if (isV6(h)) "[$h]" else h
    }

    fun validPort(port: Int): Boolean = port in 1..65535

    /** User names are sent to another app inside a URI: allow what real accounts use, nothing that could change the URI. */
    fun validUser(user: String): Boolean = user.length <= 64 && user.all { it.isLetterOrDigit() || it in "._-@\\$+" }
}

data class SshErrors(val name: String? = null, val host: String? = null, val port: String? = null, val user: String? = null, val jump: String? = null) {
    val ok: Boolean get() = name == null && host == null && port == null && user == null && jump == null
}

object SshTools {
    const val MAX_NAME = 60
    const val MAX_NOTES = 1000
    const val MAX_ITEMS = 500

    fun validate(name: String, host: String, portText: String, user: String, jump: String): SshErrors = SshErrors(
        name = when { name.isBlank() -> "Give it a name"; name.length > MAX_NAME -> "At most $MAX_NAME characters"; else -> null },
        host = if (HostRules.validHost(host)) null else "Enter a host name or IP address",
        port = if (portText.trim().toIntOrNull()?.let(HostRules::validPort) == true) null else "A port is 1 to 65535",
        user = if (HostRules.validUser(user.trim())) null else "Letters, digits and . _ - @ only",
        jump = if (jump.isBlank() || jump.trim().split(',').all { validJump(it.trim()) }) null else "Write it as user@host:port (user and port optional)",
    )

    private fun validJump(j: String): Boolean {
        val hostPort = j.substringAfterLast('@')
        val user = if ('@' in j) j.substringBeforeLast('@') else ""
        val port = if (hostPort.count { it == ':' } == 1) hostPort.substringAfter(':') else ""
        val host = if (port.isEmpty()) hostPort else hostPort.substringBefore(':')
        return HostRules.validUser(user) && HostRules.validHost(host) && (port.isEmpty() || port.toIntOrNull()?.let(HostRules::validPort) == true)
    }

    /** ssh://user@host:port — the form Termux, ConnectBot, JuiceSSH and Termius register for. */
    fun uri(c: SshConnection): String = buildString {
        append("ssh://")
        if (c.user.isNotBlank()) append(Codecs.urlEncode(c.user.trim())).append('@')
        append(HostRules.forUri(c.host))
        append(':').append(c.port)
    }

    private fun shellQuote(s: String): String = if (s.all { it.isLetterOrDigit() || it in "._-/~@:+=" }) s else "'" + s.replace("'", "'\\''") + "'"

    /** The command to type in a terminal. Options appear only when they differ from ssh's defaults. */
    fun command(c: SshConnection): String = buildString {
        append("ssh")
        if (c.port != 22) append(" -p ").append(c.port)
        if (c.keyNote.isNotBlank() && looksLikePath(c.keyNote)) append(" -i ").append(shellQuote(c.keyNote.trim()))
        if (c.jumpHost.isNotBlank()) append(" -J ").append(shellQuote(c.jumpHost.trim()))
        append(' ')
        if (c.user.isNotBlank()) append(shellQuote(c.user.trim())).append('@')
        append(c.host.trim().removePrefix("[").removeSuffix("]"))
    }

    /** A key note is free text; only something shaped like a file path is passed to ssh. */
    fun looksLikePath(note: String): Boolean {
        val n = note.trim()
        return n.isNotEmpty() && !n.contains('\n') && (n.startsWith("~") || n.startsWith("/") || n.startsWith("%") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(n) || (!n.contains(' ') && (n.contains('/') || n.contains('\\'))))
    }

    private fun alias(name: String): String = name.trim().replace(Regex("[\\s*?!\"#]+"), "-").trim('-').ifEmpty { "host" }

    private fun configValue(v: String): String = if (v.any { it.isWhitespace() }) "\"$v\"" else v

    /** OpenSSH client configuration, one Host block per connection. Tags and notes travel as comments. */
    fun exportConfig(list: List<SshConnection>): String = buildString {
        append("# Exported from AD ONE. Passwords and private keys are never stored or exported.\n")
        val used = HashSet<String>()
        for (c in list) {
            var a = alias(c.name)
            var n = 2
            while (!used.add(a.lowercase())) a = alias(c.name) + "-" + n++
            append('\n')
            if (c.tags.isNotEmpty()) append("# tags: ").append(c.tags.joinToString(", ")).append('\n')
            c.notes.lineSequence().filter { it.isNotBlank() }.forEach { append("# ").append(it.trim()).append('\n') }
            append("Host ").append(a).append('\n')
            append("    HostName ").append(c.host.trim()).append('\n')
            if (c.port != 22) append("    Port ").append(c.port).append('\n')
            if (c.user.isNotBlank()) append("    User ").append(c.user.trim()).append('\n')
            if (c.keyNote.isNotBlank() && looksLikePath(c.keyNote)) append("    IdentityFile ").append(configValue(c.keyNote.trim())).append('\n')
            if (c.jumpHost.isNotBlank()) append("    ProxyJump ").append(c.jumpHost.trim()).append('\n')
        }
    }

    /**
     * Reads Host blocks from ssh_config text: HostName, Port, User, IdentityFile and ProxyJump. Wildcard blocks
     * (Host *, Host *.lan) are templates, not machines, and are skipped; so is everything this tool has no field for.
     * [newId] supplies the id of each connection.
     */
    fun importConfig(text: String, newId: () -> String): List<SshConnection> {
        val out = ArrayList<SshConnection>()
        var current: SshConnection? = null
        var tags: List<String> = emptyList()
        var notes = ArrayList<String>()
        fun flush() {
            current?.let { c -> if (HostRules.validHost(c.host) && out.size < MAX_ITEMS) out.add(c) }
            current = null
        }
        for (raw in text.take(1_000_000).lineSequence()) {
            val line = raw.trim()
            // Comments directly above a Host line belong to that host; a blank line ends such a run.
            if (line.isEmpty()) { tags = emptyList(); notes = ArrayList(); continue }
            if (line.startsWith("#")) {
                val body = line.trimStart('#').trim()
                if (body.startsWith("tags:", ignoreCase = true)) tags = body.substring(5).split(',').map { it.trim().take(30) }.filter { it.isNotEmpty() }.take(10)
                else if (body.isNotEmpty() && notes.size < 20) notes.add(body.take(200))
                continue
            }
            // "Keyword value" or "Keyword=value"; the keyword is not case-sensitive.
            val split = line.indexOfFirst { it == ' ' || it == '\t' || it == '=' }
            if (split <= 0) continue
            val key = line.substring(0, split).lowercase()
            val value = line.substring(split + 1).trim().trimStart('=').trim().removeSurrounding("\"")
            if (value.isEmpty()) continue
            if (key == "host" || key == "match") {
                flush()
                val names = if (key == "host") value.split(Regex("\\s+")).filter { n -> n.none { it == '*' || it == '?' || it == '!' } } else emptyList()
                current = names.firstOrNull()?.let { SshConnection(newId(), it.take(MAX_NAME), it, tags = tags, notes = notes.joinToString("\n").take(MAX_NOTES)) }
                tags = emptyList(); notes = ArrayList()
                continue
            }
            val c = current ?: continue
            current = when (key) {
                "hostname" -> c.copy(host = value)
                "port" -> value.toIntOrNull()?.takeIf(HostRules::validPort)?.let { c.copy(port = it) } ?: c
                "user" -> if (HostRules.validUser(value)) c.copy(user = value) else c
                "identityfile" -> if (c.keyNote.isEmpty()) c.copy(keyNote = value.take(200)) else c
                "proxyjump" -> if (value.equals("none", ignoreCase = true)) c else c.copy(jumpHost = value.take(200))
                else -> c
            }
        }
        flush()
        return out
    }
}

data class RemoteErrors(val name: String? = null, val host: String? = null, val port: String? = null, val user: String? = null, val target: String? = null, val broadcast: String? = null) {
    val ok: Boolean get() = listOf(name, host, port, user, target, broadcast).all { it == null }
}

object RemoteTools {
    /** Android package of the app that handles each id-based kind. */
    fun packageOf(kind: RemoteKind): String? = when (kind) {
        RemoteKind.ANYDESK -> "com.anydesk.anydeskandroid"
        RemoteKind.TEAMVIEWER -> "com.teamviewer.teamviewer.market.mobile"
        RemoteKind.RUSTDESK -> "com.carriez.flutter_hbb"
        else -> null
    }

    fun targetLabel(kind: RemoteKind): String? = when (kind) {
        RemoteKind.WEB -> "Web address"
        RemoteKind.ANYDESK, RemoteKind.TEAMVIEWER, RemoteKind.RUSTDESK -> "${kind.label} ID"
        RemoteKind.WOL -> "MAC address"
        RemoteKind.SFTP, RemoteKind.FTP -> "Folder (optional)"
        else -> null
    }

    /** The web address with https:// added when no scheme was typed. Only http and https are accepted. */
    fun webUrl(text: String): String? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 500 || t.any { it.isWhitespace() || it < ' ' }) return null
        val withScheme = if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else if (t.contains("://")) return null else "https://$t"
        val host = withScheme.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val bare = if (host.startsWith("[")) host.substringBefore(']') + "]" else host.substringBefore(':')
        return if (HostRules.validHost(bare)) withScheme else null
    }

    fun validate(kind: RemoteKind, name: String, host: String, portText: String, user: String, target: String, broadcast: String): RemoteErrors {
        val port = portText.trim().toIntOrNull()
        return RemoteErrors(
            name = when { name.isBlank() -> "Give it a name"; name.length > SshTools.MAX_NAME -> "At most ${SshTools.MAX_NAME} characters"; else -> null },
            host = if (!kind.needsHost || HostRules.validHost(host)) null else "Enter a host name or IP address",
            port = if ((!kind.needsHost && kind != RemoteKind.WOL) || (port != null && HostRules.validPort(port))) null else "A port is 1 to 65535",
            user = if (HostRules.validUser(user.trim())) null else "Letters, digits and . _ - @ \\ only",
            target = when (kind) {
                RemoteKind.WEB -> if (webUrl(target) == null) "Enter a web address, for example https://router.lan" else null
                RemoteKind.WOL -> if (MacTools.parse(target) == null) "Enter a MAC address, for example 00:11:22:33:44:55" else null
                RemoteKind.ANYDESK, RemoteKind.TEAMVIEWER, RemoteKind.RUSTDESK -> if (target.trim().length in 3..64 && target.trim().all { it.isLetterOrDigit() || it in " -_.@" }) null else "Enter the ID shown on the other computer"
                else -> if (target.length > 300 || target.any { it < ' ' }) "Not a valid folder" else null
            },
            broadcast = if (kind != RemoteKind.WOL || IpTools.parseDotted(broadcast.trim()) != null) null else "Enter an IPv4 broadcast address, for example 192.168.1.255",
        )
    }

    /**
     * The address handed to another app with ACTION_VIEW, or null for kinds that are not opened by address
     * (the id-based ones and Wake-on-LAN).
     */
    fun uri(s: RemoteShortcut): String? {
        val host = HostRules.forUri(s.host)
        val port = if (HostRules.validPort(s.port)) s.port else s.kind.defaultPort
        val user = s.user.trim()
        return when (s.kind) {
            // The form Microsoft's Remote Desktop / Windows App clients register: values are typed (s: = string).
            RemoteKind.RDP -> "rdp://full%20address=s:$host:$port" + if (user.isEmpty()) "" else "&username=s:" + Codecs.urlEncode(user)
            RemoteKind.VNC -> "vnc://$host:$port"
            RemoteKind.TELNET -> "telnet://$host:$port"
            RemoteKind.SFTP, RemoteKind.FTP -> {
                val path = s.target.trim().let { if (it.isEmpty()) "" else "/" + it.trimStart('/').split('/').joinToString("/") { p -> Codecs.urlEncode(p) } }
                s.kind.name.lowercase() + "://" + (if (user.isEmpty()) "" else Codecs.urlEncode(user) + "@") + "$host:$port$path"
            }
            RemoteKind.WEB -> webUrl(s.target)
            else -> null
        }
    }

    /** What the row shows under the name. */
    fun summary(s: RemoteShortcut): String = when (s.kind) {
        RemoteKind.WEB -> s.target.trim()
        RemoteKind.WOL -> (MacTools.describe(s.target)?.colon ?: s.target) + " via " + s.broadcast
        RemoteKind.ANYDESK, RemoteKind.TEAMVIEWER, RemoteKind.RUSTDESK -> "ID " + s.target.trim()
        else -> (if (s.user.isBlank()) "" else s.user.trim() + "@") + s.host.trim() + ":" + (if (HostRules.validPort(s.port)) s.port else s.kind.defaultPort)
    }
}

object WakeOnLan {
    /** The magic packet: six bytes of 0xFF, then the target's MAC address sixteen times (102 bytes). */
    fun magicPacket(mac: ByteArray): ByteArray {
        require(mac.size == 6) { "A MAC address has 6 bytes" }
        val packet = ByteArray(102)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (rep in 0 until 16) System.arraycopy(mac, 0, packet, 6 + rep * 6, 6)
        return packet
    }
}

/** The saved connections and shortcuts as one JSON document. It is encrypted before it is written to storage. */
object VaultCodec {
    private fun s(v: String) = JNode.Str(v)

    fun encode(v: ItVault): String = JsonTool.minify(JNode.Obj(listOf(
        "version" to JNode.Num("1"),
        "ssh" to JNode.Arr(v.ssh.map { c ->
            JNode.Obj(listOf(
                "id" to s(c.id), "name" to s(c.name), "host" to s(c.host), "port" to JNode.Num(c.port.toString()), "user" to s(c.user),
                "keyNote" to s(c.keyNote), "tags" to JNode.Arr(c.tags.map(::s)), "jumpHost" to s(c.jumpHost), "notes" to s(c.notes),
            ))
        }),
        "remote" to JNode.Arr(v.remote.map { r ->
            JNode.Obj(listOf(
                "id" to s(r.id), "name" to s(r.name), "kind" to s(r.kind.name), "host" to s(r.host), "port" to JNode.Num(r.port.toString()),
                "user" to s(r.user), "target" to s(r.target), "broadcast" to s(r.broadcast), "group" to s(r.group), "notes" to s(r.notes),
            ))
        }),
    )))

    private fun str(o: JNode.Obj, key: String, max: Int = 300): String = ((o.get(key) as? JNode.Str)?.value ?: "").take(max)
    private fun int(o: JNode.Obj, key: String): Int = (o.get(key) as? JNode.Num)?.text?.toIntOrNull() ?: 0

    /** @throws JsonError when the text is not JSON at all. Entries that are incomplete are dropped, not guessed. */
    fun decode(json: String): ItVault {
        val root = JsonTool.parse(json) as? JNode.Obj ?: return ItVault()
        val ssh = ((root.get("ssh") as? JNode.Arr)?.items ?: emptyList()).mapNotNull { it as? JNode.Obj }.mapNotNull { o ->
            val id = str(o, "id", 64)
            val host = str(o, "host")
            if (id.isEmpty() || host.isEmpty()) null else SshConnection(
                id, str(o, "name", SshTools.MAX_NAME), host, int(o, "port").takeIf(HostRules::validPort) ?: 22, str(o, "user", 64), str(o, "keyNote"),
                ((o.get("tags") as? JNode.Arr)?.items ?: emptyList()).mapNotNull { (it as? JNode.Str)?.value?.take(30) }.take(10),
                str(o, "jumpHost"), str(o, "notes", SshTools.MAX_NOTES),
            )
        }
        val remote = ((root.get("remote") as? JNode.Arr)?.items ?: emptyList()).mapNotNull { it as? JNode.Obj }.mapNotNull { o ->
            val id = str(o, "id", 64)
            val kind = RemoteKind.entries.firstOrNull { it.name == str(o, "kind", 20) }
            if (id.isEmpty() || kind == null) null else RemoteShortcut(
                id, str(o, "name", SshTools.MAX_NAME), kind, str(o, "host"), int(o, "port"), str(o, "user", 64), str(o, "target", 500),
                str(o, "broadcast", 40).ifEmpty { "255.255.255.255" }, str(o, "group", 40), str(o, "notes", SshTools.MAX_NOTES),
            )
        }
        return ItVault(ssh.take(SshTools.MAX_ITEMS), remote.take(SshTools.MAX_ITEMS))
    }
}
