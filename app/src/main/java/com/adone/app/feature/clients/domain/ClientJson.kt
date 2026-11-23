package com.adone.app.feature.clients.domain

import com.adone.app.core.util.JsonGuard
import com.adone.app.core.util.Money
import org.json.JSONArray
import org.json.JSONObject

/**
 * The clients file as JSON text. Reading never throws: text that is not a JSON object gives null (the store
 * then moves the file aside), and every value that is read is brought back into its allowed range. A panel
 * address that is not a plain http/https address is dropped on reading, so a hand-edited file cannot make
 * the app open anything else.
 */
object ClientJson {
    const val VERSION = 1

    fun toText(data: ClientsData): String {
        val clients = JSONArray()
        data.clients.take(ClientRules.MAX_CLIENTS).forEach { c ->
            val servers = JSONArray()
            c.servers.take(ClientRules.MAX_ASSETS).forEach { s ->
                servers.put(
                    JSONObject().put("id", s.id).put("label", s.label).put("host", s.host).put("provider", s.provider).put("os", s.os)
                        .put("panelUrl", s.panelUrl).put("sshUser", s.sshUser).put("sshPort", s.sshPort).put("notes", s.notes).put("vaultTitle", s.vaultTitle),
                )
            }
            val sites = JSONArray()
            c.sites.take(ClientRules.MAX_ASSETS).forEach { w ->
                val o = JSONObject().put("id", w.id).put("domain", w.domain).put("registrar", w.registrar).put("hosting", w.hosting)
                    .put("domainCost", w.domainCostMinor).put("hostingCost", w.hostingCostMinor).put("notes", w.notes).put("vaultTitle", w.vaultTitle)
                w.domainRenewal?.let { o.put("domainRenewal", it) }
                w.hostingRenewal?.let { o.put("hostingRenewal", it) }
                sites.put(o)
            }
            val services = JSONArray()
            c.services.take(ClientRules.MAX_ASSETS).forEach { s ->
                val o = JSONObject().put("id", s.id).put("name", s.name).put("provider", s.provider).put("cost", s.costMinor).put("cycle", s.cycle)
                    .put("notes", s.notes).put("vaultTitle", s.vaultTitle)
                s.renewal?.let { o.put("renewal", it) }
                services.put(o)
            }
            clients.put(
                JSONObject().put("id", c.id).put("name", c.name).put("contact", c.contact).put("phone", c.phone).put("email", c.email).put("notes", c.notes)
                    .put("servers", servers).put("sites", sites).put("services", services).put("createdAt", c.createdAt).put("updatedAt", c.updatedAt),
            )
        }
        return JSONObject().put("v", VERSION).put("clients", clients).toString()
    }

    /** Empty text is an empty list; null means the text is damaged. */
    fun fromText(text: String): ClientsData? {
        if (text.isBlank()) return ClientsData()
        val root = parse(text) ?: return null
        return try {
            ClientsData(list<Client>(root.optJSONArray("clients"), ClientRules.MAX_CLIENTS, { it.id }) { client(it) })
        } catch (e: Exception) {
            null
        }
    }

    private fun parse(text: String): JSONObject? = try {
        if (JsonGuard.tooDeep(text, 20)) null else JSONObject(text)
    } catch (e: Exception) { null } catch (e: StackOverflowError) { null } catch (e: OutOfMemoryError) { null }

    /** Up to [max] items with distinct ids; anything that is not a usable object is skipped. */
    private fun <T> list(a: JSONArray?, max: Int, idOf: (T) -> String, read: (JSONObject) -> T?): List<T> {
        if (a == null) return emptyList()
        val out = ArrayList<T>()
        val ids = HashSet<String>()
        for (i in 0 until a.length()) {
            if (out.size >= max) break
            val item = a.optJSONObject(i)?.let(read) ?: continue
            if (ids.add(idOf(item))) out.add(item)
        }
        return out
    }

    private fun str(o: JSONObject, key: String, max: Int, multiline: Boolean = false): String =
        if (o.isNull(key)) "" else ClientRules.clean(o.optString(key, ""), max, multiline)

