package com.adone.app.feature.nettools.domain

import java.math.BigInteger

/** IPv4 addresses as unsigned 32-bit values held in a Long. Strict parsing: no octal, no short forms. */
object Ip4 {
    const val MAX = 0xFFFFFFFFL

    fun parse(s: String): Long? {
        if (s.length !in 7..15) return null
        val parts = s.split('.')
        if (parts.size != 4) return null
        var v = 0L
        for (p in parts) {
            // "010" is refused rather than guessed at: some tools read it as octal 8, others as decimal 10.
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
            val n = p.toInt()
            if (n > 255) return null
            v = (v shl 8) or n.toLong()
        }
        return v
    }

    fun format(v: Long): String = "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"

    fun binary(v: Long): String = (3 downTo 0).joinToString(".") { ((v shr (it * 8)) and 255).toString(2).padStart(8, '0') }

    fun maskOf(prefix: Int): Long = if (prefix <= 0) 0L else (MAX shl (32 - prefix.coerceAtMost(32))) and MAX

    /** The prefix length of a netmask, or null when its one-bits are not contiguous (255.0.255.0). */
    fun prefixOfMask(mask: Long): Int? {
        val inverted = mask.inv() and MAX
        if (inverted and (inverted + 1) != 0L) return null
        return 32 - java.lang.Long.bitCount(inverted)
    }

    fun scope(v: Long): String {
        fun inNet(net: String, prefix: Int) = (v and maskOf(prefix)) == parse(net)
        return when {
            inNet("10.0.0.0", 8) || inNet("172.16.0.0", 12) || inNet("192.168.0.0", 16) -> "Private (RFC 1918)"
            inNet("127.0.0.0", 8) -> "Loopback"
            inNet("169.254.0.0", 16) -> "Link-local (no DHCP answer)"
            inNet("100.64.0.0", 10) -> "Carrier-grade NAT (shared by your ISP)"
            inNet("192.0.2.0", 24) || inNet("198.51.100.0", 24) || inNet("203.0.113.0", 24) -> "Documentation range"
            inNet("224.0.0.0", 4) -> "Multicast"
            inNet("240.0.0.0", 4) -> "Reserved"
            inNet("0.0.0.0", 8) -> "This network"
            else -> "Public"
        }
    }

    fun isPrivate(v: Long): Boolean = scope(v) != "Public"
}

data class Split4(val prefix: Int, val count: Int, val subnets: List<Subnet4>)

/** One IPv4 network: any address inside it plus the prefix length. */
data class Subnet4(val address: Long, val prefix: Int) {
    val mask: Long get() = Ip4.maskOf(prefix)
    val wildcard: Long get() = mask.inv() and Ip4.MAX
    val network: Long get() = address and mask
    val broadcast: Long get() = network or wildcard
    val total: Long get() = 1L shl (32 - prefix)

    /** /31 is a point-to-point link with two usable addresses (RFC 3021); /32 is a single host. */
    val hostCount: Long get() = when (prefix) { 32 -> 1L; 31 -> 2L; else -> total - 2 }
    val firstHost: Long get() = if (prefix >= 31) network else network + 1
    val lastHost: Long get() = if (prefix >= 31) broadcast else broadcast - 1
    val cidr: String get() = Ip4.format(network) + "/" + prefix

    fun contains(ip: Long): Boolean = (ip and mask) == network

    /**
     * Splits into at least [parts] equal subnets (the next power of two). Null when the network is too small.
     * At most [limit] subnets are listed; [Split4.count] says how many there are in all.
     */
    fun split(parts: Int, limit: Int = 256): Split4? {
        if (parts < 2 || parts > 65536) return null
        val bits = 32 - Integer.numberOfLeadingZeros(parts - 1)
        val newPrefix = prefix + bits
        if (newPrefix > 32) return null
        val count = 1 shl bits
        val step = 1L shl (32 - newPrefix)
        return Split4(newPrefix, count, (0 until minOf(count, limit)).map { Subnet4(network + it * step, newPrefix) })
    }
}

/** IPv6 addresses as unsigned 128-bit values. Strict parsing of the textual forms of RFC 4291 (no zone). */
object Ip6 {
    fun parse(text: String): BigInteger? = bytes(text)?.let { BigInteger(1, it) }

