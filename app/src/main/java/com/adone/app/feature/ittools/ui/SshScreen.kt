package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Outcome
import com.adone.app.feature.ittools.data.ItNet
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.ItVault
import com.adone.app.feature.ittools.domain.MacTools
import com.adone.app.feature.ittools.domain.RemoteShortcut
import com.adone.app.feature.ittools.domain.SshConnection
import com.adone.app.feature.ittools.domain.SshErrors
import com.adone.app.feature.ittools.domain.SshTools
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Saved SSH connections and remote shortcuts. Both screens use it; each change is written to the encrypted
 * file at once. Nothing here can hold a password or a private key: the model has no field for one.
 */
internal class ItVaultViewModel(private val repo: ItRepository) : ViewModel() {
    /** Null while loading. */
    var vault by mutableStateOf<ItVault?>(null)
        private set
    var damaged by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    /** Id of the item whose port is being checked or that is being woken. */
    var checking by mutableStateOf<String?>(null)
        private set

    init { viewModelScope.launch { val l = repo.loadVault(); vault = l.vault; damaged = l.damaged } }

    private fun store(next: ItVault) {
        vault = next
        damaged = false
        viewModelScope.launch { if (!repo.saveVault(next)) notice = "The change could not be saved. Storage may be full." }
    }

    fun saveSsh(c: SshConnection) { val v = vault ?: return; store(v.copy(ssh = if (v.ssh.any { it.id == c.id }) v.ssh.map { if (it.id == c.id) c else it } else (v.ssh + c).take(SshTools.MAX_ITEMS))) }
    fun deleteSsh(id: String) { val v = vault ?: return; store(v.copy(ssh = v.ssh.filter { it.id != id })) }
    fun saveRemote(r: RemoteShortcut) { val v = vault ?: return; store(v.copy(remote = if (v.remote.any { it.id == r.id }) v.remote.map { if (it.id == r.id) r else it } else (v.remote + r).take(SshTools.MAX_ITEMS))) }
    fun deleteRemote(id: String) { val v = vault ?: return; store(v.copy(remote = v.remote.filter { it.id != id })) }

    fun importConfig(text: String) {
        val v = vault ?: return
        val found = SshTools.importConfig(text) { UUID.randomUUID().toString() }
        // The same name and host again is the same machine: skip it rather than pile up copies.
        val fresh = found.filter { n -> v.ssh.none { it.name == n.name && it.host == n.host } }
        if (found.isEmpty()) { notice = "No Host entries were found in that text."; return }
        store(v.copy(ssh = (v.ssh + fresh).take(SshTools.MAX_ITEMS)))
        notice = if (fresh.isEmpty()) "All ${found.size} hosts were already saved." else "Imported ${fresh.size} of ${found.size} hosts" + if (fresh.size < found.size) " (the others were already saved)." else "."
    }

    fun importFile(uri: Uri) = viewModelScope.launch {
        when (val r = repo.readText(uri, 1024 * 1024)) { is Outcome.Ok -> importConfig(r.value); is Outcome.Failed -> notice = r.message }
    }

    fun exportTo(uri: Uri) = viewModelScope.launch {
        notice = if (repo.write(uri, SshTools.exportConfig(vault?.ssh ?: emptyList()).toByteArray(Charsets.UTF_8))) "Exported" else "The file could not be written"
    }

    /** One TCP connection to host:port, on the button only. */
    fun checkPort(id: String, host: String, port: Int) {
        if (checking != null) return
        checking = id
        viewModelScope.launch {
            try { val r = ItNet.tcpCheck(host, port); notice = "$host:$port  ${r.message} (${r.millis} ms)" } finally { checking = null }
        }
    }

    fun wake(s: RemoteShortcut) {
        val mac = MacTools.parse(s.target)
        if (mac == null) { notice = "The saved MAC address is not valid. Edit the shortcut."; return }
        if (checking != null) return
        checking = s.id
        viewModelScope.launch {
            try {
                val port = if (s.port in 1..65535) s.port else 9
                notice = ItNet.wake(mac, s.broadcast.trim(), port) ?: "Magic packet sent to ${s.broadcast.trim()}:$port. The computer must have Wake-on-LAN switched on to react."
            } finally { checking = null }
        }
    }
}

