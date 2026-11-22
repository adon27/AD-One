package com.adone.app.feature.webadmin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedInt
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.feature.webadmin.data.SiteView
import com.adone.app.feature.webadmin.data.WebAdminRepository
import com.adone.app.feature.webadmin.domain.AlertEvent
import com.adone.app.feature.webadmin.domain.AlertKind
import com.adone.app.feature.webadmin.domain.Expiry
import com.adone.app.feature.webadmin.domain.Level
import com.adone.app.feature.webadmin.domain.Site
import com.adone.app.feature.webadmin.domain.SiteForm
import com.adone.app.feature.webadmin.domain.SiteStatus
import com.adone.app.feature.webadmin.domain.Uptime
import com.adone.app.feature.webadmin.domain.Watch
import com.adone.app.feature.webadmin.domain.WebTime
import com.adone.app.feature.webadmin.domain.WebTool

internal const val PRIVACY_LINE = "Who is contacted: the site you check; Cloudflare's and Google's public DNS services (record lookups); rdap.org and the registry it forwards to (domain registration); Google PageSpeed Insights (Core Web Vitals; the page address is sent to Google). Nothing about you or this phone is sent, and nothing is contacted until you add a site or run a tool."

internal fun toolIcon(tool: WebTool): ImageVector = when (tool) {
    WebTool.HTTP -> Icons.Filled.Speed
    WebTool.TLS -> Icons.Filled.Lock
    WebTool.DOMAIN -> Icons.Filled.Language
    WebTool.DNS -> Icons.Filled.Dns
    WebTool.LINKS -> Icons.Filled.LinkOff
    WebTool.SEO -> Icons.Filled.Search
    WebTool.VITALS -> Icons.Filled.Insights
    WebTool.CHANGE -> Icons.Filled.Compare
    WebTool.SHOTS -> Icons.Filled.PhotoCamera
    WebTool.DNSSEC -> Icons.Filled.VerifiedUser
    WebTool.MAIL -> Icons.Filled.Email
    WebTool.HEADERS -> Icons.Filled.Shield
    WebTool.PORTS -> Icons.Filled.Router
    WebTool.PASSIVE -> Icons.Filled.Policy
}

/** Keeps the half-typed form across rotation and process death. */
internal val SiteFormSaver = listSaver<SiteForm, Any>(
    save = { f ->
        listOf(
            f.name, f.url, f.intervalMin, f.watch.uptime, f.watch.responseTime, f.watch.ssl, f.watch.domain, f.watch.content, f.watch.headers,
            f.slowMs, f.expectedStatus, f.keyword, f.alerts, f.changeStart, f.changeStop, f.dkimSelectors, f.expectedPorts,
        )
    },
    restore = { l ->
        SiteForm(
            l[0] as String, l[1] as String, l[2] as Int,
            Watch(l[3] as Boolean, l[4] as Boolean, l[5] as Boolean, l[6] as Boolean, l[7] as Boolean, l[8] as Boolean),
            l[9] as String, l[10] as String, l[11] as String, l[12] as Boolean, l[13] as String, l[14] as String, l[15] as String, l[16] as String,
        )
    },
)