    fun bytes(text: String): ByteArray? {
        if (text.length < 2 || text.length > 45) return null
        for (c in text) if (!(c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' || c == ':' || c == '.')) return null
        if (!text.contains(':')) return null
        val gap = text.indexOf("::")
        if (gap >= 0 && text.indexOf("::", gap + 1) >= 0) return null   // also rejects ":::"
        val all = IntArray(8)
        if (gap >= 0) {
            // A dotted IPv4 tail is only allowed at the very end of the address.
            val head = groups(text.substring(0, gap), allowV4 = false) ?: return null
            val tail = groups(text.substring(gap + 2), allowV4 = true) ?: return null
            if (head.size + tail.size > 7) return null
            head.forEachIndexed { i, g -> all[i] = g }
            tail.forEachIndexed { i, g -> all[8 - tail.size + i] = g }
        } else {
            val head = groups(text, allowV4 = true) ?: return null
            if (head.size != 8) return null
            head.forEachIndexed { i, g -> all[i] = g }
        }
        return ByteArray(16) { i -> (if (i % 2 == 0) all[i / 2] shr 8 else all[i / 2] and 0xFF).toByte() }
    }

    private fun groups(part: String, allowV4: Boolean): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val pieces = part.split(':')
        val out = ArrayList<Int>(8)
        for ((i, p) in pieces.withIndex()) {
            if (p.contains('.')) {
                if (!allowV4 || i != pieces.lastIndex) return null
                val v4 = Ip4.parse(p) ?: return null
                out.add(((v4 shr 16) and 0xFFFF).toInt())
                out.add((v4 and 0xFFFF).toInt())
            } else {
                if (p.isEmpty() || p.length > 4) return null
                out.add(p.toInt(16))
            }
            if (out.size > 8) return null
        }
        return out
    }

    private fun groupsOf(value: BigInteger): IntArray {
        val raw = value.toByteArray()   // may carry a sign byte, or be shorter than 16
        val b = ByteArray(16)
        val n = minOf(raw.size, 16)
        System.arraycopy(raw, raw.size - n, b, 16 - n, n)
        return IntArray(8) { ((b[it * 2].toInt() and 0xFF) shl 8) or (b[it * 2 + 1].toInt() and 0xFF) }
    }

    /** Shortest form (RFC 5952): lower case, the longest run of zero groups (two or more) written as "::". */
    fun format(value: BigInteger): String {
        val g = groupsOf(value)
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (g[i] == 0) {
                var j = i
                while (j < 8 && g[j] == 0) j++
                if (j - i > bestLen) { bestStart = i; bestLen = j - i }
                i = j
            } else i++
        }
        if (bestLen < 2) return g.joinToString(":") { it.toString(16) }
        val left = g.take(bestStart).joinToString(":") { it.toString(16) }
        val right = g.drop(bestStart + bestLen).joinToString(":") { it.toString(16) }
        return "$left::$right"
    }

    fun expanded(value: BigInteger): String = groupsOf(value).joinToString(":") { it.toString(16).padStart(4, '0') }

    fun scope(value: BigInteger): String {
        fun inNet(net: String, prefix: Int) = value.shiftRight(128 - prefix) == parse(net)!!.shiftRight(128 - prefix)
        return when {
            value == BigInteger.ZERO -> "Unspecified"
            value == BigInteger.ONE -> "Loopback"
            inNet("fe80::", 10) -> "Link-local (this network segment only)"
            inNet("fc00::", 7) -> "Unique local (private)"
            inNet("ff00::", 8) -> "Multicast"
            inNet("2001:db8::", 32) -> "Documentation range"
            inNet("::ffff:0:0", 96) -> "IPv4-mapped"
            inNet("2000::", 3) -> "Global (public)"
            else -> "Reserved"
        }
    }
}

/** One IPv6 prefix: any address inside it plus the prefix length. */
class Subnet6(val address: BigInteger, val prefix: Int) {
    private val hostBits = 128 - prefix
    val count: BigInteger get() = BigInteger.ONE.shiftLeft(hostBits)
    val network: BigInteger get() = address.shiftRight(hostBits).shiftLeft(hostBits)
    val last: BigInteger get() = network.add(count).subtract(BigInteger.ONE)
    val cidr: String get() = Ip6.format(network) + "/" + prefix

    fun contains(ip: BigInteger): Boolean = ip.shiftRight(hostBits) == address.shiftRight(hostBits)

    /** Exact up to 2^63; beyond that the power of two, which is what anyone reads anyway. */
    fun countText(): String = if (hostBits <= 63) "%,d".format(java.util.Locale.US, count.toLong()) else "2^$hostBits addresses"

    /** How many /64 networks (the size of one LAN) fit in this prefix, as text; "" for prefixes longer than /64. */
    fun lansText(): String = when {
        prefix > 64 -> ""
        64 - prefix <= 62 -> "%,d".format(java.util.Locale.US, 1L shl (64 - prefix))
        else -> "2^${64 - prefix}"
    }
}

object SubnetCalc {
    /** "192.168.1.10/24", "192.168.1.10 255.255.255.0" or "192.168.1.10/255.255.255.0". Null when not understood. */
    fun parse4(text: String): Subnet4? {
        val tokens = text.trim().split('/', ' ', '\t').filter { it.isNotEmpty() }
        if (tokens.size != 2) return null
        val ip = Ip4.parse(tokens[0]) ?: return null
        val second = tokens[1]
        val prefix = if (second.contains('.')) {
            Ip4.prefixOfMask(Ip4.parse(second) ?: return null) ?: return null
        } else {
            if (second.length > 2 || !second.all { it in '0'..'9' }) return null
            second.toInt()
        }
        return if (prefix in 0..32) Subnet4(ip, prefix) else null
    }

    /** "2001:db8:abcd::1/48". Null when not understood. */
    fun parse6(text: String): Subnet6? {
        val t = text.trim()
        val slash = t.indexOf('/')
        if (slash < 0) return null
        val ip = Ip6.parse(t.substring(0, slash).trim()) ?: return null
        val p = t.substring(slash + 1).trim()
        if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
        val prefix = p.toInt()
        return if (prefix in 0..128) Subnet6(ip, prefix) else null
    }

    fun looksLikeV6(text: String): Boolean = text.contains(':')
}
