package com.adone.app.feature.clients.domain

/**
 * A client and what is looked after for them. Nothing here is a secret: passwords and keys belong in the
 * Vault, and each asset only carries the title of the Vault item where they are kept ([vaultTitle]).
 * Dates are epoch days (null = not set); money is in minor units (0 = not set).
 */
data class Client(
    val id: String,
    val name: String,
    val contact: String = "",
    val phone: String = "",
    val email: String = "",
    val notes: String = "",
    val servers: List<Server> = emptyList(),
    val sites: List<Website> = emptyList(),
    val services: List<Service> = emptyList(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class Server(
    val id: String,
    val label: String,
    /** Host name or IP address. */
    val host: String,
    val provider: String = "",
    val os: String = "",
    /** http or https address of the control panel, or empty. */
    val panelUrl: String = "",
    val sshUser: String = "",
    val sshPort: Int = 22,
    val notes: String = "",
    val vaultTitle: String = "",
)

data class Website(
    val id: String,
    val domain: String,
    val registrar: String = "",
    val hosting: String = "",
    val domainRenewal: Long? = null,
    val domainCostMinor: Long = 0,
    val hostingRenewal: Long? = null,
    val hostingCostMinor: Long = 0,
    val notes: String = "",
    val vaultTitle: String = "",
)

data class Service(
    val id: String,
    val name: String,
    val provider: String = "",
    val renewal: Long? = null,
    val costMinor: Long = 0,
    /** One of [ClientRules.CYCLES], or empty. */
    val cycle: String = "",
    val notes: String = "",
    val vaultTitle: String = "",
)

data class ClientsData(val clients: List<Client> = emptyList())

/** One date on which something must be renewed. [id] is stable for the same asset and kind of renewal. */
data class Renewal(
    val id: String,
    val clientId: String,
    val clientName: String,
    /** "example.com domain", "Backup plan". */
    val title: String,
    /** "Domain", "Hosting" or "Service". */
    val what: String,
    val day: Long,
    /** Null when no cost was entered. */
    val costMinor: Long?,
)

/** One search result inside the clients list. */
data class ClientHit(val id: String, val clientId: String, val title: String, val detail: String, val updatedAt: Long)

data class ClientErrors(val name: String? = null, val phone: String? = null, val email: String? = null) {
    val ok get() = name == null && phone == null && email == null
}

data class ServerErrors(val label: String? = null, val host: String? = null, val panelUrl: String? = null, val sshUser: String? = null, val sshPort: String? = null) {
    val ok get() = label == null && host == null && panelUrl == null && sshUser == null && sshPort == null
}

data class WebsiteErrors(val domain: String? = null, val domainCost: String? = null, val hostingCost: String? = null) {
    val ok get() = domain == null && domainCost == null && hostingCost == null
}

data class ServiceErrors(val name: String? = null, val cost: String? = null) {
    val ok get() = name == null && cost == null
}
