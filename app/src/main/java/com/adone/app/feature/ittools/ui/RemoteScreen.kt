package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.adViewModel
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.HostRules
import com.adone.app.feature.ittools.domain.RemoteErrors
import com.adone.app.feature.ittools.domain.RemoteKind
import com.adone.app.feature.ittools.domain.RemoteShortcut
import com.adone.app.feature.ittools.domain.RemoteTools
import java.util.UUID

private fun kindIcon(kind: RemoteKind): ImageVector = when (kind) {
    RemoteKind.RDP -> Icons.Filled.DesktopWindows
    RemoteKind.VNC, RemoteKind.ANYDESK, RemoteKind.TEAMVIEWER, RemoteKind.RUSTDESK -> Icons.Filled.ScreenShare
    RemoteKind.WEB -> Icons.Filled.Language
    RemoteKind.SFTP, RemoteKind.FTP -> Icons.Filled.Folder
    RemoteKind.TELNET -> Icons.Filled.Terminal
    RemoteKind.WOL -> Icons.Filled.PowerSettingsNew
}

@Composable
fun RemoteScreen(onBack: () -> Unit) {
    val vm = adViewModel { ItVaultViewModel(ItRepository(it)) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    val all = vm.vault?.remote
    val groups = remember(all, query) {
        val q = query.trim().lowercase()
        (all ?: emptyList())
            .filter { s -> q.isEmpty() || s.name.lowercase().contains(q) || s.host.lowercase().contains(q) || s.target.lowercase().contains(q) || s.group.lowercase().contains(q) || s.kind.label.lowercase().contains(q) }
            .sortedBy { it.name.lowercase() }
            .groupBy { it.group.ifBlank { it.kind.label } }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
    }

    // Every hand-off is an ACTION_VIEW to another app; when none can take it, the user is told and nothing else happens.
    val open: (RemoteShortcut) -> Unit = { s ->
        when {
            s.kind == RemoteKind.WOL -> vm.wake(s)
            s.kind.isIdBased -> {
                val copied = context.itCopy(s.target.filterNot { it == ' ' })
                val launch = RemoteTools.packageOf(s.kind)?.let { context.packageManager.getLaunchIntentForPackage(it) }
                if (launch == null) notify("${s.kind.label} is not installed. The ID was copied: $copied")
                else { context.itLaunch(launch, notify); notify("ID copied. Paste it in ${s.kind.label}.") }
            }
            else -> {
                val uri = RemoteTools.uri(s)
                if (uri == null) notify("This shortcut is incomplete. Edit it.")
                else if (!context.itOpen(uri)) notify("No app on this phone can open ${s.kind.label} links. The address was copied: " + context.itCopy(uri))
            }
        }
    }

    ScreenScaffold(title = "Remote admin", onBack = onBack, snackbar = snackbar, fab = { if (all != null) AddFab("Add shortcut") { editing = "" } }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().testTag("it_remote_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
        ) {
            item(key = "head") {
                ItInput(query, { query = it }, "Search", tag = "it_remote_input", maxLength = 60, mono = false, paste = false)
                ItNote(
                    "Launchers for Remote Desktop, VNC, web consoles, SFTP, Telnet, AnyDesk / TeamViewer / RustDesk and Wake-on-LAN. Tapping one hands the address to the matching app on this phone; AD ONE does not connect itself and stores no passwords.",
                    Modifier.padding(vertical = 8.dp),
                )
                if (vm.damaged) ItStatus("The saved shortcuts could not be read (the phone's encryption key has changed). Adding one starts a new list.", Tone.WARN)
            }
            when {
                all == null -> item(key = "loading") { ShimmerBlock() }
                all.isEmpty() -> item(key = "empty") { EmptyState(Icons.Filled.SettingsRemote, "No shortcuts yet", "Add your router, NAS, servers or the PCs you wake up remotely.") }
                groups.isEmpty() -> item(key = "none") { ItNote("Nothing matches \"$query\".", Modifier.padding(16.dp)) }
                else -> groups.forEach { (group, list) ->
                    item(key = "g_$group") { SectionHeader(group) }
                    items(list, key = { it.id }) { s ->
                        ListRow(
                            title = s.name,
                            modifier = Modifier.testTag("it_remote_row"),
                            subtitle = s.kind.label + " · " + RemoteTools.summary(s) + if (vm.checking == s.id) "  · working…" else "",
                            leading = { Icon(kindIcon(s.kind), contentDescription = null, tint = AdColors.Blue) },
                            onClick = { open(s) },
                            onEdit = { editing = s.id },
                            onDelete = { deleting = s.id },
                            extraMenu = listOfNotNull(
                                (if (s.kind.isIdBased) "Copy ID" else if (s.kind == RemoteKind.WOL) "Copy MAC address" else "Copy address") to { notify(context.itCopy(RemoteTools.uri(s) ?: s.target.trim())) },
                                if (s.kind.needsHost) ("Check port" to { vm.checkPort(s.id, s.host, if (HostRules.validPort(s.port)) s.port else s.kind.defaultPort) }) else null,
                            ),
                        )
                    }
                }
            }
        }
    }

    val current = all?.firstOrNull { it.id == editing }
    if (editing != null && all != null && (editing == "" || current != null)) RemoteForm(current, onDismiss = { editing = null }, onSave = { vm.saveRemote(it); editing = null })
    all?.firstOrNull { it.id == deleting }?.let { s ->
        ConfirmDialog("Delete shortcut?", "\"${s.name}\" will be removed from AD ONE. Nothing changes on the other machine.", onConfirm = { vm.deleteRemote(s.id); deleting = null }, onDismiss = { deleting = null })
    }
}

@Composable
private fun RemoteForm(existing: RemoteShortcut?, onDismiss: () -> Unit, onSave: (RemoteShortcut) -> Unit) {
    val k = existing?.id ?: "new"
    var kindName by rememberSaveable(k) { mutableStateOf((existing?.kind ?: RemoteKind.RDP).name) }
    val kind = RemoteKind.entries.firstOrNull { it.name == kindName } ?: RemoteKind.RDP
    var name by rememberSaveable(k) { mutableStateOf(existing?.name ?: "") }
    var host by rememberSaveable(k) { mutableStateOf(existing?.host ?: "") }
    var port by rememberSaveable(k) { mutableStateOf(existing?.port?.takeIf { it > 0 }?.toString() ?: "") }
    var user by rememberSaveable(k) { mutableStateOf(existing?.user ?: "") }
    var target by rememberSaveable(k) { mutableStateOf(existing?.target ?: "") }
    var broadcast by rememberSaveable(k) { mutableStateOf(existing?.broadcast ?: "255.255.255.255") }
    var group by rememberSaveable(k) { mutableStateOf(existing?.group ?: "") }
    var notes by rememberSaveable(k) { mutableStateOf(existing?.notes ?: "") }
    var errors by remember { mutableStateOf(RemoteErrors()) }
    val usesPort = kind.needsHost || kind == RemoteKind.WOL
    FormDialog(
        title = if (existing == null) "Add shortcut" else "Edit shortcut", onDismiss = onDismiss,
        onSave = {
            val portText = if (usesPort) port.ifBlank { kind.defaultPort.toString() } else ""
            errors = RemoteTools.validate(kind, name, host, portText, user, target, broadcast)
            if (errors.ok) onSave(
                RemoteShortcut(
                    existing?.id ?: UUID.randomUUID().toString(), name.trim(), kind, if (kind.needsHost) host.trim() else "", portText.toIntOrNull() ?: 0,
                    user.trim(), target.trim(), broadcast.trim().ifEmpty { "255.255.255.255" }, group.trim().take(40), notes.trim().take(1000),
                ),
            )
        },
    ) {
        DropdownInput("Kind", RemoteKind.entries.toList(), kind, { kindName = it.name; errors = RemoteErrors() }, optionLabel = { it.label })
        ItInput(name, { name = it }, "Name", tag = "it_remote_name", maxLength = 60, mono = false, error = errors.name, paste = false)
        if (kind.needsHost) ItInput(host, { host = it.trim() }, "Host name or IP address", tag = "it_remote_host", maxLength = 253, error = errors.host, keyboardType = KeyboardType.Uri)
        RemoteTools.targetLabel(kind)?.let { label ->
            ItInput(target, { target = it }, label, tag = "it_remote_target", maxLength = 500, error = errors.target, keyboardType = if (kind == RemoteKind.WEB) KeyboardType.Uri else KeyboardType.Text,
                placeholder = when (kind) { RemoteKind.WEB -> "https://nas.lan:5001"; RemoteKind.WOL -> "00:11:22:33:44:55"; RemoteKind.SFTP, RemoteKind.FTP -> "/var/www"; else -> "123 456 789" })
        }
        if (kind == RemoteKind.WOL) ItInput(broadcast, { broadcast = it.trim() }, "Broadcast address", tag = "it_remote_broadcast", maxLength = 15, error = errors.broadcast, keyboardType = KeyboardType.Decimal, placeholder = "192.168.1.255", paste = false)
        if (usesPort) ItInput(port, { v -> if (v.all { it.isDigit() }) port = v }, "Port (default ${kind.defaultPort})", tag = "it_remote_port", maxLength = 5, error = errors.port, keyboardType = KeyboardType.Number, paste = false)
        if (kind.needsHost && kind != RemoteKind.VNC && kind != RemoteKind.TELNET) ItInput(user, { user = it.trim() }, "User (optional)", tag = "it_remote_user", maxLength = 64, error = errors.user, paste = false)
        ItInput(group, { group = it }, "Group (optional)", maxLength = 40, mono = false, placeholder = "Office, Home, Client A", paste = false)
        ItInput(notes, { notes = it }, "Notes", lines = 2, maxLength = 1000, mono = false, paste = false)
        when (kind) {
            RemoteKind.WOL -> ItNote("Sends a magic packet over Wi-Fi to the broadcast address of the computer's network (usually the network address ending in .255). Ports 9 and 7 are the usual ones.")
            RemoteKind.RDP -> ItNote("Opens Microsoft's Remote Desktop / Windows App (or another app that takes rdp:// links). You sign in there.")
            RemoteKind.ANYDESK, RemoteKind.TEAMVIEWER, RemoteKind.RUSTDESK -> ItNote("Tapping the shortcut copies the ID and opens ${kind.label} if it is installed.")
            else -> Unit
        }
    }
}
