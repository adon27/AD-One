package com.adone.app.feature.webadmin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.webadmin.data.WebAdminRepository
import com.adone.app.feature.webadmin.domain.Level
import com.adone.app.feature.webadmin.domain.Passive
import com.adone.app.feature.webadmin.domain.Ports
import com.adone.app.feature.webadmin.domain.ToolRequest
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.domain.WebUrls
import kotlinx.coroutines.launch

/** What the tool does and does not do, shown above its form. */
internal fun toolNote(tool: WebTool): String = when (tool) {
    WebTool.HTTP -> "One GET request from this phone. Redirects are followed by hand (at most 5) so each hop is shown; the body is read up to 2 MB."
    WebTool.TLS -> "Connects, reads the certificate chain and tries each TLS version with a handshake. Nothing is sent to the site beyond the handshakes. It also works when the certificate is broken, which is when you need it."
    WebTool.DOMAIN -> "Asks rdap.org for the registration record of the registered domain. Some country domains do not offer this."
    WebTool.DNS -> "Looks the name up through Cloudflare's public resolver over HTTPS (Google's as a fallback)."
    WebTool.LINKS -> "Checks the links on the page, and the links on same-site pages it links to (one level, never deeper). At most 200 addresses, 6 at a time, 150 ms apart per host. robots.txt is respected for same-site pages."
    WebTool.SEO -> "Reads the page, robots.txt and the sitemap, then lists what to fix. It audits one page, not the whole site."
    WebTool.VITALS -> "Sends the address to Google PageSpeed Insights, which loads the page from Google's servers. This takes up to a minute."
    WebTool.CHANGE -> "Stores the page's visible text on this phone and compares it with the last stored version. Markup, scripts and styles are ignored. The last 5 versions are kept."
    WebTool.SHOTS -> "Loads the page in a built-in browser view on this screen and keeps a picture at phone and desktop width. Cookies and site data are deleted afterwards."
    WebTool.DNSSEC -> "DNS lookups only: CAA, DNSSEC, name servers, CNAME targets, wildcard. Zone transfer is not tested."
    WebTool.MAIL -> "DNS lookups for the registered domain: SPF (with its includes), DMARC, DKIM for the selectors below plus common ones, MTA-STS, TLS reporting, BIMI."
    WebTool.HEADERS -> "One GET request, then each security header is judged and the header line to add is shown."
    WebTool.PORTS -> "One TCP connection to each of ${Ports.LIST.size} common service ports on this one host: 8 at a time, 2 second limit, nothing sent. No ranges, no other hosts, never in the background."
    WebTool.PASSIVE -> Passive.DISCLAIMER
}

private fun copyText(context: Context, text: String): Boolean = try {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AD ONE report", text.take(200_000)))
    true
} catch (t: Throwable) {
    false
}

