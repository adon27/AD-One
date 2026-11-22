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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.feature.webadmin.data.WebAdminRepository
import com.adone.app.feature.webadmin.domain.Expiry
import com.adone.app.feature.webadmin.domain.Site
import com.adone.app.feature.webadmin.domain.SiteForm
import com.adone.app.feature.webadmin.domain.Uptime
import com.adone.app.feature.webadmin.domain.WebTime
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.domain.WebUrls

/** One site: its state, history and incidents, and every tool run against it. */
@Composable
fun WebSiteScreen(siteId: String, onBack: () -> Unit, onTool: (WebTool) -> Unit) {
    val vm = adViewModel { WebAdminViewModel(WebAdminRepository(it), it.appContext) }
    val state by vm.state.collectState()
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) { state.notice?.let { snackbar.showSnackbar(it); vm.notice(null) } }
    val view = state.sites.firstOrNull { it.site.id == siteId }

    ScreenScaffold(
        title = view?.site?.name ?: "Site", onBack = onBack, snackbar = snackbar,
        actions = {
            if (view != null) {
                IconButton(onClick = { editing = true }, modifier = Modifier.testTag("web_site_edit")) { Icon(Icons.Filled.Edit, contentDescription = "Edit site") }
                IconButton(onClick = { deleting = true }, modifier = Modifier.testTag("web_site_delete")) { Icon(Icons.Filled.Delete, contentDescription = "Delete site") }
            }
        },
    ) { padding ->
        if (view == null) {
            CenterMessage(if (state.loading) "Loading…" else "This site is no longer in the list.")
            return@ScreenScaffold
        }
        val site = view.site
        val data = view.data
        val now = remember(view) { System.currentTimeMillis() }
        val status = Uptime.status(site, data)
        val last = data.history.lastOrNull()
        val checking = site.id in state.checking
        val host = remember(site.url) { WebUrls.parse(site.url)?.host.orEmpty() }
        val authorised = host in state.settings.authorisedHosts

        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "status") {
                AdCard(Modifier.enterStagger(0)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(status, dot = 16.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(statusWord(status), style = MaterialTheme.typography.titleLarge, color = statusColor(status))
                            Text(site.url, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (last != null) {
                        Text(
                            (if (last.status > 0) "HTTP ${last.status}" else "No answer") + " · ${last.ms} ms · ${WebTime.ago(last.at, now)}" + (if (last.ok) "" else "\n${last.reason}"),
                            style = MaterialTheme.typography.bodyMedium, color = if (last.ok) AdColors.Text else AdColors.Bad,
                        )
                        if (data.state.lastTimings.isNotEmpty()) Text(data.state.lastTimings, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        data.state.lastChain.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
                    } else Text("Not checked yet.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                    Text("Checked every ${Site.intervalLabel(site.intervalMin)} in the background (approximately; Android decides the exact moment)." + (if (site.alerts) "" else " Notifications are off for this site."), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 6.dp))
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { vm.checkNow(site) }, enabled = !checking, modifier = Modifier.fillMaxWidth().testTag("web_check_now")) {
                        if (checking) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AdColors.Blue); Spacer(Modifier.width(8.dp)); Text("Checking…") }
                        else { Icon(Icons.Filled.Refresh, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Check now") }
                    }
                }
            }
            item(key = "uptime") {
                Row(Modifier.fillMaxWidth().enterStagger(1), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("24 hours", Uptime.formatPercent(Uptime.percent(data.history, now, Uptime.DAY)), Modifier.weight(1f), sub = "uptime")
                    StatTile("7 days", Uptime.formatPercent(Uptime.percent(data.history, now, 7 * Uptime.DAY)), Modifier.weight(1f), sub = "uptime")
                    StatTile("30 days", Uptime.formatPercent(Uptime.percent(data.history, now, 30 * Uptime.DAY)), Modifier.weight(1f), sub = "uptime")
                }
            }
            item(key = "response") {
                AdCard(Modifier.enterStagger(2)) {
                    val average = Uptime.averageMs(data.history, now, Uptime.DAY)
                    Text("Response time", style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft)
                    Text(if (average == null) "No successful checks in the last 24 hours" else "Average $average ms over 24 hours" + (if (site.watch.responseTime) " · slow above ${site.slowMs} ms (dashed line)" else ""), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    Spacer(Modifier.height(8.dp))
                    Sparkline(Uptime.recentMs(data.history, 80), limit = if (site.watch.responseTime) site.slowMs.toLong() else null, height = 72.dp)
                    Text("Uptime is the share of checks that succeeded, from the last ${data.history.size} checks kept (up to ${Site.HISTORY_LIMIT}).", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 6.dp))
                }
            }
            item(key = "expiry") {
                Row(Modifier.fillMaxWidth().enterStagger(3), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val s = data.state
                    val sslDays = if (s.sslNotAfter > 0) Expiry.daysLeft(s.sslNotAfter, now) else null
                    val domainDays = if (s.domainExpiry > 0) Expiry.daysLeft(s.domainExpiry, now) else null
                    StatTile(
                        "SSL certificate", if (sslDays == null) "—" else if (sslDays < 0) "Expired" else "$sslDays days", Modifier.weight(1f),
                        sub = if (sslDays == null) "not read yet" else "until ${WebTime.date(s.sslNotAfter)}" + (if (s.sslIssuer.isNotEmpty()) " · ${s.sslIssuer}" else ""),
                        valueColor = if (sslDays == null) AdColors.Text else if (sslDays <= 7) AdColors.Bad else if (sslDays <= 30) AdColors.Warn else AdColors.Good,
                    )
                    StatTile(
                        "Domain", if (domainDays == null) "—" else if (domainDays < 0) "Expired" else "$domainDays days", Modifier.weight(1f),
                        sub = if (domainDays == null) (if (s.domainCheckedAt > 0) "registry gave no date" else "not read yet") else "until ${WebTime.date(s.domainExpiry)}" + (if (s.domainRegistrar.isNotEmpty()) " · ${s.domainRegistrar}" else ""),
                        valueColor = if (domainDays == null) AdColors.Text else if (domainDays <= 7) AdColors.Bad else if (domainDays <= 30) AdColors.Warn else AdColors.Good,
                    )
                }
            }
            item(key = "authorised") {
                AdCard {
                    SwitchRow(
                        "I own or am authorised to test this host", authorised, { vm.setAuthorised(host, it) }, modifier = Modifier.testTag("web_authorised"),
                        description = "$host · needed for the port audit and the passive assessment. Only tick this for servers you are responsible for.", enabled = host.isNotEmpty(),
                    )
                }
            }
            item(key = "tools_header") { SectionHeader("Run a tool on this site") }
            itemsIndexed(WebTool.entries.toList(), key = { _, t -> "tool_${t.key}" }) { _, tool -> ToolRow(tool, { onTool(tool) }) }

            item(key = "incidents_header") { SectionHeader("Incidents") }
            if (data.incidents.isEmpty()) item(key = "incidents_empty") { Text("None recorded. An incident starts after two failed checks in a row.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
            itemsIndexed(data.incidents.asReversed().take(20), key = { i, _ -> "incident_$i" }) { _, incident ->
                AdCard {
                    Text(if (incident.recoveredAt == 0L) "Down since ${WebTime.dateTime(incident.downSince)}" else "Down ${WebTime.dateTime(incident.downSince)} for ${Uptime.duration(incident.recoveredAt - incident.downSince)}", style = MaterialTheme.typography.bodyMedium, color = if (incident.recoveredAt == 0L) AdColors.Bad else AdColors.Text)
                    Text((if (incident.recoveredAt == 0L) "Not recovered yet" else "Recovered ${WebTime.dateTime(incident.recoveredAt)}") + (if (incident.reason.isNotEmpty()) " · ${incident.reason}" else ""), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
            }

            item(key = "history_header") { SectionHeader("Recent checks") }
            if (data.history.isEmpty()) item(key = "history_empty") { Text("No checks yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
            else item(key = "history") {
                AdCard {
                    data.history.asReversed().take(25).forEach { r ->
                        Text(
                            WebTime.dateTime(r.at) + "   " + (if (r.status > 0) "${r.status}" else "---") + "   ${r.ms} ms" + (if (r.ok) "" else "   ${r.reason.take(60)}"),
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = if (r.ok) AdColors.TextDim else AdColors.Bad,
                        )
                    }
                }
            }
            item(key = "privacy") { Text(PRIVACY_LINE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp)) }
        }
    }

    if (editing && view != null) SiteFormDialog("Edit site", SiteForm.of(view.site), onDismiss = { editing = false }) { form -> vm.save(form, view.site) { editing = false } }
    if (deleting && view != null) ConfirmDialog(
        "Delete ${view.site.name}?", "Its history, incidents, alerts, stored page versions and screenshots are removed from this phone. This cannot be undone.",
        onConfirm = { deleting = false; vm.delete(view.site.id); onBack() }, onDismiss = { deleting = false },
    )
}