@Composable
fun SshScreen(onBack: () -> Unit) {
    val vm = adViewModel { ItVaultViewModel(ItRepository(it)) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // an id, or "" for a new one
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var noApp by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }

    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importFile(uri) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> if (uri != null) vm.exportTo(uri) }
    fun noPicker() = notify("No file picker is available on this phone")

    val all = vm.vault?.ssh
    val shown = remember(all, query) {
        val q = query.trim().lowercase()
        (all ?: emptyList()).filter { c -> q.isEmpty() || c.name.lowercase().contains(q) || c.host.lowercase().contains(q) || c.user.lowercase().contains(q) || c.tags.any { it.lowercase().contains(q) } }.sortedBy { it.name.lowercase() }
    }
    val connect: (SshConnection) -> Unit = { c -> if (!context.itOpen(SshTools.uri(c))) noApp = c.id }

    ScreenScaffold(
        title = "SSH connections", onBack = onBack, snackbar = snackbar,
        actions = {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("it_ssh_menu")) { Icon(Icons.Filled.MoreVert, contentDescription = "Import and export") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Import an ssh config file") }, onClick = { menu = false; try { importer.launch(arrayOf("*/*")) } catch (e: ActivityNotFoundException) { noPicker() } })
                    DropdownMenuItem(text = { Text("Import from clipboard") }, onClick = { menu = false; context.itPaste(1_000_000)?.let { vm.importConfig(it) } ?: notify("The clipboard has no text") })
                    DropdownMenuItem(text = { Text("Export as ssh config file") }, onClick = { menu = false; if (all.isNullOrEmpty()) notify("There is nothing to export yet") else try { exporter.launch("config") } catch (e: ActivityNotFoundException) { noPicker() } })
                    DropdownMenuItem(text = { Text("Copy as ssh config") }, onClick = { menu = false; notify(if (all.isNullOrEmpty()) "There is nothing to copy yet" else context.itCopy(SshTools.exportConfig(all))) })
                }
            }
        },
        fab = { if (all != null) AddFab("Add connection") { editing = "" } },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().testTag("it_ssh_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
        ) {
            item(key = "head") {
                ItInput(query, { query = it }, "Search name, host, user or tag", tag = "it_ssh_input", maxLength = 60, mono = false, paste = false)
                ItNote(
                    "Tap a connection to open it in your SSH app (Termux, ConnectBot, JuiceSSH, Termius…). AD ONE has no SSH client of its own and never stores passwords or private keys.",
                    Modifier.padding(vertical = 8.dp),
                )
                if (vm.damaged) ItStatus("The saved connections could not be read (the phone's encryption key has changed). Adding one starts a new list.", Tone.WARN)
            }
            when {
                all == null -> item(key = "loading") { ShimmerBlock() }
                all.isEmpty() -> item(key = "empty") { EmptyState(Icons.Filled.Terminal, "No connections yet", "Add one, or import your ~/.ssh/config from the menu at the top.") }
                shown.isEmpty() -> item(key = "none") { ItNote("Nothing matches \"$query\".", Modifier.padding(16.dp)) }
                else -> items(shown, key = { it.id }) { c ->
                    ListRow(
                        title = c.name,
                        modifier = Modifier.enterStagger(shown.indexOf(c), key = c.id).testTag("it_ssh_row"),
                        subtitle = (if (c.user.isBlank()) "" else c.user + "@") + c.host + ":" + c.port + (if (c.jumpHost.isBlank()) "" else "  via " + c.jumpHost) + (if (c.tags.isEmpty()) "" else "\n" + c.tags.joinToString(" · ")),
                        leading = { Icon(Icons.Filled.Terminal, contentDescription = null, tint = AdColors.Blue) },
                        onClick = { connect(c) },
                        onEdit = { editing = c.id },
                        onDelete = { deleting = c.id },
                        extraMenu = listOf(
                            "Copy ssh command" to { notify(context.itCopy(SshTools.command(c))) },
                            (if (vm.checking == c.id) "Checking port…" else "Check port ${c.port}") to { vm.checkPort(c.id, c.host, c.port) },
                        ),
                    )
                }
            }
        }
    }

    val current = all?.firstOrNull { it.id == editing }
    if (editing != null && all != null && (editing == "" || current != null)) SshForm(current, onDismiss = { editing = null }, onSave = { vm.saveSsh(it); editing = null })
    all?.firstOrNull { it.id == deleting }?.let { c ->
        ConfirmDialog("Delete connection?", "\"${c.name}\" will be removed from AD ONE. Nothing changes on the server.", onConfirm = { vm.deleteSsh(c.id); deleting = null }, onDismiss = { deleting = null })
    }
    all?.firstOrNull { it.id == noApp }?.let { c ->
        AlertDialog(
            onDismissRequest = { noApp = null },
            modifier = Modifier.tagsAsIds(),
            containerColor = AdColors.Surface2,
            title = { Text("No SSH app found") },
            text = { Text("No app on this phone opens ssh:// links. Install an SSH app such as Termux, ConnectBot, JuiceSSH or Termius, or copy the command and run it in a terminal:\n\n" + SshTools.command(c)) },
            confirmButton = { TextButton(onClick = { notify(context.itCopy(SshTools.command(c))); noApp = null }, modifier = Modifier.testTag("it_ssh_copy")) { Text("Copy command") } },
            dismissButton = { TextButton(onClick = { noApp = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun SshForm(existing: SshConnection?, onDismiss: () -> Unit, onSave: (SshConnection) -> Unit) {
    val k = existing?.id ?: "new"
    var name by rememberSaveable(k) { mutableStateOf(existing?.name ?: "") }
    var host by rememberSaveable(k) { mutableStateOf(existing?.host ?: "") }
    var port by rememberSaveable(k) { mutableStateOf((existing?.port ?: 22).toString()) }
    var user by rememberSaveable(k) { mutableStateOf(existing?.user ?: "") }
    var keyNote by rememberSaveable(k) { mutableStateOf(existing?.keyNote ?: "") }
    var tags by rememberSaveable(k) { mutableStateOf(existing?.tags?.joinToString(", ") ?: "") }
    var jump by rememberSaveable(k) { mutableStateOf(existing?.jumpHost ?: "") }
    var notes by rememberSaveable(k) { mutableStateOf(existing?.notes ?: "") }
    var errors by remember { mutableStateOf(SshErrors()) }
    FormDialog(
        title = if (existing == null) "Add connection" else "Edit connection", onDismiss = onDismiss,
        onSave = {
            errors = SshTools.validate(name, host, port, user, jump)
            if (errors.ok) onSave(
                SshConnection(
                    existing?.id ?: UUID.randomUUID().toString(), name.trim(), host.trim(), port.trim().toInt(), user.trim(), keyNote.trim().take(200),
                    tags.split(',').map { it.trim().take(30) }.filter { it.isNotEmpty() }.distinct().take(10), jump.trim(), notes.trim().take(SshTools.MAX_NOTES),
                ),
            )
        },
    ) {
        ItInput(name, { name = it }, "Name", tag = "it_ssh_name", maxLength = SshTools.MAX_NAME, mono = false, error = errors.name, paste = false)
        ItInput(host, { host = it.trim() }, "Host name or IP address", tag = "it_ssh_host", maxLength = 253, error = errors.host, keyboardType = KeyboardType.Uri)
        ItInput(port, { v -> if (v.all { it.isDigit() }) port = v }, "Port", tag = "it_ssh_port", maxLength = 5, error = errors.port, keyboardType = KeyboardType.Number, paste = false)
        ItInput(user, { user = it.trim() }, "User (optional)", tag = "it_ssh_user", maxLength = 64, error = errors.user, paste = false)
        ItInput(keyNote, { keyNote = it }, "Key file note (optional)", maxLength = 200, placeholder = "~/.ssh/id_ed25519", paste = false)
        ItInput(jump, { jump = it.trim() }, "Jump host (optional)", maxLength = 200, error = errors.jump, placeholder = "user@bastion:22", paste = false)
        ItInput(tags, { tags = it }, "Tags, separated by commas", maxLength = 200, mono = false, paste = false)
        ItInput(notes, { notes = it }, "Notes", lines = 2, maxLength = SshTools.MAX_NOTES, mono = false, paste = false)
        ItNote("There is deliberately no password or key field. The key note only reminds you which key file the server expects.")
    }
}
