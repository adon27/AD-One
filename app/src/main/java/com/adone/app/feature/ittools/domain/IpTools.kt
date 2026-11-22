package com.adone.app.feature.ittools.domain

/** What kind of network an address belongs to. Only [PUBLIC] addresses are worth an online lookup. */
enum class IpKind(val label: String, val meaning: String) {
    PUBLIC("Public", "Routable on the internet."),
    PRIVATE("Private", "Used inside a home or office network; never routed on the internet."),
    LOOPBACK("Loopback", "Always means \"this device itself\"."),
    LINK_LOCAL("Link-local", "Self-assigned; only valid on the directly attached network. On IPv4 it usually means DHCP failed."),
    CGNAT("Carrier-grade NAT", "Shared address space an internet provider uses between its customers and its NAT (RFC 6598)."),
    MULTICAST("Multicast", "Addresses a group of listeners, not one device."),
    DOCUMENTATION("Documentation", "Reserved for examples in manuals; should never appear on a real network."),
    UNSPECIFIED("Unspecified", "\"No address\": used before a device has one, or to mean every address when listening."),
    BROADCAST("Broadcast", "Reaches every device on the local network."),
    RESERVED("Reserved", "Set aside by IANA for a special purpose; not a normal host address."),
}

data class IpReport(
    val version: Int,
    val canonical: String,
    val kind: IpKind,
    /** Extra detail about the range, e.g. "10.0.0.0/8 (RFC 1918)". */
    val range: String,
    val rows: List<Pair<String, String>>,
)

