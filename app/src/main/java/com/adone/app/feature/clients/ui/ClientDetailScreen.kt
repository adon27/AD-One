package com.adone.app.feature.clients.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LocalCurrencySymbol
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.clients.data.ClientsStore
import com.adone.app.feature.clients.domain.Client
import com.adone.app.feature.clients.domain.ClientRules
import com.adone.app.feature.clients.domain.Server
import com.adone.app.feature.clients.domain.ServerErrors
import com.adone.app.feature.clients.domain.Service
import com.adone.app.feature.clients.domain.ServiceErrors
import com.adone.app.feature.clients.domain.Website
import com.adone.app.feature.clients.domain.WebsiteErrors

@Composable
fun ClientDetailScreen(clientId: String, onBack: () -> Unit) {
    val vm = adViewModel { ClientsViewModel(ClientsStore.get(it.appContext)) }
    val data by vm.data.collectState()
    val context = LocalContext.current
    val currency = LocalCurrencySymbol.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberClientsNotify(snackbar)
    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    val today = remember { Dates.today() }
    var editingClient by rememberSaveable { mutableStateOf(false) }
    var deletingClient by rememberSaveable { mutableStateOf(false) }
    var serverEdit by rememberSaveable { mutableStateOf<String?>(null) } // an id, or "" for a new one
    var siteEdit by rememberSaveable { mutableStateOf<String?>(null) }
    var serviceEdit by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingAsset by rememberSaveable { mutableStateOf<String?>(null) }

    val loaded = data
    val client = loaded?.clients?.firstOrNull { it.id == clientId }
    val copy: (String) -> Unit = { notify(context.clientsCopy(it)) }
    val openUrl: (String) -> Unit = { raw ->
        val url = ClientRules.safeUrl(raw)
        when {
            url == null -> notify("This address cannot be opened. Edit it so it starts with https:// or http://")
            !context.clientsStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) -> notify("No browser on this phone can open it")
            else -> Unit
        }
    }

    ScreenScaffold(
        title = client?.name ?: "Client", onBack = onBack, snackbar = snackbar,
        actions = {
            if (client != null) {
                IconButton(onClick = { editingClient = true }, modifier = Modifier.testTag("clients_edit")) { Icon(Icons.Filled.Edit, contentDescription = "Edit client") }
                IconButton(onClick = { deletingClient = true }, modifier = Modifier.testTag("clients_delete")) { Icon(Icons.Filled.Delete, contentDescription = "Delete client") }
            }
        },
    ) { padding ->
        when {
            loaded == null -> CenterMessage("Loading…")
            client == null -> EmptyState(Icons.Filled.Business, "Client not found", "It may have been deleted. Go back to the list.", Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().testTag("clients_detail"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 48.dp),
            ) {
                item(key = "contact") {
                    ContactCard(
                        client,
                        onCall = {
                            if (Validate.phone(client.phone) != null || !context.clientsStart(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", client.phone.trim(), null)))) notify("No app on this phone can dial this number")
                        },
                        onEmail = {
                            if (client.email.isBlank() || Validate.email(client.email) != null || !context.clientsStart(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", client.email.trim(), null)))) notify("No email app on this phone can take this")
                        },
                        onCopy = copy,
                    )
                    Hint(ClientRules.VAULT_HINT, Modifier.testTag("clients_vault_hint"))
                }

                item(key = "h_servers") { SectionHeader("Servers", actionLabel = "Add", onAction = { serverEdit = "" }) }
                if (client.servers.isEmpty()) item(key = "no_servers") { Hint("No servers noted yet.") }
                items(client.servers, key = { "srv_" + it.id }) { s ->
                    val ssh = ClientRules.sshCommand(s)
                    AssetCard(
                        title = s.label, copyable = s.host, onCopy = copy,
                        lines = listOfNotNull(
                            listOf(s.provider, s.os).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotEmpty() },
                            ssh,
                            s.panelUrl.takeIf { it.isNotBlank() }?.let { "Panel: $it" },
                            s.vaultTitle.takeIf { it.isNotBlank() }?.let { "Vault item: $it" },
                            s.notes.takeIf { it.isNotBlank() },
                        ),
                        actions = listOfNotNull(
                            ssh?.let { cmd -> "Copy SSH command" to { copy(cmd) } },
                            s.panelUrl.takeIf { it.isNotBlank() }?.let { url -> "Open panel" to { openUrl(url) } },
                            "Edit" to { serverEdit = s.id },
                            "Delete" to { deletingAsset = s.id },
                        ),
                    )
                }

                item(key = "h_sites") { SectionHeader("Websites", actionLabel = "Add", onAction = { siteEdit = "" }) }
                if (client.sites.isEmpty()) item(key = "no_sites") { Hint("No websites noted yet.") }
                items(client.sites, key = { "web_" + it.id }) { w ->
                    AssetCard(
                        title = w.domain, copyable = w.domain, onCopy = copy,
                        lines = listOfNotNull(
                            listOfNotNull(w.registrar.takeIf { it.isNotBlank() }?.let { "Registrar: $it" }, w.hosting.takeIf { it.isNotBlank() }?.let { "Hosting: $it" }).joinToString(" · ").takeIf { it.isNotEmpty() },
                            w.vaultTitle.takeIf { it.isNotBlank() }?.let { "Vault item: $it" },
                            w.notes.takeIf { it.isNotBlank() },
                        ),
                        renewals = listOfNotNull(
                            w.domainRenewal?.let { Triple("Domain renews", it, w.domainCostMinor) },
                            w.hostingRenewal?.let { Triple("Hosting renews", it, w.hostingCostMinor) },
                        ),
                        today = today, currency = currency,
                        actions = listOf("Open site" to { openUrl("https://" + w.domain) }, "Edit" to { siteEdit = w.id }, "Delete" to { deletingAsset = w.id }),
                    )
                }

                item(key = "h_services") { SectionHeader("Services", actionLabel = "Add", onAction = { serviceEdit = "" }) }
                if (client.services.isEmpty()) item(key = "no_services") { Hint("No services noted yet. Use this for anything with a renewal date: licences, backup plans, mail plans.") }
                items(client.services, key = { "svc_" + it.id }) { s ->
                    AssetCard(
                        title = s.name, copyable = null, onCopy = copy,
                        lines = listOfNotNull(
                            listOf(s.provider, s.cycle).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotEmpty() },
                            if (s.renewal == null && s.costMinor > 0) "Cost: " + Money.format(s.costMinor, currency) else null,
                            s.vaultTitle.takeIf { it.isNotBlank() }?.let { "Vault item: $it" },
                            s.notes.takeIf { it.isNotBlank() },
                        ),
                        renewals = listOfNotNull(s.renewal?.let { Triple("Renews", it, s.costMinor) }),
                        today = today, currency = currency,
                        actions = listOf("Edit" to { serviceEdit = s.id }, "Delete" to { deletingAsset = s.id }),
                    )
                }
            }
        }
    }

    if (client != null) {
        if (editingClient) {
            ClientForm(client, onClose = { editingClient = false }, onSubmit = { name, contact, phone, email, notes -> vm.saveClient(client, name, contact, phone, email, notes) })
        }
        if (deletingClient) {
            ConfirmDialog(
                title = "Delete client?",
                text = "\"${client.name}\" and the servers, websites and services noted for them will be removed from AD ONE. Nothing changes on any server.",
                onConfirm = { deletingClient = false; vm.deleteClient(client.id); onBack() },
                onDismiss = { deletingClient = false },
            )
        }
        val server = client.servers.firstOrNull { it.id == serverEdit }
        if (serverEdit != null && (serverEdit == "" || server != null)) ServerForm(server, onClose = { serverEdit = null }) { label, host, provider, os, panel, user, port, notes, vault ->
            vm.saveServer(client, server, label, host, provider, os, panel, user, port, notes, vault)
        }
        val site = client.sites.firstOrNull { it.id == siteEdit }
        if (siteEdit != null && (siteEdit == "" || site != null)) WebsiteForm(site, onClose = { siteEdit = null }) { domain, registrar, hosting, dRenew, dCost, hRenew, hCost, notes, vault ->
            vm.saveWebsite(client, site, domain, registrar, hosting, dRenew, dCost, hRenew, hCost, notes, vault)
        }
        val service = client.services.firstOrNull { it.id == serviceEdit }
        if (serviceEdit != null && (serviceEdit == "" || service != null)) ServiceForm(service, onClose = { serviceEdit = null }) { name, provider, renewal, cost, cycle, notes, vault ->
            vm.saveService(client, service, name, provider, renewal, cost, cycle, notes, vault)
        }
        val doomed = deletingAsset
        val doomedName = client.servers.firstOrNull { it.id == doomed }?.label ?: client.sites.firstOrNull { it.id == doomed }?.domain ?: client.services.firstOrNull { it.id == doomed }?.name
        if (doomed != null && doomedName != null) {
            ConfirmDialog(
                title = "Delete this?",
                text = "\"$doomedName\" will be removed from this client in AD ONE. Nothing changes on the server or with the provider.",
                onConfirm = { vm.deleteAsset(client.id, doomed); deletingAsset = null },
                onDismiss = { deletingAsset = null },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContactCard(c: Client, onCall: () -> Unit, onEmail: () -> Unit, onCopy: (String) -> Unit) {
    AdCard(Modifier.padding(top = 8.dp)) {
        Text(c.name, style = MaterialTheme.typography.titleMedium)
        if (c.contact.isNotBlank()) Text(c.contact, color = AdColors.TextDim)
        if (c.phone.isNotBlank()) Text(c.phone, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Copy phone number") { onCopy(c.phone) }.padding(vertical = 4.dp))
        if (c.email.isNotBlank()) Text(c.email, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Copy email address") { onCopy(c.email) }.padding(vertical = 4.dp))
        if (c.notes.isNotBlank()) Text(c.notes, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        if (c.phone.isNotBlank() || c.email.isNotBlank()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (c.phone.isNotBlank()) TextButton(onClick = onCall, modifier = Modifier.testTag("clients_call")) { Text("Call") }
                if (c.email.isNotBlank()) TextButton(onClick = onEmail, modifier = Modifier.testTag("clients_email")) { Text("Email") }
            }
        }
    }
}

/** One server, website or service: title, a value that is copied when tapped, plain lines, renewal lines and actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssetCard(
    title: String,
    copyable: String?,
    onCopy: (String) -> Unit,
    lines: List<String>,
    actions: List<Pair<String, () -> Unit>>,
    renewals: List<Triple<String, Long, Long>> = emptyList(),
    today: Long = 0,
    currency: String = "",
) {
    AdCard(Modifier.padding(vertical = 4.dp).testTag("clients_asset")) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (copyable != null && copyable.isNotBlank()) {
            Text(
                copyable, color = AdColors.Blue, fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Copy") { onCopy(copyable) }.padding(vertical = 6.dp).testTag("clients_copy_host"),
            )
        }
        renewals.forEach { (label, day, cost) ->
            Text(
                "$label ${renewalWhen(day, today)}" + (if (cost > 0) " · " + Money.format(cost, currency) else ""),
                color = renewalColor(day, today), style = MaterialTheme.typography.bodyMedium,
            )
        }
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            actions.forEach { (label, action) ->
                TextButton(onClick = action, modifier = Modifier.testTag("clients_action_" + label.lowercase().replace(' ', '_'))) {
                    Text(label, color = if (label == "Delete") AdColors.Bad else AdColors.Blue)
                }
            }
        }
    }
}

@Composable
private fun ServerForm(
    existing: Server?,
    onClose: () -> Unit,
    onSubmit: (label: String, host: String, provider: String, os: String, panelUrl: String, sshUser: String, sshPort: String, notes: String, vaultTitle: String) -> ServerErrors,
) {
    val k = existing?.id ?: "new"
    var label by rememberSaveable(k) { mutableStateOf(existing?.label ?: "") }
    var host by rememberSaveable(k) { mutableStateOf(existing?.host ?: "") }
    var provider by rememberSaveable(k) { mutableStateOf(existing?.provider ?: "") }
    var os by rememberSaveable(k) { mutableStateOf(existing?.os ?: "") }
    var panel by rememberSaveable(k) { mutableStateOf(existing?.panelUrl ?: "") }
    var user by rememberSaveable(k) { mutableStateOf(existing?.sshUser ?: "") }
    var port by rememberSaveable(k) { mutableStateOf((existing?.sshPort ?: 22).toString()) }
    var notes by rememberSaveable(k) { mutableStateOf(existing?.notes ?: "") }
    var vault by rememberSaveable(k) { mutableStateOf(existing?.vaultTitle ?: "") }
    var errors by remember { mutableStateOf(ServerErrors()) }
    FormDialog(
        title = if (existing == null) "Add server" else "Edit server",
        onDismiss = onClose,
        onSave = {
            errors = onSubmit(label, host, provider, os, panel, user, port, notes, vault)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(label, { label = it }, "Label", error = errors.label, placeholder = "Main web server", maxLength = ClientRules.MAX_NAME)
        TextInput(host, { host = it.trim() }, "Host name or IP address", error = errors.host, keyboardType = KeyboardType.Uri, maxLength = ClientRules.MAX_HOST)
        TextInput(provider, { provider = it }, "Provider", maxLength = ClientRules.MAX_SHORT)
        TextInput(os, { os = it }, "Operating system", maxLength = ClientRules.MAX_SHORT)
        TextInput(panel, { panel = it.trim() }, "Panel address", error = errors.panelUrl, keyboardType = KeyboardType.Uri, placeholder = "https://", maxLength = ClientRules.MAX_URL)
        TextInput(user, { user = it.trim() }, "SSH user", error = errors.sshUser, keyboardType = KeyboardType.Ascii, maxLength = 32)
        NumberInput(port, { if (it.length <= 5) port = it }, "SSH port", error = errors.sshPort)
        TextInput(vault, { vault = it }, "Vault item title", maxLength = ClientRules.MAX_SHORT)
        Hint(ClientRules.VAULT_HINT)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = ClientRules.MAX_NOTES)
    }
}

@Composable
private fun WebsiteForm(
    existing: Website?,
    onClose: () -> Unit,
    onSubmit: (domain: String, registrar: String, hosting: String, domainRenewal: Long?, domainCost: String, hostingRenewal: Long?, hostingCost: String, notes: String, vaultTitle: String) -> WebsiteErrors,
) {
    val k = existing?.id ?: "new"
    var domain by rememberSaveable(k) { mutableStateOf(existing?.domain ?: "") }
    var registrar by rememberSaveable(k) { mutableStateOf(existing?.registrar ?: "") }
    var hosting by rememberSaveable(k) { mutableStateOf(existing?.hosting ?: "") }
    var domainRenewal by rememberSaveable(k) { mutableStateOf(existing?.domainRenewal) }
    var domainCost by rememberSaveable(k) { mutableStateOf(existing?.let { Money.editable(it.domainCostMinor) } ?: "") }
    var hostingRenewal by rememberSaveable(k) { mutableStateOf(existing?.hostingRenewal) }
    var hostingCost by rememberSaveable(k) { mutableStateOf(existing?.let { Money.editable(it.hostingCostMinor) } ?: "") }
    var notes by rememberSaveable(k) { mutableStateOf(existing?.notes ?: "") }
    var vault by rememberSaveable(k) { mutableStateOf(existing?.vaultTitle ?: "") }
    var errors by remember { mutableStateOf(WebsiteErrors()) }
    FormDialog(
        title = if (existing == null) "Add website" else "Edit website",
        onDismiss = onClose,
        onSave = {
            errors = onSubmit(domain, registrar, hosting, domainRenewal, domainCost, hostingRenewal, hostingCost, notes, vault)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(domain, { domain = it.trim() }, "Domain", error = errors.domain, keyboardType = KeyboardType.Uri, placeholder = "example.com", maxLength = ClientRules.MAX_HOST)
        TextInput(registrar, { registrar = it }, "Registrar", maxLength = ClientRules.MAX_SHORT)
        DateInput("Domain renewal date", domainRenewal, { domainRenewal = it }, allowClear = true)
        MoneyInput(domainCost, { domainCost = it }, label = "Domain renewal cost", error = errors.domainCost)
        TextInput(hosting, { hosting = it }, "Hosting", maxLength = ClientRules.MAX_SHORT)
        DateInput("Hosting renewal date", hostingRenewal, { hostingRenewal = it }, allowClear = true)
        MoneyInput(hostingCost, { hostingCost = it }, label = "Hosting renewal cost", error = errors.hostingCost)
        TextInput(vault, { vault = it }, "Vault item title", maxLength = ClientRules.MAX_SHORT)
        Hint(ClientRules.VAULT_HINT)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = ClientRules.MAX_NOTES)
    }
}

@Composable
private fun ServiceForm(
    existing: Service?,
    onClose: () -> Unit,
    onSubmit: (name: String, provider: String, renewal: Long?, cost: String, cycle: String, notes: String, vaultTitle: String) -> ServiceErrors,
) {
    val k = existing?.id ?: "new"
    var name by rememberSaveable(k) { mutableStateOf(existing?.name ?: "") }
    var provider by rememberSaveable(k) { mutableStateOf(existing?.provider ?: "") }
    var renewal by rememberSaveable(k) { mutableStateOf(existing?.renewal) }
    var cost by rememberSaveable(k) { mutableStateOf(existing?.let { Money.editable(it.costMinor) } ?: "") }
    var cycle by rememberSaveable(k) { mutableStateOf(existing?.cycle ?: "") }
    var notes by rememberSaveable(k) { mutableStateOf(existing?.notes ?: "") }
    var vault by rememberSaveable(k) { mutableStateOf(existing?.vaultTitle ?: "") }
    var errors by remember { mutableStateOf(ServiceErrors()) }
    FormDialog(
        title = if (existing == null) "Add service" else "Edit service",
        onDismiss = onClose,
        onSave = {
            errors = onSubmit(name, provider, renewal, cost, cycle, notes, vault)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Service name", error = errors.name, placeholder = "Backup plan, licence, mail plan", maxLength = ClientRules.MAX_NAME)
        TextInput(provider, { provider = it }, "Provider", maxLength = ClientRules.MAX_SHORT)
        DateInput("Renewal date", renewal, { renewal = it }, allowClear = true)
        MoneyInput(cost, { cost = it }, label = "Cost", error = errors.cost)
        DropdownInput("Billing cycle", ClientRules.CYCLES, cycle.takeIf { it.isNotEmpty() }, { cycle = it })
        TextInput(vault, { vault = it }, "Vault item title", maxLength = ClientRules.MAX_SHORT)
        Hint(ClientRules.VAULT_HINT)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = ClientRules.MAX_NOTES)
    }
}
