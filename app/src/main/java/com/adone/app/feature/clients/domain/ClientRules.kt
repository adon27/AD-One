package com.adone.app.feature.clients.domain

import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import java.net.URI

/** Limits, input checks, renewals and search for clients and their assets. Pure: no Android, no clock, no storage. */
object ClientRules {
    const val MAX_CLIENTS = 300
    /** Servers, websites and services are each limited to this many per client. */
    const val MAX_ASSETS = 50
    const val MAX_NAME = 80
    const val MAX_SHORT = 120
    const val MAX_NOTES = 2000
    const val MAX_HOST = 253
    const val MAX_URL = 2000
    const val MIN_DAY = 0L
    const val MAX_DAY = 99_000L
    val CYCLES = listOf("Monthly", "Quarterly", "Yearly", "One-off")

    const val VAULT_HINT = "Never type passwords or keys here. Keep them in the Vault and note the Vault item's title, so you know where to look."

    /** Removes control characters (keeps line breaks when [multiline]) and cuts to [max]. */
    fun clean(value: String, max: Int, multiline: Boolean = false): String =
        value.filter { c -> c >= ' ' && c != '\u007F' || (multiline && c == '\n') }.trim().take(max)

    // ---- Hosts, ports, addresses ----

    fun isIpv4(v: String): Boolean {
        val parts = v.split('.')
        return parts.size == 4 && parts.all { p -> p.length in 1..3 && p.all { it in '0'..'9' } && (p.length == 1 || p[0] != '0') && p.toInt() <= 255 }
    }