/** Pure address arithmetic. Nothing here touches the network. */
object IpTools {
    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    /** Strict dotted quad: four decimal parts 0..255, at most three digits each. */
    fun parseDotted(text: String): Long? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        var value = 0L
        for (p in parts) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            val n = p.toInt()
            if (n > 255) return null
            value = (value shl 8) or n.toLong()
        }
        return value
    }

    /** Dotted quad, a plain integer (0..4294967295) or 0x-prefixed hex, as people paste them from tools. */
    fun parseV4(input: String): Long? {
        val s = input.trim()
        if (s.isEmpty() || s.length > 40) return null
        parseDotted(s)?.let { return it }
        if (s.startsWith("0x", ignoreCase = true)) {
            val h = s.substring(2)
            return if (h.length in 1..8 && h.all(::isHex)) h.toLong(16) else null
        }
        if (s.length <= 10 && s.all { it in '0'..'9' }) return s.toLong().takeIf { it <= 0xFFFFFFFFL }
        return null
    }

    fun v4ToString(v: Long): String = "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"

    fun v4Binary(v: Long): String = (3 downTo 0).joinToString(".") { ((v shr (it * 8)) and 255).toString(2).padStart(8, '0') }

    fun v4Hex(v: Long): String = "0x" + v.toString(16).uppercase().padStart(8, '0')

    /** 16 bytes, or null. Accepts "::", an embedded IPv4 tail, a zone id (%eth0) and surrounding brackets. */
    fun parseV6(input: String): ByteArray? {
        var s = input.trim().substringBefore('%').removePrefix("[").removeSuffix("]")
        if (s.length < 2 || s.length > 45 || !s.contains(':')) return null
        var tail: Long? = null
        if (s.contains('.')) {
            val cut = s.lastIndexOf(':')
            tail = parseDotted(s.substring(cut + 1)) ?: return null
            s = s.substring(0, cut + 1) + "0:0"
        }
        val gap = s.indexOf("::")
        if (gap >= 0 && s.indexOf("::", gap + 1) >= 0) return null
        val groups: List<String> = if (gap >= 0) {
            val head = s.substring(0, gap).let { if (it.isEmpty()) emptyList() else it.split(':') }
            val rest = s.substring(gap + 2).let { if (it.isEmpty()) emptyList() else it.split(':') }
            val missing = 8 - head.size - rest.size
            if (missing < 1) return null
            head + List(missing) { "0" } + rest
        } else {
            s.split(':')
        }
        if (groups.size != 8) return null
        val out = ByteArray(16)
        for ((i, g) in groups.withIndex()) {
            if (g.isEmpty() || g.length > 4 || !g.all(::isHex)) return null
            val v = g.toInt(16)
            out[i * 2] = (v shr 8).toByte()
            out[i * 2 + 1] = v.toByte()
        }
        if (tail != null) for (i in 0..3) out[12 + i] = (tail shr ((3 - i) * 8)).toByte()
        return out
    }

    private fun group(b: ByteArray, i: Int): Int = ((b[i * 2].toInt() and 255) shl 8) or (b[i * 2 + 1].toInt() and 255)

    /** All eight groups, four digits each. */
    fun expandV6(b: ByteArray): String = (0 until 8).joinToString(":") { group(b, it).toString(16).padStart(4, '0') }

    /** RFC 5952: lower case, no leading zeros, the longest run of two or more zero groups (the first, on a tie) becomes "::". */
    fun compressV6(b: ByteArray): String {
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (group(b, i) == 0) {
                var j = i
                while (j < 8 && group(b, j) == 0) j++
                if (j - i > bestLen) { bestStart = i; bestLen = j - i }
                i = j
            } else i++
        }
        if (bestLen < 2) return (0 until 8).joinToString(":") { group(b, it).toString(16) }
        val head = (0 until bestStart).joinToString(":") { group(b, it).toString(16) }
        val rest = (bestStart + bestLen until 8).joinToString(":") { group(b, it).toString(16) }
        return "$head::$rest"
    }

    fun reverseV4(v: Long): String = "${v and 255}.${(v shr 8) and 255}.${(v shr 16) and 255}.${(v shr 24) and 255}.in-addr.arpa"

    fun reverseV6(b: ByteArray): String {
        val sb = StringBuilder(72)
        for (i in 15 downTo 0) {
            val x = b[i].toInt() and 255
            sb.append((x and 15).toString(16)).append('.').append((x shr 4).toString(16)).append('.')
        }
        return sb.append("ip6.arpa").toString()
    }

    private fun inV4(v: Long, base: String, bits: Int): Boolean {
        val b = parseDotted(base) ?: return false
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        return (v and mask) == (b and mask)
    }

    fun classifyV4(v: Long): Pair<IpKind, String> = when {
        v == 0L -> IpKind.UNSPECIFIED to "0.0.0.0"
        v == 0xFFFFFFFFL -> IpKind.BROADCAST to "255.255.255.255 (limited broadcast)"
        inV4(v, "0.0.0.0", 8) -> IpKind.RESERVED to "0.0.0.0/8 (\"this network\")"
        inV4(v, "10.0.0.0", 8) -> IpKind.PRIVATE to "10.0.0.0/8 (RFC 1918)"
        inV4(v, "172.16.0.0", 12) -> IpKind.PRIVATE to "172.16.0.0/12 (RFC 1918)"
        inV4(v, "192.168.0.0", 16) -> IpKind.PRIVATE to "192.168.0.0/16 (RFC 1918)"
        inV4(v, "100.64.0.0", 10) -> IpKind.CGNAT to "100.64.0.0/10 (RFC 6598)"
        inV4(v, "127.0.0.0", 8) -> IpKind.LOOPBACK to "127.0.0.0/8"
        inV4(v, "169.254.0.0", 16) -> IpKind.LINK_LOCAL to "169.254.0.0/16 (APIPA)"
        inV4(v, "192.0.2.0", 24) -> IpKind.DOCUMENTATION to "192.0.2.0/24 (TEST-NET-1)"
        inV4(v, "198.51.100.0", 24) -> IpKind.DOCUMENTATION to "198.51.100.0/24 (TEST-NET-2)"
        inV4(v, "203.0.113.0", 24) -> IpKind.DOCUMENTATION to "203.0.113.0/24 (TEST-NET-3)"
        inV4(v, "192.0.0.0", 24) -> IpKind.RESERVED to "192.0.0.0/24 (IETF protocol assignments)"
        inV4(v, "192.88.99.0", 24) -> IpKind.RESERVED to "192.88.99.0/24 (former 6to4 relay)"
        inV4(v, "198.18.0.0", 15) -> IpKind.RESERVED to "198.18.0.0/15 (benchmarking)"
        inV4(v, "224.0.0.0", 4) -> IpKind.MULTICAST to "224.0.0.0/4"
        inV4(v, "240.0.0.0", 4) -> IpKind.RESERVED to "240.0.0.0/4 (future use)"
        else -> IpKind.PUBLIC to "Global unicast"
    }

    /** The IPv4 address inside an IPv4-mapped IPv6 address (::ffff:a.b.c.d), else null. */
    fun mappedV4(b: ByteArray): Long? {
        for (i in 0..9) if (b[i].toInt() != 0) return null
        if (b[10].toInt() and 255 != 255 || b[11].toInt() and 255 != 255) return null
        var v = 0L
        for (i in 12..15) v = (v shl 8) or (b[i].toLong() and 255)
        return v
    }

    fun classifyV6(b: ByteArray): Pair<IpKind, String> {
        val g0 = group(b, 0)
        val g1 = group(b, 1)
        val restZero = (0..14).all { b[it].toInt() == 0 }
        mappedV4(b)?.let { v4 -> val (k, r) = classifyV4(v4); return k to "IPv4-mapped ${v4ToString(v4)}: $r" }
        return when {
            restZero && b[15].toInt() == 0 -> IpKind.UNSPECIFIED to "::"
            restZero && b[15].toInt() == 1 -> IpKind.LOOPBACK to "::1"
            g0 and 0xFF00 == 0xFF00 -> IpKind.MULTICAST to "ff00::/8"
            g0 and 0xFFC0 == 0xFE80 -> IpKind.LINK_LOCAL to "fe80::/10"
            g0 and 0xFE00 == 0xFC00 -> IpKind.PRIVATE to "fc00::/7 (unique local, RFC 4193)"
            g0 == 0x2001 && g1 == 0x0DB8 -> IpKind.DOCUMENTATION to "2001:db8::/32"
            g0 and 0xFFF0 == 0x3FF0 -> IpKind.DOCUMENTATION to "3fff::/20 (RFC 9637)"
            g0 == 0x0064 && g1 == 0xFF9B && (2..5).all { group(b, it) == 0 } -> IpKind.RESERVED to "64:ff9b::/96 (NAT64)"
            g0 == 0x2002 -> IpKind.PUBLIC to "2002::/16 (6to4)"
            g0 == 0x2001 && g1 == 0 -> IpKind.RESERVED to "2001::/32 (Teredo)"
            g0 and 0xE000 == 0x2000 -> IpKind.PUBLIC to "2000::/3 (global unicast)"
            else -> IpKind.RESERVED to "Not in an allocated range"
        }
    }

    /** Everything the lookup screen shows for one address, or null when the text is not an IP address. */
    fun describe(input: String): IpReport? {
        parseV4(input)?.let { v ->
            val (kind, range) = classifyV4(v)
            return IpReport(
                4, v4ToString(v), kind, range,
                listOf(
                    "Dotted" to v4ToString(v),
                    "Integer" to v.toString(),
                    "Hex" to v4Hex(v),
                    "Binary" to v4Binary(v),
                    "IPv4-mapped IPv6" to "::ffff:" + ((v shr 16) and 0xFFFF).toString(16) + ":" + (v and 0xFFFF).toString(16),
                    "Reverse DNS name" to reverseV4(v),
                ),
            )
        }
        val b = parseV6(input) ?: return null
        val (kind, range) = classifyV6(b)
        return IpReport(
            6, compressV6(b), kind, range,
            listOf(
                "Compressed" to compressV6(b),
                "Expanded" to expandV6(b),
                "Integer" to java.math.BigInteger(1, b).toString(),
                "Hex" to "0x" + b.joinToString("") { "%02x".format(it.toInt() and 255) },
                "Reverse DNS name" to reverseV6(b),
            ),
        )
    }

    /** The JSON reply of ipinfo.io as display rows; unknown or missing keys are skipped. */
    fun parseIpInfo(json: String): List<Pair<String, String>>? {
        val root = try { JsonTool.parse(json) as? JNode.Obj } catch (e: JsonError) { null } ?: return null
        val labels = listOf(
            "ip" to "Address", "hostname" to "Host name", "org" to "ASN / provider", "city" to "City", "region" to "Region",
            "country" to "Country", "timezone" to "Time zone", "loc" to "Approx. location",
        )
        val rows = labels.mapNotNull { (key, label) -> (root.get(key) as? JNode.Str)?.value?.takeIf { it.isNotBlank() }?.let { label to it.take(200) } }
        return rows.ifEmpty { null }
    }
}

