package com.adone.app.feature.reading.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.core.util.Dates
import com.adone.app.feature.reading.domain.PackInfo
import com.adone.app.feature.reading.domain.PackOrigin
import com.adone.app.feature.reading.domain.ReadingText
import com.adone.app.feature.reading.domain.UpdateChoice
import com.adone.app.feature.reading.domain.UpdateResult

/** Where the books come from, and the reader's choices about packs, updates, covers and today's five. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadingLibraryScreen(vm: ReadingViewModel, onBack: () -> Unit) {
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    ReadingMessages(vm, state.message, snackbar)
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.pickPack(uri) }

    ScreenScaffold(title = "Library and updates", onBack = onBack, snackbar = snackbar) { padding ->
        if (state.loading) { CenterMessage("Opening the library…"); return@ScreenScaffold }
        state.error?.let { CenterMessage(it); return@ScreenScaffold }
        val library = state.library
        val shown = state.packs.filter { !it.superseded || it.removable }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        ) {
            item(key = "summary") {
                Text(
                    "${ReadingText.books(library.books.size)} · ${ReadingText.ideas(library.cards.size)} · " +
                        "${ReadingText.packs(state.packs.count { !it.superseded })} in use",
                    style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                )
            }
            if (state.problems.isNotEmpty()) item(key = "problems") {
                Column(Modifier.testTag("reading_problems_list")) {
                    state.problems.forEach { problem ->
                        ListRow(
                            title = problem,
                            leading = { Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = AdColors.Warn) },
                        )
                    }
                }
            }

            // ── Packs ──
            item(key = "packsHeader") { SectionHeader("Book packs") }
            item(key = "add") {
                OutlinedButton(
                    onClick = {
                        try {
                            picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                        } catch (e: ActivityNotFoundException) {
                            vm.say("No file picker is available on this phone")
                        }
                    },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().testTag("reading_add_pack"),
                ) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.FileOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Add a pack from a file")
                }
                Text(
                    "A pack is a .json file of books (at most 5 MB). It is checked in full before anything is added, and stays on this phone.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                )
            }
            items(shown, key = { "k:${it.name}:${it.origin}:${it.version}" }) { pack ->
                ListRow(
                    title = pack.title,
                    subtitle = packLine(pack),
                    modifier = Modifier.testTag("reading_pack_${pack.name}"),
                    leading = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null, tint = if (pack.superseded) AdColors.TextDim else AdColors.Blue) },
                    onDelete = if (pack.removable) ({ removing = pack.name }) else null,
                )
            }
            items(state.damaged, key = { "d:$it" }) { name ->
                ListRow(
                    title = name,
                    subtitle = "This pack file is damaged and is not used. Remove it, then add it again.",
                    leading = { Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = AdColors.Warn) },
                    onDelete = { removing = name },
                )
            }

            // ── Updates ──
            item(key = "updatesHeader") { SectionHeader("New books") }
            item(key = "updates") {
                AdCard {
                    SwitchRow(
                        "Get new books automatically", state.updates == UpdateChoice.ON, { vm.setUpdates(it) },
                        description = "Once a week, on Wi-Fi, when the battery is not low. $UPDATES_PRIVACY",
                    )
                    OutlinedButton(
                        onClick = { vm.checkNow() }, enabled = !state.checking,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("reading_check_now"),
                    ) {
                        if (state.checking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Filled.Sync, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.checking) "Checking…" else "Check now")
                    }
                    Text(
                        statusLine(state.lastChecked, state.lastResult),
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        modifier = Modifier.padding(top = 6.dp).testTag("reading_update_status").semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }

            // ── Covers ──
            item(key = "coversHeader") { SectionHeader("Covers") }
            item(key = "covers") {
                AdCard {
                    SwitchRow(
                        "Show real covers", state.realCovers, { vm.setRealCovers(it) },
                        description = "Covers come from Open Library. To find one, the book's title and author are sent to openlibrary.org " +
                            "for each book you look at. When this is off, AD ONE draws every cover itself and nothing is sent.",
                    )
                }
            }

            // ── Today's five ──
            item(key = "preferHeader") { SectionHeader("Today's five") }
            item(key = "prefer") {
                AdCard {
                    Text(
                        if (state.preferred.isEmpty()) "Ideas are drawn from the whole library. Choose shelves to draw from those first."
                        else "Ideas are drawn from the shelves chosen below. Once you have read all of them, the whole library is used again.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("reading_prefer"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        library.shelves.forEach { shelf ->
                            val selected = shelf.key in state.preferred
                            FilterChip(
                                selected = selected,
                                onClick = { vm.setPreferred(if (selected) state.preferred - shelf.key else state.preferred + shelf.key) },
                                label = { Text("${shelf.name} (${library.inCategory(shelf.key).size})") },
                                leadingIcon = if (selected) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                                colors = selectedChipColors(),
                                modifier = Modifier.testTag("reading_prefer_${shelf.key}"),
                            )
                        }
                    }
                    if (state.preferred.isNotEmpty()) TextButton(onClick = { vm.setPreferred(emptySet()) }) { Text("Use the whole library") }
                }
            }
        }
    }

    removing?.let { name ->
        val title = state.packs.firstOrNull { it.name == name && it.removable }?.title ?: name
        ConfirmDialog(
            title = "Remove this pack?",
            text = "\"$title\" will be removed from this phone. Your read marks, streak and saved ideas are kept. " +
                "If the app itself came with this pack, its own copy is used again.",
            confirmLabel = "Remove",
            onConfirm = { vm.removePack(name); removing = null },
            onDismiss = { removing = null },
        )
    }

    state.pending?.let { pending ->
        val p = pending.preview
        ConfirmDialog(
            title = "Add this pack?",
            text = buildString {
                append("\"${p.title}\", version ${p.version}\n")
                append("${ReadingText.books(p.books)} · ${ReadingText.ideas(p.cards)}\n")
                append(if (p.newBooks == 0) "All of these books are already in your library." else "${ReadingText.books(p.newBooks)} new to your library.")
                if (p.currentVersion > 0) append("\nIt replaces version ${p.currentVersion} of this pack.")
            },
            confirmLabel = "Add",
            destructive = false,
            onConfirm = { vm.confirmPack() },
            onDismiss = { vm.cancelPack() },
        )
    }

    state.refused?.let { reasons ->
        AlertDialog(
            onDismissRequest = { vm.refusedShown() },
            containerColor = AdColors.Surface2,
            title = { Text("This pack cannot be added") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text("Nothing was changed. What the check found:", style = MaterialTheme.typography.bodyMedium)
                    reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = { vm.refusedShown() }, modifier = Modifier.testTag("dialog_confirm")) { Text("OK") } },
        )
    }
}

private fun packLine(pack: PackInfo): String {
    val origin = if (pack.origin == PackOrigin.BUNDLED) "came with the app" else "added on this phone"
    if (pack.superseded) return "Version ${pack.version} · $origin · not used, the app has the same or a newer version"
    val left = if (pack.dropped > 0) " · ${pack.dropped} already in your library" else ""
    return "Version ${pack.version} · $origin · ${ReadingText.books(pack.books)}$left"
}

private fun statusLine(at: Long, result: UpdateResult): String =
    if (at <= 0 || result == UpdateResult.NEVER) "Not checked yet" else "Last checked ${Dates.formatDateTime(at)} · ${result.text}"
