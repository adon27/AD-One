package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.enterStagger

/** The tools of the hub. [slug] is the route segment ("ittools/<slug>") and the middle part of every test tag. */
internal enum class ItTool(val slug: String, val title: String, val tagline: String, val keywords: String, val icon: ImageVector, val online: Boolean = false) {
    IP("ip", "IP & MAC lookup", "Classify, convert, find the vendor", "ipv4 ipv6 address subnet private public cgnat oui vendor reverse arpa asn isp", Icons.Filled.Lan),
    DNS("dns", "DNS diagnostics", "Compare Cloudflare, Google and this phone", "lookup a aaaa mx txt ns cname soa ptr resolver propagation doh", Icons.Filled.Dns, online = true),
    HASH("hash", "File hash", "MD5, SHA-1, SHA-256, SHA-512, CRC32", "checksum verify digest hmac integrity download", Icons.Filled.Fingerprint),
    PASSWORD("password", "Password generator", "Random, passphrase or PIN", "secure random entropy strength diceware secret", Icons.Filled.Password),
    QR("qr", "QR generator", "Wi-Fi, link, contact, UPI and more", "qrcode wifi vcard url sms email geo upi barcode", Icons.Filled.QrCode2),
    JSON("json", "JSON formatter", "Pretty-print, validate, tree, extract", "format minify beautify validate sort keys path escape", Icons.Filled.DataObject),
    BASE64("base64", "Base64, URL & hex", "Encode and decode text and files", "encode decode urlsafe percent hexdump binary", Icons.Filled.SwapHoriz),
    JWT("jwt", "JWT decoder", "Read claims, check the signature", "token bearer jws oauth oidc claims expiry hs256 rs256", Icons.Filled.VpnKey),
    REGEX("regex", "Regex tester", "Live matches, groups, replace", "regular expression pattern match replace split cheat sheet", Icons.Filled.FindInPage),
    LOG("log", "Log analyser", "Levels, timeline, top messages", "syslog apache nginx logcat error warn filter access", Icons.Filled.Analytics),
    TIME("time", "Date & timestamp", "Unix, FILETIME, Excel, cron", "epoch unix utc timezone iso ldap ticks cron schedule duration", Icons.Filled.Schedule),
    SSH("ssh", "SSH connections", "Saved hosts, opens your SSH app", "terminal shell putty termux connectbot server port config", Icons.Filled.Terminal),
    REMOTE("remote", "Remote admin", "RDP, VNC, web consoles, Wake-on-LAN", "rdp vnc sftp ftp telnet anydesk teamviewer rustdesk wol router nas ilo proxmox", Icons.Filled.SettingsRemote);

    val route: String get() = "ittools/$slug"
}

/** Hub of the IT Toolbox: a searchable grid; each card opens one tool. */
@Composable
fun ItHubScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(query) {
        val words = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
        ItTool.entries.filter { t -> words.all { w -> t.title.lowercase().contains(w) || t.tagline.lowercase().contains(w) || t.keywords.contains(w) } }
    }
    ScreenScaffold(title = "IT Toolbox", onBack = onBack) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(156.dp),
            modifier = Modifier.fillMaxSize().testTag("it_hub"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { if (it.length <= 40) query = it },
                        placeholder = { Text("Search tools") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = AdColors.TextDim) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().testTag("it_search"),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Everyday troubleshooting tools. They work on this phone without the internet, except where a button is marked ONLINE.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
            if (shown.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(Icons.Filled.SearchOff, "No tool matches", "Try a shorter word, for example \"hash\" or \"dns\".")
            }
            itemsIndexed(shown, key = { _, t -> t.slug }) { index, tool ->
                AdCard(
                    // animateItem: cards glide to their new place while the search narrows the grid.
                    modifier = Modifier.animateItem().enterStagger(index, key = tool.slug).heightIn(min = 132.dp).testTag("it_card_${tool.slug}"),
                    onClick = { onOpen(tool.route) },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(AdColors.Blue.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(tool.icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(24.dp)) }
                        Spacer(Modifier.weight(1f))
                        if (tool.online) OnlineBadge()
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(tool.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(tool.tagline, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