/** A tool on its own screen: for a saved site ([siteId]) with its address filled in, or for any address typed here. */
@Composable
fun WebToolScreen(tool: WebTool, siteId: String?, onBack: () -> Unit) {
    val vm = adViewModel { WebToolViewModel(WebAdminRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var input by rememberSaveable { mutableStateOf("") }
    var siteUrl by rememberSaveable { mutableStateOf("") }
    var selectors by rememberSaveable { mutableStateOf("") }
    var strategy by rememberSaveable { mutableStateOf("mobile") }
    var start by rememberSaveable { mutableStateOf("") }
    var stop by rememberSaveable { mutableStateOf("") }
    var ports by rememberSaveable { mutableStateOf("") }
    var prefilled by rememberSaveable { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(siteId) {
        if (siteId != null && !prefilled) {
            vm.site(siteId)?.site?.let { s ->
                input = s.url; siteUrl = s.url; selectors = s.dkimSelectors; start = s.changeStart; stop = s.changeStop; ports = s.expectedPorts.joinToString(", ")
            }
            prefilled = true
        }
    }
    LaunchedEffect(input) { vm.input(input) }

    // The run belongs to the saved site only while the address is still that site's address.
    fun siteIdFor(url: String): String? = siteId?.takeIf { siteUrl.isNotEmpty() && WebUrls.normalise(siteUrl) == url }

    ScreenScaffold(
        title = tool.title, onBack = onBack, snackbar = snackbar,
        actions = {
            val report = state.report
            if (report != null && tool != WebTool.SHOTS) {
                IconButton(onClick = {
                    val ok = copyText(context, report.plainText())
                    scope.launch { snackbar.showSnackbar(if (ok) "Report copied" else "Could not copy the report") }
                }, modifier = Modifier.testTag("web_copy_report")) { Icon(Icons.Filled.ContentCopy, contentDescription = "Copy report as text") }
            }
        },
    ) { padding ->
        if (tool == WebTool.SHOTS) {
            ShotsContent(padding, input, { input = it }, { url -> siteIdFor(url) })
            return@ScreenScaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            item(key = "form") {
                AdCard {
                    Text(toolNote(tool), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    Spacer(Modifier.height(10.dp))
                    TextInput(input, { input = it.trim(); inputError = null }, "Address", modifier = Modifier.testTag("web_tool_input"), error = inputError, keyboardType = KeyboardType.Uri, placeholder = "example.com", maxLength = 2000)
                    when (tool) {
                        WebTool.MAIL -> { Spacer(Modifier.height(8.dp)); TextInput(selectors, { selectors = it }, "DKIM selectors (optional, comma separated)", maxLength = 300) }
                        WebTool.VITALS -> { Spacer(Modifier.height(8.dp)); ChipRow(listOf("mobile", "desktop"), strategy, { strategy = it }, label = { if (it == "mobile") "Mobile" else "Desktop" }) }
                        WebTool.CHANGE -> {
                            Spacer(Modifier.height(8.dp))
                            TextInput(start, { start = it }, "Compare text after (optional)", maxLength = 200)
                            Spacer(Modifier.height(8.dp))
                            TextInput(stop, { stop = it }, "Stop before (optional)", maxLength = 200)
                        }
                        WebTool.PORTS -> { Spacer(Modifier.height(8.dp)); TextInput(ports, { ports = it }, "Expected open ports (optional, e.g. 80, 443)", maxLength = 120) }
                        else -> Unit
                    }
                    if (tool.authorised) {
                        SwitchRow(
                            "I own or am authorised to test this host", state.authorised, { vm.setAuthorised(it) }, modifier = Modifier.testTag("web_authorised"),
                            description = if (state.host.isEmpty()) "Enter the address first." else "${state.host} · remembered for this host. Testing servers you are not responsible for can be illegal.",
                            enabled = state.host.isNotEmpty() && !state.running,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (state.running) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2)
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(state.progress, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.weight(1f).testTag("web_tool_progress"))
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = vm::cancel, modifier = Modifier.testTag("web_tool_cancel")) { Text("Cancel") }
                        }
                    } else {
                        Button(
                            onClick = {
                                val url = WebUrls.normalise(input)
                                if (url == null) inputError = "Enter a web address such as example.com"
                                else vm.run(tool, ToolRequest(input = url, siteId = siteIdFor(url), dkimSelectors = selectors, strategy = strategy, changeStart = start, changeStop = stop, expectedPorts = Ports.parseBaseline(ports)))
                            },
                            enabled = !tool.authorised || state.authorised,
                            modifier = Modifier.fillMaxWidth().testTag("web_tool_run"),
                        ) { Text(if (state.report == null) "Run" else "Run again") }
                        if (tool.authorised && !state.authorised) Text("Tick the box above to enable this tool for the host.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            val error = state.error
            if (error != null) item(key = "error") {
                AdCard(Modifier.padding(top = 10.dp).testTag("web_tool_error")) {
                    Row(verticalAlignment = Alignment.Top) {
                        LevelIcon(Level.FAIL)
                        Spacer(Modifier.width(10.dp))
                        Text(error, style = MaterialTheme.typography.bodyMedium, color = AdColors.Text, modifier = Modifier.weight(1f))
                    }
                }
            }
            val report = state.report
            if (report != null) {
                item(key = "gap") { Spacer(Modifier.height(10.dp)) }
                reportItems(report)
            }
            item(key = "privacy") { Text(PRIVACY_LINE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 16.dp)) }
        }
    }
}
