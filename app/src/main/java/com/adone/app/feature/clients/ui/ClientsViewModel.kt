package com.adone.app.feature.clients.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.feature.clients.data.ClientsStore
import com.adone.app.feature.clients.domain.Client
import com.adone.app.feature.clients.domain.ClientErrors
import com.adone.app.feature.clients.domain.ClientRules
import com.adone.app.feature.clients.domain.ClientsData
import com.adone.app.feature.clients.domain.Server
import com.adone.app.feature.clients.domain.ServerErrors
import com.adone.app.feature.clients.domain.Service
import com.adone.app.feature.clients.domain.ServiceErrors
import com.adone.app.feature.clients.domain.Website
import com.adone.app.feature.clients.domain.WebsiteErrors
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** Used by the list and by one client's screen; both look at the same store. */
class ClientsViewModel(private val store: ClientsStore) : ViewModel() {
    /** Null while the file is being read. */
    val data: StateFlow<ClientsData?> = store.state

    /** A message to show once; the screen sets it back to null. */
    var notice by mutableStateOf<String?>(null)

    init {
        // Loads at start, and again whenever the file was erased or restored from outside.
        viewModelScope.launch { store.state.collect { if (it == null) store.load() } }
    }

    private fun change(block: (ClientsData) -> ClientsData) = viewModelScope.launch { if (!store.update(block)) notice = SAVE_FAILED }

    private fun changeClient(clientId: String, block: (Client) -> Client) = change { d ->
        d.copy(clients = d.clients.map { if (it.id == clientId) block(it).copy(updatedAt = System.currentTimeMillis()) else it })
    }

    private fun newId() = UUID.randomUUID().toString()

    private fun <T> put(list: List<T>, item: T, idOf: (T) -> String): List<T> = when {
        list.any { idOf(it) == idOf(item) } -> list.map { if (idOf(it) == idOf(item)) item else it }
        list.size >= ClientRules.MAX_ASSETS -> list
        else -> list + item
    }

    private fun full(count: Int, what: String): Boolean {
        if (count < ClientRules.MAX_ASSETS) return false
        notice = "A client can have at most ${ClientRules.MAX_ASSETS} $what."
        return true
    }

    fun saveClient(existing: Client?, name: String, contact: String, phone: String, email: String, notes: String): ClientErrors {
        val errors = ClientRules.validateClient(name, phone, email)
        if (!errors.ok) return errors
        if (existing == null && (data.value?.clients?.size ?: 0) >= ClientRules.MAX_CLIENTS) { notice = "The client list is full (${ClientRules.MAX_CLIENTS})."; return errors }
        val now = System.currentTimeMillis()
        val id = existing?.id ?: newId()
        change { d ->
            val old = d.clients.firstOrNull { it.id == id }
            val client = (old ?: Client(id = id, name = "", createdAt = now)).copy(
                name = ClientRules.clean(name, ClientRules.MAX_NAME), contact = ClientRules.clean(contact, ClientRules.MAX_SHORT),
                phone = ClientRules.clean(phone, 30), email = ClientRules.clean(email, ClientRules.MAX_SHORT),
                notes = ClientRules.clean(notes, ClientRules.MAX_NOTES, multiline = true), updatedAt = now,
            )
            when {
                old != null -> d.copy(clients = d.clients.map { if (it.id == id) client else it })
                d.clients.size >= ClientRules.MAX_CLIENTS -> d
                else -> d.copy(clients = d.clients + client)
            }
        }
        return errors
    }

    fun deleteClient(id: String) = change { d -> d.copy(clients = d.clients.filter { it.id != id }) }

    fun saveServer(client: Client, existing: Server?, label: String, host: String, provider: String, os: String, panelUrl: String, sshUser: String, sshPort: String, notes: String, vaultTitle: String): ServerErrors {
        val errors = ClientRules.validateServer(label, host, panelUrl, sshUser, sshPort)
        if (!errors.ok) return errors
        if (existing == null && full(client.servers.size, "servers")) return errors
        val server = Server(
            id = existing?.id ?: newId(), label = ClientRules.clean(label, ClientRules.MAX_NAME), host = host.trim(),
            provider = ClientRules.clean(provider, ClientRules.MAX_SHORT), os = ClientRules.clean(os, ClientRules.MAX_SHORT),
            panelUrl = if (panelUrl.isBlank()) "" else ClientRules.safeUrl(panelUrl) ?: "", sshUser = sshUser.trim(), sshPort = ClientRules.parsePort(sshPort) ?: 22,
            notes = ClientRules.clean(notes, ClientRules.MAX_NOTES, multiline = true), vaultTitle = ClientRules.clean(vaultTitle, ClientRules.MAX_SHORT),
        )
        changeClient(client.id) { c -> c.copy(servers = put(c.servers, server) { it.id }) }
        return errors
    }

    fun saveWebsite(client: Client, existing: Website?, domain: String, registrar: String, hosting: String, domainRenewal: Long?, domainCost: String, hostingRenewal: Long?, hostingCost: String, notes: String, vaultTitle: String): WebsiteErrors {
        val errors = ClientRules.validateWebsite(domain, domainCost, hostingCost)
        if (!errors.ok) return errors
        val name = ClientRules.normaliseDomain(domain) ?: return errors.copy(domain = "Enter a valid domain, e.g. example.com")
        if (existing == null && full(client.sites.size, "websites")) return errors
        val site = Website(
            id = existing?.id ?: newId(), domain = name, registrar = ClientRules.clean(registrar, ClientRules.MAX_SHORT), hosting = ClientRules.clean(hosting, ClientRules.MAX_SHORT),
            domainRenewal = ClientRules.day(domainRenewal), domainCostMinor = ClientRules.cost(domainCost),
            hostingRenewal = ClientRules.day(hostingRenewal), hostingCostMinor = ClientRules.cost(hostingCost),
            notes = ClientRules.clean(notes, ClientRules.MAX_NOTES, multiline = true), vaultTitle = ClientRules.clean(vaultTitle, ClientRules.MAX_SHORT),
        )
        changeClient(client.id) { c -> c.copy(sites = put(c.sites, site) { it.id }) }
        return errors
    }

    fun saveService(client: Client, existing: Service?, name: String, provider: String, renewal: Long?, cost: String, cycle: String, notes: String, vaultTitle: String): ServiceErrors {
        val errors = ClientRules.validateService(name, cost)
        if (!errors.ok) return errors
        if (existing == null && full(client.services.size, "services")) return errors
        val service = Service(
            id = existing?.id ?: newId(), name = ClientRules.clean(name, ClientRules.MAX_NAME), provider = ClientRules.clean(provider, ClientRules.MAX_SHORT),
            renewal = ClientRules.day(renewal), costMinor = ClientRules.cost(cost), cycle = cycle.takeIf { it in ClientRules.CYCLES } ?: "",
            notes = ClientRules.clean(notes, ClientRules.MAX_NOTES, multiline = true), vaultTitle = ClientRules.clean(vaultTitle, ClientRules.MAX_SHORT),
        )
        changeClient(client.id) { c -> c.copy(services = put(c.services, service) { it.id }) }
        return errors
    }

    /** Removes the server, website or service with this id from the client. */
    fun deleteAsset(clientId: String, assetId: String) = changeClient(clientId) { c ->
        c.copy(servers = c.servers.filter { it.id != assetId }, sites = c.sites.filter { it.id != assetId }, services = c.services.filter { it.id != assetId })
    }

    companion object {
        const val SAVE_FAILED = "Could not save. Check the free storage on this phone and try again."
    }
}