data class MacReport(
    val colon: String, val dash: String, val cisco: String, val bare: String,
    val multicast: Boolean, val local: Boolean, val broadcast: Boolean,
    /** First three bytes, upper case, no separators: the key into the vendor table. */
    val oui: String,
)

object MacTools {
    /** Six bytes from any common notation: 00:1A:2B:3C:4D:5E, 00-1A-2B-3C-4D-5E, 001a.2b3c.4d5e, 001A2B3C4D5E. */
    fun parse(input: String): ByteArray? {
        val s = input.trim()
        if (s.length > 40) return null
        val hex = StringBuilder(12)
        for (c in s) {
            when {
                c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' -> hex.append(c)
                c == ':' || c == '-' || c == '.' || c == ' ' -> Unit
                else -> return null
            }
        }
        if (hex.length != 12) return null
        return ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it.toInt() and 255) }

    fun describe(input: String): MacReport? {
        val b = parse(input) ?: return null
        val bare = hex(b)
        val first = b[0].toInt() and 255
        return MacReport(
            colon = bare.chunked(2).joinToString(":"),
            dash = bare.chunked(2).joinToString("-"),
            cisco = bare.lowercase().chunked(4).joinToString("."),
            bare = bare,
            multicast = first and 1 == 1,
            local = first and 2 == 2,
            broadcast = b.all { it.toInt() and 255 == 255 },
            oui = bare.substring(0, 6),
        )
    }
}

/**
 * Vendor prefixes loaded from the bundled table. Each line is "Vendor<tab>AABBCC AABBCC ..." (a vendor and all
 * of its prefixes), or the classic "AABBCC<tab>Vendor". '#' starts a comment. Lines that fit neither are ignored.
 */
class OuiTable private constructor(private val map: Map<String, String>) {
    val size: Int get() = map.size
    val vendors: Int get() = map.values.toSet().size

    fun vendor(oui: String): String? = map[oui.uppercase()]

    companion object {
        private fun isPrefix(s: String) = s.length == 6 && s.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }

        fun parse(tsv: String): OuiTable {
            val map = HashMap<String, String>()
            for (raw in tsv.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line[0] == '#') continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val left = line.substring(0, tab).trim()
                val right = line.substring(tab + 1).trim()
                if (right.isEmpty()) continue
                if (isPrefix(left)) map[left.uppercase()] = right
                else for (p in right.split(' ')) if (isPrefix(p)) map[p.uppercase()] = left
            }
            return OuiTable(map)
        }
    }
}