    fun isIpv6(v: String): Boolean {
        if (v.length !in 2..45 || v.count { it == ':' } < 2 || v.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.') }) return false
        val gap = v.indexOf("::")
        if (gap >= 0 && v.indexOf("::", gap + 1) >= 0) return false
        fun groups(part: String): List<String> = if (part.isEmpty()) emptyList() else part.split(':')
        val all = if (gap >= 0) groups(v.substring(0, gap)) + groups(v.substring(gap + 2)) else groups(v)
        var count = 0
        for ((i, g) in all.withIndex()) {
            if (g.contains('.')) {
                // An IPv4 tail ("::ffff:192.0.2.1") is allowed only as the last group and counts as two.
                if (i != all.lastIndex || !isIpv4(g)) return false
                count += 2
            } else {
                if (g.length !in 1..4) return false
                count++
            }
        }
        return if (gap >= 0) count < 8 else count == 8
    }

    /** A DNS name: labels of letters, digits and "-", not starting or ending with "-"; not a row of numbers. */
    fun isHostname(v: String): Boolean {
        if (v.isEmpty() || v.length > MAX_HOST) return false
        val labels = v.split('.')
        if (labels.any { l -> l.length !in 1..63 || l.first() == '-' || l.last() == '-' || l.any { !(it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-') } }) return false
        return labels.last().any { it !in '0'..'9' }
    }

    fun isHost(v: String): Boolean = isIpv4(v) || isIpv6(v) || isHostname(v)

    /** Error text for a required host name or IP address, or null. */
    fun hostError(value: String): String? {
        val v = value.trim()
        return when {
            v.isEmpty() -> "Enter a host name or IP address"
            v.contains("://") || v.contains('/') -> "Enter only the host name, without http:// or a path"
            v.contains('@') -> "Enter only the host name; the user goes in the SSH user field"
            !isHost(v) -> "Enter a valid host name or IP address, e.g. web1.example.com or 203.0.113.10"
            else -> null
        }
    }

    /** A port number 1..65535 from text, or null. */
    fun parsePort(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 5 || t.any { it !in '0'..'9' }) return null
        return t.toInt().takeIf { it in 1..65535 }
    }

    fun portError(text: String): String? = if (parsePort(text) == null) "Enter a port between 1 and 65535" else null

    private val sshUser = Regex("""[A-Za-z_][A-Za-z0-9._-]{0,31}""")

    fun sshUserError(value: String): String? =
        if (value.isBlank() || sshUser.matches(value.trim())) null else "Use letters, digits, dot, dash or underscore (at most 32)"

    /**
     * The address as it may be handed to a browser, or null. Only http and https, a real host, no spaces,
     * and no "user:password@" part (a password must never be stored here).
     */
    fun safeUrl(text: String): String? {
        val v = text.trim()
        if (v.length !in 8..MAX_URL || v.any { it <= ' ' || it == '\u007F' }) return null
        val scheme = when {
            v.startsWith("https://", ignoreCase = true) -> "https://"
            v.startsWith("http://", ignoreCase = true) -> "http://"
            else -> return null
        }
        val normal = scheme + v.substring(scheme.length)
        val uri = try { URI(normal) } catch (e: Exception) { return null }
        val authority = uri.rawAuthority ?: return null
        if (authority.contains('@') || uri.userInfo != null) return null
        val host = uri.host ?: return null
        if (!isHost(host.removePrefix("[").removeSuffix("]"))) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        return normal
    }

    fun urlError(text: String): String? = when {
        text.isBlank() -> null
        text.contains('@') && safeUrl(text) == null -> "Enter the address without a user name or password"
        safeUrl(text) == null -> "Enter a web address that starts with https:// or http://"
        else -> null
    }

    /** "https://www.Example.com/shop" becomes "www.example.com"; null when no domain name is in it. */
    fun normaliseDomain(text: String): String? {
        var v = text.trim().lowercase()
        if (v.length > MAX_URL) return null
        v = v.substringAfter("://", v).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').trimEnd('.')
        if (v.count { it == ':' } == 1) v = v.substringBefore(':')
        return v.takeIf { isHostname(it) && it.contains('.') }
    }

    /** "ssh -p 2222 deploy@web1.example.com"; null when the saved values are not safe to paste into a terminal. */
    fun sshCommand(s: Server): String? {
        val host = s.host.trim()
        if (!isHost(host) || sshUserError(s.sshUser) != null) return null
        val port = if (s.sshPort in 1..65535) s.sshPort else 22
        return "ssh " + (if (port == 22) "" else "-p $port ") + (if (s.sshUser.isBlank()) "" else s.sshUser.trim() + "@") + host
    }

    // ---- Forms ----

    fun validateClient(name: String, phone: String, email: String) = ClientErrors(
        name = Validate.name(name, "Client name", MAX_NAME),
        phone = Validate.phone(phone, required = false),
        email = Validate.email(email) ?: Validate.maxLength(email.trim(), MAX_SHORT, "Email"),
    )

    fun validateServer(label: String, host: String, panelUrl: String, user: String, port: String) = ServerErrors(
        label = Validate.name(label, "Label", MAX_NAME),
        host = hostError(host),
        panelUrl = urlError(panelUrl),
        sshUser = sshUserError(user),
        sshPort = portError(port),
    )

    fun validateWebsite(domain: String, domainCost: String, hostingCost: String) = WebsiteErrors(
        domain = if (domain.isBlank()) "Enter the domain name" else if (normaliseDomain(domain) == null) "Enter a valid domain, e.g. example.com" else null,
        domainCost = Validate.optionalAmount(domainCost),
        hostingCost = Validate.optionalAmount(hostingCost),
    )

    fun validateService(name: String, cost: String) = ServiceErrors(name = Validate.name(name, "Service name", MAX_NAME), cost = Validate.optionalAmount(cost))

    fun cost(text: String): Long = if (text.isBlank()) 0 else (Money.parse(text) ?: 0)

    fun day(value: Long?): Long? = value?.takeIf { it in MIN_DAY..MAX_DAY }

    // ---- Renewals ----

    /** Every renewal date of every client, soonest first. */
    fun renewals(clients: List<Client>): List<Renewal> {
        val out = ArrayList<Renewal>()
        for (c in clients) {
            for (w in c.sites) {
                day(w.domainRenewal)?.let { out.add(Renewal(w.id + ":domain", c.id, c.name, w.domain + " domain", "Domain", it, w.domainCostMinor.takeIf { m -> m > 0 })) }
                day(w.hostingRenewal)?.let { out.add(Renewal(w.id + ":hosting", c.id, c.name, w.domain + " hosting", "Hosting", it, w.hostingCostMinor.takeIf { m -> m > 0 })) }
            }
            for (s in c.services) {
                day(s.renewal)?.let { out.add(Renewal(s.id + ":service", c.id, c.name, s.name, "Service", it, s.costMinor.takeIf { m -> m > 0 })) }
            }
        }
        return out.sortedWith(compareBy<Renewal> { it.day }.thenBy { it.title.lowercase() })
    }

    /** Renewals with [fromDay] <= day <= [toDay]. */
    fun renewalsBetween(clients: List<Client>, fromDay: Long, toDay: Long): List<Renewal> = renewals(clients).filter { it.day in fromDay..toDay }

    /**
     * Renewals whose day starts in [fromMillis, toMillis), the way the hub asks for them (overdue ones are
     * asked for with fromMillis = 0). [startOfDay] turns an epoch day into the millis of its local midnight.
     */
    fun due(clients: List<Client>, fromMillis: Long, toMillis: Long, startOfDay: (Long) -> Long): List<Pair<Renewal, Long>> =
        renewals(clients).map { it to startOfDay(it.day) }.filter { it.second >= fromMillis && it.second < toMillis }

    /** What to show on a client's row: the next renewal from [today] on, or else the most recent one that has passed. */
    fun nextRenewal(client: Client, today: Long): Renewal? {
        val all = renewals(listOf(client))
        return all.firstOrNull { it.day >= today } ?: all.lastOrNull()
    }

    /** True when something of this client is overdue or renews within [days] days. */
    fun renewsSoon(client: Client, today: Long, days: Int = 30): Boolean = renewals(listOf(client)).any { it.day <= today + days }

    // ---- Search ----

    private fun has(q: String, vararg fields: String) = fields.any { it.lowercase().contains(q) }

    /** True when [query] (already trimmed) is empty or appears in the client or any of its assets. Case does not matter. */
    fun matches(c: Client, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return has(q, c.name, c.contact, c.phone, c.email, c.notes) ||
            c.servers.any { has(q, it.label, it.host, it.provider, it.os, it.notes) } ||
            c.sites.any { has(q, it.domain, it.registrar, it.hosting, it.notes) } ||
            c.services.any { has(q, it.name, it.provider, it.notes) }
    }

    /** Results for app-wide search: the client itself and each asset that matches, newest client first. */
    fun search(clients: List<Client>, query: String, limit: Int): List<ClientHit> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val out = ArrayList<ClientHit>()
        for (c in clients.sortedByDescending { it.updatedAt }) {
            if (has(q, c.name, c.contact, c.phone, c.email, c.notes)) out.add(ClientHit(c.id, c.id, c.name, "Client" + (if (c.contact.isBlank()) "" else " · " + c.contact), c.updatedAt))
            for (s in c.servers) if (has(q, s.label, s.host, s.provider, s.os, s.notes)) out.add(ClientHit(s.id, c.id, s.label, "Server · " + s.host + " · " + c.name, c.updatedAt))
            for (w in c.sites) if (has(q, w.domain, w.registrar, w.hosting, w.notes)) out.add(ClientHit(w.id, c.id, w.domain, "Website · " + c.name, c.updatedAt))
            for (s in c.services) if (has(q, s.name, s.provider, s.notes)) out.add(ClientHit(s.id, c.id, s.name, "Service · " + c.name, c.updatedAt))
            if (out.size >= limit) break
        }
        return out.take(limit)
    }

    /** Client names, A to Z, for other parts of the app (for example work log suggestions). */
    fun names(clients: List<Client>): List<String> = clients.map { it.name }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
}