@Composable
internal fun SiteFormDialog(title: String, initial: SiteForm, onDismiss: () -> Unit, onSave: (SiteForm) -> Unit) {
    var form by rememberSaveable(stateSaver = SiteFormSaver) { mutableStateOf(initial) }
    var errors by remember { mutableStateOf(SiteForm.Errors()) }
    FormDialog(title = title, onDismiss = onDismiss, onSave = {
        val e = form.validate()
        errors = e
        if (!e.any) onSave(form)
    }) {
        TextInput(form.name, { form = form.copy(name = it) }, "Name", error = errors.name, maxLength = 80)
        TextInput(form.url, { form = form.copy(url = it) }, "Address", error = errors.url, keyboardType = KeyboardType.Uri, placeholder = "https://example.com", maxLength = 2000)
        Text("Check every", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(Site.INTERVALS, form.intervalMin, { form = form.copy(intervalMin = it) }, label = { Site.intervalLabel(it) })
        Text("Android runs background checks at most every 15 minutes and may delay them to save battery, so these are approximate.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        SectionHeader("What to watch")
        SwitchRow("Uptime", form.watch.uptime, { form = form.copy(watch = form.watch.copy(uptime = it)) }, description = "Alert after two failed checks in a row, and when it recovers")
        SwitchRow("Response time", form.watch.responseTime, { form = form.copy(watch = form.watch.copy(responseTime = it)) }, description = "Alert when slower than the limit twice in a row")
        TextInput(form.slowMs, { form = form.copy(slowMs = it.filter { c -> c.isDigit() }) }, "Slow above (ms)", error = errors.slowMs, keyboardType = KeyboardType.Number, maxLength = 5)
        SwitchRow("SSL certificate", form.watch.ssl, { form = form.copy(watch = form.watch.copy(ssl = it)) }, description = "Expiry at 30, 14, 7, 3 and 1 days; a changed certificate")
        SwitchRow("Domain and mail records", form.watch.domain, { form = form.copy(watch = form.watch.copy(domain = it)) }, description = "Registration expiry; SPF or DMARC record changed")
        SwitchRow("Security headers", form.watch.headers, { form = form.copy(watch = form.watch.copy(headers = it)) }, description = "Alert when a header that was sent disappears")
        SwitchRow("Content change", form.watch.content, { form = form.copy(watch = form.watch.copy(content = it)) }, description = "Alert when the page's visible text changes")
        if (form.watch.content) {
            TextInput(form.changeStart, { form = form.copy(changeStart = it) }, "Compare text after (optional)", maxLength = 200)
            TextInput(form.changeStop, { form = form.copy(changeStop = it) }, "Stop before (optional)", maxLength = 200)
        }
        SectionHeader("What counts as up")
        TextInput(form.expectedStatus, { form = form.copy(expectedStatus = it.filter { c -> c.isDigit() }) }, "Expected status (blank = any 2xx/3xx)", error = errors.expectedStatus, keyboardType = KeyboardType.Number, maxLength = 3)
        TextInput(form.keyword, { form = form.copy(keyword = it) }, "Text that must appear (optional)", maxLength = 200)
        SectionHeader("Alerts and extras")
        SwitchRow("Notifications", form.alerts, { form = form.copy(alerts = it) }, description = "Events are always listed under Security; this also notifies you")
        TextInput(form.dkimSelectors, { form = form.copy(dkimSelectors = it) }, "DKIM selectors (optional, comma separated)", maxLength = 300)
        TextInput(form.expectedPorts, { form = form.copy(expectedPorts = it) }, "Expected open ports (optional, e.g. 80, 443)", maxLength = 120)
    }
}

@Composable
private fun OverviewCard(state: HubState, onCheckAll: () -> Unit) {
    val total = state.sites.size
    val up = state.count(SiteStatus.UP); val slow = state.count(SiteStatus.SLOW); val down = state.count(SiteStatus.DOWN)
    val answering by animatedInt(up + slow)
    AdCard(Modifier.enterStagger(0)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRings(
                listOf(
                    RingArc(if (total == 0) 0f else (up + slow) / total.toFloat(), AdColors.Good),
                    RingArc(if (total == 0) 0f else down / total.toFloat(), AdColors.Bad),
                ),
                diameter = 100.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$answering/$total", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("up", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text("$up up · $slow slow · $down down", style = MaterialTheme.typography.titleMedium, color = if (down > 0) AdColors.Bad else if (slow > 0) AdColors.Warn else AdColors.Text)
                val unknown = total - up - slow - down
                if (unknown > 0) Text("$unknown not checked yet", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Text(if (state.unread == 0) "No open alerts" else "${state.unread} open alert${if (state.unread == 1) "" else "s"}", style = MaterialTheme.typography.bodyMedium, color = if (state.unread > 0) AdColors.Warn else AdColors.TextDim)
            }
        }
        Spacer(Modifier.height(12.dp))
        val busy = state.checking.isNotEmpty()
        Button(onClick = onCheckAll, enabled = total > 0 && !busy, modifier = Modifier.fillMaxWidth().testTag("web_check_all")) {
            if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AdColors.Blue); Spacer(Modifier.width(8.dp)); Text("Checking ${state.checking.size}…") }
            else { Icon(Icons.Filled.Refresh, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Check all now") }
        }
    }
}

internal fun expiryText(label: String, at: Long, now: Long): Pair<String, Level?> {
    if (at <= 0) return "$label —" to null
    val days = Expiry.daysLeft(at, now)
    return "$label ${if (days < 0) "expired" else "$days d"}" to (if (days < 0 || days <= 7) Level.FAIL else if (days <= 30) Level.WARN else Level.PASS)
}

@Composable
private fun SiteCard(index: Int, view: SiteView, checking: Boolean, onOpen: () -> Unit, onCheck: () -> Unit) {
    val now = remember(view) { System.currentTimeMillis() }
    val status = Uptime.status(view.site, view.data)
    val last = view.data.history.lastOrNull()
    AdCard(Modifier.enterStagger(index + 1, key = view.site.id).testTag("web_site_$index"), onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(status)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(view.site.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(view.site.url, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(statusWord(status), style = MaterialTheme.typography.labelLarge, color = statusColor(status))
                Text(if (last == null) "—" else if (last.ok) "${last.ms} ms" else last.reason.take(28), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (checking) CircularProgressIndicator(Modifier.padding(start = 12.dp).size(24.dp), strokeWidth = 2.dp, color = AdColors.Blue)
            else IconButton(onClick = onCheck, modifier = Modifier.semantics { contentDescription = "Check ${view.site.name} now" }) { Icon(Icons.Filled.Refresh, contentDescription = null, tint = AdColors.Blue) }
        }
        Spacer(Modifier.height(8.dp))
        Sparkline(Uptime.recentMs(view.data.history), limit = if (view.site.watch.responseTime) view.site.slowMs.toLong() else null)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("24 h ${Uptime.formatPercent(Uptime.percent(view.data.history, now, Uptime.DAY))}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            Text("7 d ${Uptime.formatPercent(Uptime.percent(view.data.history, now, 7 * Uptime.DAY))}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            Text("30 d ${Uptime.formatPercent(Uptime.percent(view.data.history, now, 30 * Uptime.DAY))}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val (ssl, sslLevel) = expiryText("SSL", view.data.state.sslNotAfter, now)
            val (domain, domainLevel) = expiryText("Domain", view.data.state.domainExpiry, now)
            Text(ssl, style = MaterialTheme.typography.labelMedium, color = levelColor(sslLevel))
            Text(domain, style = MaterialTheme.typography.labelMedium, color = levelColor(domainLevel))
            Text("Checked ${WebTime.ago(view.data.state.lastCheckAt, now)}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        }
    }
}

@Composable
internal fun ToolRow(tool: WebTool, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AdCard(modifier.testTag("web_tool_${tool.key}"), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(toolIcon(tool), contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(tool.title, style = MaterialTheme.typography.bodyLarge)
                Text(tool.tagline + (if (tool.authorised) " · needs your authorisation tick" else ""), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AdColors.TextDim)
        }
    }
}

@Composable
private fun AlertRow(alert: AlertEvent, onRead: () -> Unit) {
    val level = if (alert.kind == AlertKind.RECOVERED) Level.PASS else if (alert.kind == AlertKind.DOWN || alert.kind == AlertKind.SSL_EXPIRY || alert.kind == AlertKind.DOMAIN_EXPIRY) Level.FAIL else if (AlertKind.isProblem(alert.kind)) Level.WARN else Level.INFO
    AdCard(onClick = onRead) {
        Row(verticalAlignment = Alignment.Top) {
            LevelIcon(level)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(alert.title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (alert.read) FontWeight.Normal else FontWeight.Bold)
                if (alert.detail.isNotEmpty()) Text(alert.detail, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Text(AlertKind.label(alert.kind) + " · " + WebTime.dateTime(alert.at) + (if (alert.read) "" else " · unread, tap to mark read"), style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
            }
        }
    }
}

@Composable
fun WebHubScreen(onBack: () -> Unit, onSite: (String) -> Unit, onTool: (WebTool) -> Unit) {
    val vm = adViewModel { WebAdminViewModel(WebAdminRepository(it), it.appContext) }
    val state by vm.state.collectState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingKey by rememberSaveable { mutableStateOf(false) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) { state.notice?.let { snackbar.showSnackbar(it); vm.notice(null) } }

    ScreenScaffold(
        title = "Websites & Security", onBack = onBack, snackbar = snackbar,
        fab = if (tab == 0) ({
            ExtendedFloatingActionButton(
                onClick = { adding = true }, icon = { Icon(Icons.Filled.Add, contentDescription = null) }, text = { Text("Add site") },
                containerColor = AdColors.Blue, contentColor = AdColors.Black, modifier = Modifier.testTag("web_add_site"),
            )
        }) else null,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Websites") }, modifier = Modifier.testTag("web_tab_sites"))
                Tab(selected = tab == 1, onClick = { tab = 1 }, modifier = Modifier.testTag("web_tab_security"), text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Security")
                        if (state.unread > 0) {
                            Spacer(Modifier.width(6.dp))
                            Badge(containerColor = AdColors.Bad, contentColor = AdColors.Black, modifier = Modifier.semantics { contentDescription = "${state.unread} unread alerts" }) { Text("${state.unread}") }
                        }
                    }
                })
            }
            if (tab == 0) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "overview") { OverviewCard(state, vm::checkAll) }
                    if (state.loading) item(key = "loading") { ShimmerBlock(height = 120.dp) }
                    else if (state.sites.isEmpty()) item(key = "empty") {
                        EmptyState(Icons.Filled.Language, "No sites yet", "Add the websites you look after. AD ONE checks them in the background and tells you when one goes down, slows, or is about to lose its certificate or domain.")
                    }
                    itemsIndexed(state.sites, key = { _, v -> v.site.id }) { index, view ->
                        SiteCard(index, view, view.site.id in state.checking, onOpen = { onSite(view.site.id) }, onCheck = { vm.checkNow(view.site) })
                    }
                    item(key = "tools_header") { SectionHeader("Tools for any address") }
                    itemsIndexed(WebTool.entries.filter { it.admin }, key = { _, t -> "tool_${t.key}" }) { _, tool -> ToolRow(tool, { onTool(tool) }) }
                    item(key = "psi") {
                        AdCard(onClick = { editingKey = true }, modifier = Modifier.testTag("web_psi_key")) {
                            Text("PageSpeed API key", style = MaterialTheme.typography.bodyLarge)
                            Text(if (state.settings.psiKey.isEmpty()) "Not set. Core Web Vitals work without one at low volume; a free Google key gives you your own quota." else "Set (ends in …${state.settings.psiKey.takeLast(4)}). Tap to change or remove.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                    item(key = "privacy") { Text(PRIVACY_LINE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp).testTag("web_privacy")) }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "sec_header") { SectionHeader("Security checks") }
                    itemsIndexed(WebTool.entries.filter { it.security }, key = { _, t -> "sec_${t.key}" }) { _, tool -> ToolRow(tool, { onTool(tool) }) }
                    item(key = "alerts_header") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionHeader("Security alerts" + (if (state.unread > 0) " · ${state.unread} unread" else ""), Modifier.weight(1f))
                            if (state.unread > 0) TextButton(onClick = { vm.markRead(null) }, modifier = Modifier.testTag("web_alerts_read")) { Text("Mark all read") }
                            if (state.alerts.isNotEmpty()) TextButton(onClick = { clearing = true }, modifier = Modifier.testTag("web_alerts_clear")) { Text("Clear") }
                        }
                    }
                    if (state.alerts.isEmpty()) item(key = "alerts_empty") {
                        Text("Nothing yet. Events recorded by the background check appear here: a site down or back up, a certificate or domain close to expiry, a changed certificate, a removed security header, a new redirect target, a changed SPF or DMARC record.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    }
                    itemsIndexed(state.alerts.asReversed(), key = { _, a -> a.id }) { _, alert -> AlertRow(alert) { if (!alert.read) vm.markRead(alert.id) } }
                    item(key = "privacy2") { Text(PRIVACY_LINE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp)) }
                }
            }
        }
    }

    if (adding) SiteFormDialog("Add site", SiteForm(), onDismiss = { adding = false }) { form -> vm.save(form, null) { adding = false } }
    if (editingKey) PsiKeyDialog(state.settings.psiKey, onDismiss = { editingKey = false }) { key -> if (vm.setPsiKey(key)) { editingKey = false; true } else false }
    if (clearing) ConfirmDialog("Clear alerts", "Remove all ${state.alerts.size} alerts from the list? The sites and their history stay.", confirmLabel = "Clear", onConfirm = { clearing = false; vm.clearAlerts() }, onDismiss = { clearing = false })
}

@Composable
private fun PsiKeyDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Boolean) {
    var key by rememberSaveable { mutableStateOf(current) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog("PageSpeed API key", onDismiss = onDismiss, onSave = { if (!onSave(key)) error = "That does not look like a Google API key. Leave it blank to use none." }) {
        Text("Optional. Create a key for the PageSpeed Insights API in Google Cloud Console. It is stored only on this phone, in this tool's settings file, and sent only to Google with a Core Web Vitals request.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextInput(key, { key = it.trim(); error = null }, "API key", error = error, maxLength = 100)
    }
}
