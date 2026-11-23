package com.adone.app.feature.clients

import com.adone.app.feature.clients.data.ClientsStore
import com.adone.app.feature.clients.domain.Client
import com.adone.app.feature.clients.domain.ClientJson
import com.adone.app.feature.clients.domain.ClientRules
import com.adone.app.feature.clients.domain.ClientsData
import com.adone.app.feature.clients.domain.Server
import com.adone.app.feature.clients.domain.Service
import com.adone.app.feature.clients.domain.Website
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ClientRulesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val acme = Client(
        id = "c1", name = "Acme", contact = "Asha", phone = "+91 98765 43210", email = "asha@acme.example", notes = "Prefers email",
        servers = listOf(Server("s1", "Web 1", "web1.acme.example", "HostCo", "Debian 12", "https://panel.acme.example:8443/login", "deploy", 2222, "nginx", "Acme web1 root")),
        sites = listOf(Website("w1", "acme.example", "RegCo", "HostCo", 20_010, 99_900, 20_040, 500_000, "main site", "Acme registrar")),
        services = listOf(Service("v1", "Backup plan", "SafeCo", 20_005, 120_000, "Yearly", "", ""), Service("v2", "Old licence", "", null, 0, "", "", "")),
        createdAt = 10, updatedAt = 20,
    )
    private val beta = Client(id = "c2", name = "Beta", sites = listOf(Website("w2", "beta.example", domainRenewal = 19_990)), updatedAt = 30)

    // ---- Hosts ----

    @Test fun ipv4_addresses() {
        for (ok in listOf("0.0.0.0", "203.0.113.10", "255.255.255.255", "10.0.0.1")) assertTrue(ok, ClientRules.isIpv4(ok))
        for (bad in listOf("", "256.1.1.1", "1.2.3", "1.2.3.4.5", "01.2.3.4", "1.2.3.-4", "a.b.c.d", "1..2.3", "1.2.3.4 ", "1234.1.1.1")) assertFalse(bad, ClientRules.isIpv4(bad))
    }

    @Test fun ipv6_addresses() {
        for (ok in listOf("::1", "::", "2001:db8::1", "fe80::1ff:fe23:4567:890a", "2001:0db8:85a3:0000:0000:8a2e:0370:7334", "::ffff:192.0.2.1", "2001:DB8::")) assertTrue(ok, ClientRules.isIpv6(ok))
        for (bad in listOf("", ":", ":::", "1::2::3", "2001:db8", "12345::1", "g::1", "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7", ":1:2:3:4:5:6:7", "::1.2.3", "1.2.3.4::1", "[::1]")) assertFalse(bad, ClientRules.isIpv6(bad))
    }

    @Test fun host_names() {
        for (ok in listOf("localhost", "web1.example.com", "a-b.example.co.in", "xn--bcher-kva.example", "EXAMPLE.com", "srv01")) assertTrue(ok, ClientRules.isHostname(ok))
        for (bad in listOf("", "-a.example.com", "a-.example.com", "a..b", ".example.com", "exa_mple.com", "exa mple.com", "example.com/", "999.1.1.1", "1.2.3", "a".repeat(64) + ".com", ("a".repeat(60) + ".").repeat(5) + "com", "höst.example", "host;rm")) {
            assertFalse(bad, ClientRules.isHostname(bad))
        }
        assertTrue(ClientRules.isHost("203.0.113.10"))
        assertTrue(ClientRules.isHost("2001:db8::1"))
        assertTrue(ClientRules.isHost("web1.example.com"))
        assertFalse(ClientRules.isHost("999.1.1.1"))
    }

    @Test fun host_field_errors_explain_the_mistake() {
        assertNull(ClientRules.hostError(" web1.example.com "))
        assertNull(ClientRules.hostError("203.0.113.10"))
        assertNotNull(ClientRules.hostError(""))
        assertTrue(ClientRules.hostError("https://example.com")!!.contains("without http"))
        assertTrue(ClientRules.hostError("example.com/admin")!!.contains("without http"))
        assertTrue(ClientRules.hostError("root@example.com")!!.contains("SSH user"))
        assertNotNull(ClientRules.hostError("exa mple.com"))
        assertNotNull(ClientRules.hostError("example.com; rm -rf x"))
    }

    // ---- Ports and SSH ----

    @Test fun ports() {
        assertEquals(22, ClientRules.parsePort("22"))
        assertEquals(1, ClientRules.parsePort(" 1 "))
        assertEquals(65535, ClientRules.parsePort("65535"))
        for (bad in listOf("", "0", "65536", "-1", "22a", "2 2", "999999", "1.5", "٢٢")) assertNull(bad, ClientRules.parsePort(bad))
        assertNull(ClientRules.portError("443"))
        assertNotNull(ClientRules.portError("70000"))
    }

    @Test fun ssh_user_and_command() {
        assertNull(ClientRules.sshUserError(""))
        assertNull(ClientRules.sshUserError("deploy"))
        assertNull(ClientRules.sshUserError("www-data"))
        assertNull(ClientRules.sshUserError("_svc.user1"))
        for (bad in listOf("root user", "a;b", "-oProxyCommand=x", "user@host", "1abc", "x".repeat(33), "\$(id)")) assertNotNull(bad, ClientRules.sshUserError(bad))

        assertEquals("ssh -p 2222 deploy@web1.acme.example", ClientRules.sshCommand(acme.servers[0]))
        assertEquals("ssh web1.example.com", ClientRules.sshCommand(Server("s", "x", "web1.example.com")))
        assertEquals("ssh root@203.0.113.10", ClientRules.sshCommand(Server("s", "x", "203.0.113.10", sshUser = "root", sshPort = 0)))
        assertNull(ClientRules.sshCommand(Server("s", "x", "host; rm -rf x")))
        assertNull(ClientRules.sshCommand(Server("s", "x", "example.com", sshUser = "-oProxyCommand=x")))
    }

    // ---- Addresses ----

    @Test fun only_plain_http_and_https_addresses_may_be_opened() {
        assertEquals("https://panel.example.com:8443/login?x=1", ClientRules.safeUrl(" https://panel.example.com:8443/login?x=1 "))
        assertEquals("http://203.0.113.10/", ClientRules.safeUrl("http://203.0.113.10/"))
        assertEquals("https://Example.com/A", ClientRules.safeUrl("HTTPS://Example.com/A"))
        assertEquals("http://[2001:db8::1]:8080/", ClientRules.safeUrl("http://[2001:db8::1]:8080/"))
        for (bad in listOf(
            "", "example.com", "ftp://example.com", "javascript:alert(1)", "file:///etc/passwd", "content://x/y", "intent://x#Intent;end", "tel:123", "data:text/html,x",
            "https://", "https:///path", "https://exa mple.com", "https://example.com/a b", "https://user:pw@example.com/", "https://user@example.com/", "http://exa_mple.com",
            "https://example.com:99999/", "https://example.com\n.evil.example", "https://999.1.1.1/", "ssh://example.com", "https://" + "a".repeat(3000) + ".com",
        )) assertNull(bad.take(40), ClientRules.safeUrl(bad))
        assertNull(ClientRules.urlError(""))
        assertNull(ClientRules.urlError("https://panel.example.com"))
        assertTrue(ClientRules.urlError("https://admin:secret@example.com")!!.contains("password"))
        assertTrue(ClientRules.urlError("panel.example.com")!!.contains("https://"))
    }

    @Test fun domains_are_normalised() {
        assertEquals("example.com", ClientRules.normaliseDomain("example.com"))
        assertEquals("www.example.com", ClientRules.normaliseDomain(" https://WWW.Example.com/shop?x=1#top "))
        assertEquals("example.com", ClientRules.normaliseDomain("http://example.com:8080/"))
        assertEquals("example.com", ClientRules.normaliseDomain("example.com."))
        assertEquals("example.com", ClientRules.normaliseDomain("user@example.com"))
        for (bad in listOf("", "localhost", "exa mple.com", "203.0.113.10", "exa_mple.com", "http://", "-a.com", "a".repeat(3000) + ".com")) assertNull(bad.take(30), ClientRules.normaliseDomain(bad))
    }

    // ---- Forms ----

    @Test fun form_validation() {
        assertTrue(ClientRules.validateClient("Acme", "", "").ok)
        assertTrue(ClientRules.validateClient("Acme", "+91 98765 43210", "a@b.example").ok)
        val c = ClientRules.validateClient(" ", "abc", "not-an-email")
        assertNotNull(c.name); assertNotNull(c.phone); assertNotNull(c.email); assertFalse(c.ok)
        assertNotNull(ClientRules.validateClient("x".repeat(81), "", "").name)

        assertTrue(ClientRules.validateServer("Web", "web1.example.com", "", "", "22").ok)
        assertTrue(ClientRules.validateServer("Web", "203.0.113.10", "https://p.example.com", "deploy", "2222").ok)
        val s = ClientRules.validateServer("", "http://x", "ftp://x", "a b", "0")
        assertNotNull(s.label); assertNotNull(s.host); assertNotNull(s.panelUrl); assertNotNull(s.sshUser); assertNotNull(s.sshPort); assertFalse(s.ok)

        assertTrue(ClientRules.validateWebsite("example.com", "", "").ok)
        assertTrue(ClientRules.validateWebsite("https://example.com/", "999", "4,500.00").ok)
        val w = ClientRules.validateWebsite("nope", "abc", "1.234")
        assertNotNull(w.domain); assertNotNull(w.domainCost); assertNotNull(w.hostingCost)
        assertNotNull(ClientRules.validateWebsite("", "", "").domain)

        assertTrue(ClientRules.validateService("Backup", "").ok)
        assertFalse(ClientRules.validateService("", "x").ok)
        assertEquals(0L, ClientRules.cost(""))
        assertEquals(125_050L, ClientRules.cost("1,250.50"))
        assertEquals(0L, ClientRules.cost("junk"))
        assertNull(ClientRules.day(null)); assertNull(ClientRules.day(-1)); assertNull(ClientRules.day(ClientRules.MAX_DAY + 1))
        assertEquals(20_000L, ClientRules.day(20_000))
    }

    // ---- Renewals ----

    @Test fun renewals_are_collected_soonest_first_with_cost_where_known() {
        val all = ClientRules.renewals(listOf(acme, beta))
        assertEquals(listOf("w2:domain", "v1:service", "w1:domain", "w1:hosting"), all.map { it.id })
        assertEquals(listOf(19_990L, 20_005L, 20_010L, 20_040L), all.map { it.day })
        assertEquals(listOf(null, 120_000L, 99_900L, 500_000L), all.map { it.costMinor })
        assertEquals("beta.example domain", all[0].title)
        assertEquals("Beta", all[0].clientName)
        assertEquals("Backup plan", all[1].title)
        assertEquals(listOf("Domain", "Service", "Domain", "Hosting"), all.map { it.what })
        assertTrue(ClientRules.renewals(emptyList()).isEmpty())
    }

    @Test fun renewals_in_a_range_of_days() {
        assertEquals(listOf("v1:service", "w1:domain"), ClientRules.renewalsBetween(listOf(acme, beta), 20_000, 20_010).map { it.id })
        assertTrue(ClientRules.renewalsBetween(listOf(acme, beta), 20_011, 20_039).isEmpty())
        assertTrue(ClientRules.renewalsBetween(listOf(acme, beta), 30, 20).isEmpty())
    }

    @Test fun renewals_for_the_hub_use_the_start_of_the_day_and_a_half_open_range() {
        val dayMs = 86_400_000L
        val start: (Long) -> Long = { it * dayMs - 5 * 3_600_000L }   // a zone five hours ahead of UTC
        val from = start(20_005)
        val picked = ClientRules.due(listOf(acme, beta), from, start(20_010), start)
        assertEquals(listOf("v1:service"), picked.map { it.first.id })   // 20010 itself is outside [from, to)
        assertEquals(from, picked[0].second)
        // Overdue items are asked for from 0.
        assertEquals(listOf("w2:domain", "v1:service"), ClientRules.due(listOf(acme, beta), 0, start(20_005) + 1, start).map { it.first.id })
        assertTrue(ClientRules.due(listOf(acme, beta), start(20_041), Long.MAX_VALUE, start).isEmpty())
        assertEquals(4, ClientRules.due(listOf(acme, beta), 0, Long.MAX_VALUE, start).size)
    }

    @Test fun next_renewal_and_renewing_soon() {
        assertEquals("v1:service", ClientRules.nextRenewal(acme, 20_000)!!.id)
        assertEquals("w1:hosting", ClientRules.nextRenewal(acme, 20_011)!!.id)
        assertEquals("w1:hosting", ClientRules.nextRenewal(acme, 30_000)!!.id)   // all passed: the latest one
        assertNull(ClientRules.nextRenewal(Client("x", "None"), 20_000))
        assertTrue(ClientRules.renewsSoon(acme, 19_980))
        assertFalse(ClientRules.renewsSoon(acme, 19_900))
        assertTrue(ClientRules.renewsSoon(beta, 25_000))   // overdue counts
        assertFalse(ClientRules.renewsSoon(Client("x", "None"), 20_000))
    }

    // ---- Search ----

    @Test fun search_and_filter() {
        assertTrue(ClientRules.matches(acme, ""))
        assertTrue(ClientRules.matches(acme, " ACME "))
        assertTrue(ClientRules.matches(acme, "web1"))
        assertTrue(ClientRules.matches(acme, "debian"))
        assertTrue(ClientRules.matches(acme, "regco"))
        assertTrue(ClientRules.matches(acme, "backup"))
        assertFalse(ClientRules.matches(acme, "beta"))
        // The Vault item title is a pointer to a secret; it is not searched.
        assertFalse(ClientRules.matches(acme, "root"))

        val hits = ClientRules.search(listOf(acme, beta), "example", 10)
        assertEquals(listOf("w2", "c1", "s1", "w1"), hits.map { it.id })
        assertEquals(listOf("c2", "c1", "c1", "c1"), hits.map { it.clientId })
        assertEquals("Server · web1.acme.example · Acme", hits[2].detail)
        assertEquals(1, ClientRules.search(listOf(acme, beta), "example", 1).size)
        assertTrue(ClientRules.search(listOf(acme, beta), " ", 10).isEmpty())
        assertEquals(listOf("Acme", "Beta"), ClientRules.names(listOf(beta, acme, acme.copy(id = "c3", name = "ACME"), Client("c4", " "))))
    }

    // ---- JSON and store ----

    @Test fun data_survives_encode_and_decode() {
        val data = ClientsData(listOf(acme, beta))
        assertEquals(data, ClientJson.fromText(ClientJson.toText(data)))
        assertEquals(ClientsData(), ClientJson.fromText(""))
        assertEquals(ClientsData(), ClientJson.fromText("{}"))
    }

    @Test fun damaged_text_is_reported_not_thrown() {
        for (bad in listOf("{", "[]", "nope", "{\"clients\":[" + "[".repeat(3000), "\u0000")) assertNull(ClientJson.fromText(bad))
    }

    @Test fun hostile_values_are_dropped_or_brought_into_range() {
        val text = """
            {"clients":[
              {"id":"c1","name":"Ok","phone":12345,"notes":"line1\nline2","servers":[
                 {"id":"s1","label":"","host":"web1.example.com","panelUrl":"javascript:alert(1)","sshUser":"a;b","sshPort":70000},
                 {"id":"s2","label":"Bad","host":"host; rm -rf x"},
                 {"id":"s1","label":"Dup","host":"dup.example.com"},
                 {"id":"s3","label":"Creds","host":"ok.example.com","panelUrl":"https://admin:pw@ok.example.com/"}
               ],"sites":[
                 {"id":"w1","domain":"HTTPS://Example.com/x","domainRenewal":"soon","hostingRenewal":999999999,"domainCost":-7,"hostingCost":1e40},
                 {"id":"w2","domain":"not a domain"}
               ],"services":[
                 {"id":"v1","name":"S","renewal":20000,"cycle":"yearly"},
                 {"id":"v2","name":"","renewal":1},
                 {"id":"v3","name":"T","cycle":"every full moon","renewal":null}
               ]},
              {"id":"c1","name":"Duplicate id"},
              {"id":"c9","name":""},
              {"id":"","name":"No id"},
              7, "x", null
            ]}
        """.trimIndent()
        val data = ClientJson.fromText(text)
        assertNotNull(data)
        val c = data!!.clients.single()
        assertEquals("12345", c.phone)
        assertEquals("line1\nline2", c.notes)
        assertEquals(listOf("s1", "s3"), c.servers.map { it.id })
        val s = c.servers[0]
        assertEquals("web1.example.com", s.label)   // an empty label falls back to the host
        assertEquals("", s.panelUrl)
        assertEquals("", s.sshUser)
        assertEquals(22, s.sshPort)
        assertEquals("", c.servers[1].panelUrl)     // an address with a password in it is dropped
        val w = c.sites.single()
        assertEquals("example.com", w.domain)
        assertNull(w.domainRenewal); assertNull(w.hostingRenewal)
        assertEquals(0L, w.domainCostMinor)
        assertTrue(w.hostingCostMinor in 0..com.adone.app.core.util.Money.MAX_MINOR)
        assertEquals(listOf("v1", "v3"), c.services.map { it.id })
        assertEquals("Yearly", c.services[0].cycle)
        assertEquals(20_000L, c.services[0].renewal)
        assertEquals("", c.services[1].cycle)
        assertNull(c.services[1].renewal)
    }

    @Test fun list_sizes_are_bounded() {
        val big = ClientsData(List(ClientRules.MAX_CLIENTS + 20) { i -> Client("c$i", "Client $i", servers = if (i == 0) List(ClientRules.MAX_ASSETS + 9) { Server("s$it", "S$it", "h$it.example.com") } else emptyList()) })
        val back = ClientJson.fromText(ClientJson.toText(big))!!
        assertEquals(ClientRules.MAX_CLIENTS, back.clients.size)
        assertEquals(ClientRules.MAX_ASSETS, back.clients[0].servers.size)
    }

    @Test fun store_saves_reads_back_and_survives_a_damaged_file() = runBlocking {
        val dir = File(tmp.root, "clients")
        val store = ClientsStore(dir)
        assertEquals(ClientsData(), store.load())
        assertTrue(store.update { it.copy(clients = listOf(acme)) })
        assertTrue(store.update { it.copy(clients = it.clients + beta) })
        assertEquals(listOf(acme, beta), ClientsStore(dir).load().clients)
        assertEquals(listOf("Acme", "Beta"), ClientsStore(dir).clientNames())

        File(dir, "clients.json").writeText("not json at all")
        val fresh = ClientsStore(dir)
        assertEquals(ClientsData(), fresh.load())
        assertEquals("not json at all", File(dir, "clients.json.damaged").readText())
        assertTrue(fresh.update { it.copy(clients = listOf(beta)) })
        assertEquals(listOf(beta), ClientsStore(dir).load().clients)
    }
}
