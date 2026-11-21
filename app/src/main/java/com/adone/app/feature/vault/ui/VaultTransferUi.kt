package com.adone.app.feature.vault.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.feature.vault.domain.CsvMapping
import com.adone.app.feature.vault.domain.HealthReport
import com.adone.app.feature.vault.domain.PasswordHealth
import com.adone.app.feature.vault.domain.VaultImport
import com.adone.app.feature.vault.domain.VaultKinds

// ───────────────────────── password health ─────────────────────────

@Composable
internal fun PasswordHealthDialog(report: HealthReport, entries: List<VaultEntry>, onOpen: (String) -> Unit, onClose: () -> Unit) {
    val byId = remember(entries) { entries.associateBy { it.id } }
    FormDialog(title = "Password health", onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        Text(
            "Checked ${report.checked} login password(s) on this device. Nothing is sent anywhere.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        Row(Modifier.fillMaxWidth()) {
            StatTile("Reused", report.reusedCount.toString(), Modifier.weight(1f), valueColor = if (report.reused.isEmpty()) AdColors.Good else AdColors.Bad)
            Spacer(Modifier.width(8.dp))
            StatTile("Weak", report.weak.size.toString(), Modifier.weight(1f), valueColor = if (report.weak.isEmpty()) AdColors.Good else AdColors.Warn)
            Spacer(Modifier.width(8.dp))
            StatTile("Old", report.old.size.toString(), Modifier.weight(1f), valueColor = if (report.old.isEmpty()) AdColors.Good else AdColors.Warn)
        }
        if (report.checked == 0) {
            Text("There are no logins with a password yet.", color = AdColors.TextDim)
        } else if (report.allGood) {
            Text("No reused, weak or old passwords were found.", color = AdColors.Good)
        }
        if (report.reused.isNotEmpty()) {
            SectionHeader("Reused passwords")
            Text("These logins share a password. If one site leaks it, the others are open too. Give each its own.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            report.reused.forEachIndexed { i, group ->
                Text("Same password (${group.size} logins)", style = MaterialTheme.typography.labelMedium, color = AdColors.Bad, modifier = Modifier.padding(top = if (i == 0) 0.dp else 8.dp))
                group.forEach { id -> byId[id]?.let { HealthRow(it, onOpen) } }
            }
        }
        if (report.weak.isNotEmpty()) {
            SectionHeader("Weak passwords")
            Text("Short, or built from common words, runs like 123 or years. Use Generate in the item's form.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            report.weak.forEach { id -> byId[id]?.let { HealthRow(it, onOpen) } }
        }
        if (report.old.isNotEmpty()) {
            SectionHeader("Not changed for over a year")
            Text("Older than ${PasswordHealth.OLD_AFTER_DAYS} days. Worth changing for important accounts.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            report.old.forEach { id -> byId[id]?.let { HealthRow(it, onOpen) } }
        }
        if (report.unknownAge > 0) {
            Text(
                "${report.unknownAge} login(s) have no recorded change date (saved before this was tracked, or imported from a file without dates), " +
                    "so their age cannot be judged. The date is recorded from the next time you change the password.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        }
    }
}

@Composable
private fun HealthRow(entry: VaultEntry, onOpen: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "Open item") { onOpen(entry.id) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(categoryIcon(entry.category), contentDescription = null, tint = AdColors.Blue)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.payload.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.payload.username.isNotEmpty()) {
                Text(entry.payload.username, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ───────────────────────── import ─────────────────────────

@Composable
internal fun ImportIntroDialog(onChoose: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = "Import into the vault",
        text = "Supported files:\n" +
            "• Bitwarden — unencrypted .json (logins, cards, identities, notes, folders, custom fields, authenticator keys) or .csv\n" +
            "• Chrome, Edge, Brave — passwords .csv\n" +
            "• Firefox — logins .csv\n" +
            "• Any other .csv — you choose which column is what\n\n" +
            "The file is read into memory only and never copied. You see a preview before anything is saved. " +
            "Encrypted exports cannot be opened: export unencrypted, import here, then delete the file.\n\n" +
            "Choosing a file locks the vault while the file picker is open; unlock again to continue.",
        confirmLabel = "Choose file",
        destructive = false,
        onConfirm = onChoose,
        onDismiss = onDismiss,
    )
}

private const val NOT_IN_FILE = -1

@Composable
internal fun CsvMappingDialog(request: VaultCsvMappingRequest, onChange: (CsvMapping) -> Unit, onConfirm: () -> String?, onCancel: () -> Unit) {
    val m = request.mapping
    val columns = remember(request.rows) { request.rows.maxOf { it.size } }
    val header = request.rows.first()
    // Showing the first row helps to recognise the columns, but it shows real values: off until asked for. Not saved.
    var showSample by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val sampleRow = request.rows.getOrNull(if (m.hasHeader) 1 else 0)
    val options = listOf(NOT_IN_FILE) + (0 until columns)
    fun label(i: Int): String = when {
        i == NOT_IN_FILE -> "Not in the file"
        m.hasHeader && header.getOrNull(i)?.isNotBlank() == true -> "Column ${i + 1}: ${header[i].trim().take(30)}"
        else -> "Column ${i + 1}"
    }

    FormDialog(
        title = "Which column is what?",
        onDismiss = onCancel,
        onSave = { problem = onConfirm() },
        saveLabel = "Preview",
    ) {
        Text(
            "This CSV file is not in a layout AD ONE knows. It has $columns column(s) and ${request.rows.size} row(s). " +
                "Every row is imported as a login.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        SwitchRow("First row is a header", m.hasHeader, { onChange(m.copy(hasHeader = it)) }, description = "Turn off when the first row is already an entry")
        SwitchRow("Show the first entry", showSample, { showSample = it }, description = "Shows real values from the file, including the password")
        if (showSample && sampleRow != null) {
            sampleRow.forEachIndexed { i, v ->
                Text("Column ${i + 1}: ${v.take(60)}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        @Composable
        fun pick(name: String, current: Int?, set: (Int?) -> CsvMapping) {
            DropdownInput(name, options, current ?: NOT_IN_FILE, { onChange(set(it.takeIf { v -> v != NOT_IN_FILE })) }, optionLabel = { label(it) })
        }
        pick("Name / title", m.title) { m.copy(title = it) }
        pick("Website", m.url) { m.copy(url = it) }
        pick("Username", m.username) { m.copy(username = it) }
        pick("Password", m.password) { m.copy(password = it) }
        pick("Notes", m.notes) { m.copy(notes = it) }
        pick("Authenticator key", m.totp) { m.copy(totp = it) }
        pick("Folder", m.folder) { m.copy(folder = it) }
        problem?.let { Text(it, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall) }
    }
}

private const val PREVIEW_ROWS = 100

@Composable
internal fun ImportPreviewDialog(preview: VaultImportPreview, busy: Boolean, onImport: () -> Unit, onCancel: () -> Unit) {
    val newCount = preview.candidates.size - preview.duplicateCount
    FormDialog(
        title = "Import preview",
        onDismiss = onCancel,
        onSave = { if (newCount > 0) onImport() else onCancel() },
        saveLabel = when {
            busy -> "Importing…"
            newCount > 0 -> "Import $newCount"
            else -> "Close"
        },
    ) {
        Text(preview.source, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
        Text(
            "$newCount new item(s): " + VaultKinds.all.joinToString(", ") { "${preview.count(it)} ${VaultKinds.label(it).lowercase()}(s)" },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (preview.duplicateCount > 0) {
            Text("${preview.duplicateCount} already in the vault (or repeated in the file) — these are skipped.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
        }
        preview.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn) }
        if (preview.candidates.isEmpty()) Text("Nothing to import was found in the file.", color = AdColors.TextDim)
        preview.candidates.take(PREVIEW_ROWS).forEach { c ->
            val p = c.item.payload
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(categoryIcon(c.item.category), contentDescription = null, tint = if (c.duplicate) AdColors.TextDim else AdColors.Blue)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = listOf(VaultKinds.label(c.item.category), p.username, p.folder).filter { it.isNotEmpty() }.joinToString(" · ")
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    if (c.duplicate) "Duplicate" else "New",
                    style = MaterialTheme.typography.labelMedium, color = if (c.duplicate) AdColors.TextDim else AdColors.Good,
                )
            }
        }
        if (preview.candidates.size > PREVIEW_ROWS) {
            Text("…and ${preview.candidates.size - PREVIEW_ROWS} more", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        Text(
            "After importing, delete the unencrypted file you imported from.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}

// ───────────────────────── export ─────────────────────────

@Composable
internal fun ExportDialog(format: VaultExportFormat, onFormat: (VaultExportFormat) -> Unit, onContinue: () -> Unit, onDismiss: () -> Unit) {
    FormDialog(title = "Export vault", onDismiss = onDismiss, onSave = onContinue, saveLabel = "Choose where to save") {
        Text(
            "This file is NOT encrypted. Every password, card number and note in your vault will be readable by anyone who gets the file.",
            style = MaterialTheme.typography.bodyMedium, color = AdColors.Bad,
        )
        Text(
            "You do not need this for safekeeping: AD ONE's own encrypted backup (Settings → Backup, made while the vault is unlocked) " +
                "already covers the vault. Export only to move your items to another password manager, and delete the file afterwards.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        DropdownInput("File format", VaultExportFormat.entries.toList(), format, onFormat, optionLabel = { it.label })
        Text(
            when (format) {
                VaultExportFormat.BITWARDEN_JSON -> "Bitwarden-compatible JSON keeps everything: logins with all websites, authenticator keys, password history, cards, identities, notes, folders and custom fields."
                VaultExportFormat.CSV -> "CSV has one row per item. It does not keep password history or which custom fields were hidden. Open it in a text editor, not a spreadsheet: values are written exactly as stored."
            },
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        Text(
            "After you choose where to save, you will be asked to confirm it is you. Nothing is written before that.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}