    private fun id(o: JSONObject): String = (if (o.isNull("id")) "" else o.optString("id", "")).filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(64)

    private fun day(o: JSONObject, key: String): Long? = if (!o.has(key) || o.isNull(key)) null else ClientRules.day(o.optLong(key, -1))

    private fun money(o: JSONObject, key: String): Long = o.optLong(key, 0).coerceIn(0, Money.MAX_MINOR)

    private fun client(o: JSONObject): Client? {
        val id = id(o)
        val name = str(o, "name", ClientRules.MAX_NAME)
        if (id.isEmpty() || name.isEmpty()) return null
        return Client(
            id = id, name = name, contact = str(o, "contact", ClientRules.MAX_SHORT), phone = str(o, "phone", 30), email = str(o, "email", ClientRules.MAX_SHORT),
            notes = str(o, "notes", ClientRules.MAX_NOTES, true),
            servers = list<Server>(o.optJSONArray("servers"), ClientRules.MAX_ASSETS, { it.id }) { server(it) },
            sites = list<Website>(o.optJSONArray("sites"), ClientRules.MAX_ASSETS, { it.id }) { site(it) },
            services = list<Service>(o.optJSONArray("services"), ClientRules.MAX_ASSETS, { it.id }) { service(it) },
            createdAt = o.optLong("createdAt", 0).coerceAtLeast(0), updatedAt = o.optLong("updatedAt", 0).coerceAtLeast(0),
        )
    }

    private fun server(o: JSONObject): Server? {
        val id = id(o)
        val host = str(o, "host", ClientRules.MAX_HOST)
        if (id.isEmpty() || !ClientRules.isHost(host)) return null
        val user = str(o, "sshUser", 32)
        return Server(
            id = id, label = str(o, "label", ClientRules.MAX_NAME).ifEmpty { host }, host = host, provider = str(o, "provider", ClientRules.MAX_SHORT),
            os = str(o, "os", ClientRules.MAX_SHORT), panelUrl = ClientRules.safeUrl(str(o, "panelUrl", ClientRules.MAX_URL)) ?: "",
            sshUser = if (ClientRules.sshUserError(user) == null) user else "", sshPort = o.optInt("sshPort", 22).let { if (it in 1..65535) it else 22 },
            notes = str(o, "notes", ClientRules.MAX_NOTES, true), vaultTitle = str(o, "vaultTitle", ClientRules.MAX_SHORT),
        )
    }

    private fun site(o: JSONObject): Website? {
        val id = id(o)
        val domain = ClientRules.normaliseDomain(str(o, "domain", ClientRules.MAX_HOST)) ?: return null
        if (id.isEmpty()) return null
        return Website(
            id = id, domain = domain, registrar = str(o, "registrar", ClientRules.MAX_SHORT), hosting = str(o, "hosting", ClientRules.MAX_SHORT),
            domainRenewal = day(o, "domainRenewal"), domainCostMinor = money(o, "domainCost"), hostingRenewal = day(o, "hostingRenewal"), hostingCostMinor = money(o, "hostingCost"),
            notes = str(o, "notes", ClientRules.MAX_NOTES, true), vaultTitle = str(o, "vaultTitle", ClientRules.MAX_SHORT),
        )
    }

    private fun service(o: JSONObject): Service? {
        val id = id(o)
        val name = str(o, "name", ClientRules.MAX_NAME)
        if (id.isEmpty() || name.isEmpty()) return null
        return Service(
            id = id, name = name, provider = str(o, "provider", ClientRules.MAX_SHORT), renewal = day(o, "renewal"), costMinor = money(o, "cost"),
            cycle = str(o, "cycle", 20).let { c -> ClientRules.CYCLES.firstOrNull { it.equals(c, ignoreCase = true) } ?: "" },
            notes = str(o, "notes", ClientRules.MAX_NOTES, true), vaultTitle = str(o, "vaultTitle", ClientRules.MAX_SHORT),
        )
    }
}
