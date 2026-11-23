package com.adone.app.feature.expiry.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.expiry.data.ExpiryRepository
import com.adone.app.feature.expiry.domain.ExpiryForm
import com.adone.app.feature.expiry.domain.ExpiryFormErrors
import com.adone.app.feature.expiry.domain.ExpiryGroup
import com.adone.app.feature.expiry.domain.ExpiryInput
import com.adone.app.feature.expiry.domain.ExpiryItem
import com.adone.app.feature.expiry.domain.ExpiryKind
import com.adone.app.feature.expiry.domain.ExpiryRow
import com.adone.app.feature.expiry.domain.ExpiryRules

/** [onOpen] navigates to a route of another feature and returns false when that route does not exist. */
@Composable
fun ExpiryScreen(onBack: () -> Unit, onOpen: (String) -> Boolean) {
    val vm = adViewModel { ExpiryViewModel(ExpiryRepository(it)) }
    val state by vm.state.collectState()
    val message by vm.message.collectState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }
    // Coming back from another feature: its dates may have changed.
    LaunchedEffect(Unit) { vm.refresh() }

    // Dialog state survives rotation by keeping only ids / flags in rememberSaveable.
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "Expiring soon",
        onBack = onBack,
        fab = { AddFab("New entry") { showCreate = true } },
        snackbar = snackbar,
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            state.groups.isEmpty() -> EmptyState(
                Icons.Filled.CalendarMonth, "Nothing to renew yet",
                "Add your insurance, licence, passport, PUC certificate, warranties and memberships. Vehicle documents and other dates from the app appear here by themselves.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().testTag("expiry_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(
                            "Expired", state.expiredCount.toString(), Modifier.weight(1f).testTag("expiry_expired_count"),
                            valueColor = if (state.expiredCount > 0) AdColors.Bad else AdColors.Text,
                        )
                        StatTile(
                            "Within 30 days", state.within30Count.toString(), Modifier.weight(1f).testTag("expiry_soon_count"),
                            valueColor = if (state.within30Count > 0) AdColors.Warn else AdColors.Text,
                        )
                    }
                }
                state.groups.forEach { (group, rows) ->
                    item(key = "header_${group.name}") { SectionHeader(group.label) }
                    items(rows, key = { it.key }) { row ->
                        val own = row.ownId?.let { id -> state.items.firstOrNull { it.id == id } }
                        ExpiryListRow(
                            row, group, state.today,
                            onClick = {
                                val route = row.route
                                if (own != null) detailId = own.id
                                else if (route != null && !onOpen(route)) vm.say("That part of the app is not available.")
                            },
                            onEdit = if (own != null) ({ editingId = own.id }) else null,
                            onDelete = if (own != null) ({ deletingId = own.id }) else null,
                            onRenew = if (own != null) ({ vm.renew(own) }) else null,
                        )
                    }
                }
            }
        }
    }

    if (showCreate) ExpiryFormDialog(null, vm, onClose = { showCreate = false })
    state.items.firstOrNull { it.id == editingId }?.let { ExpiryFormDialog(it, vm, onClose = { editingId = null }) }
    state.items.firstOrNull { it.id == detailId }?.let { ExpiryDetail(it, state.today, onClose = { detailId = null }) }
    state.items.firstOrNull { it.id == deletingId }?.let { item ->
        ConfirmDialog(
            title = "Delete entry?",
            text = "\"${item.title}\" and its reminder will be deleted.",
            onConfirm = { vm.delete(item); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun groupColor(group: ExpiryGroup): Color = when (group) {
    ExpiryGroup.EXPIRED -> AdColors.Bad
    ExpiryGroup.WITHIN_30 -> AdColors.Warn
    ExpiryGroup.WITHIN_90 -> AdColors.Blue
    ExpiryGroup.LATER -> AdColors.Good
}

@Composable
private fun ExpiryListRow(
    row: ExpiryRow, group: ExpiryGroup, today: Long,
    onClick: () -> Unit, onEdit: (() -> Unit)?, onDelete: (() -> Unit)?, onRenew: (() -> Unit)?,
) {
    val parts = listOf(
        "${ExpiryRules.daysText(row.date, today)} (${Dates.formatDate(row.date)})", row.detail,
        if (row.from.isEmpty()) "" else "From ${row.from}",
    )
    ListRow(
        title = row.title,
        subtitle = parts.filter { it.isNotBlank() }.joinToString(" · "),
        modifier = Modifier.testTag("expiry_row_${row.title}"),
        // The dot repeats what the section heading and subtitle say, so the state never depends on colour alone.
        leading = { Box(Modifier.size(12.dp).clip(CircleShape).background(groupColor(group))) },
        onClick = onClick, onEdit = onEdit, onDelete = onDelete,
        extraMenu = if (onRenew != null) listOf("Renewed for 1 year" to onRenew) else emptyList(),
    )
}

@Composable
private fun ExpiryFormDialog(existing: ExpiryItem?, vm: ExpiryViewModel, onClose: () -> Unit) {
    val start = remember(existing?.id) { existing?.let { ExpiryForm.inputOf(it) } ?: ExpiryInput() }
    var title by rememberSaveable { mutableStateOf(start.title) }
    var kind by rememberSaveable { mutableStateOf(start.kind) }
    var date by rememberSaveable { mutableStateOf(start.date) }
    var reference by rememberSaveable { mutableStateOf(start.reference) }
    var notes by rememberSaveable { mutableStateOf(start.notes) }
    var remind by rememberSaveable { mutableStateOf(start.remind) }
    var remindDays by rememberSaveable { mutableStateOf(start.remindDays) }
    var errors by remember { mutableStateOf(ExpiryFormErrors()) }

    FormDialog(
        title = if (existing == null) "New entry" else "Edit entry",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, ExpiryInput(title, kind, date, reference, notes, remind, remindDays))
            if (errors.ok) onClose()
        },
    ) {
        DropdownInput("Kind", ExpiryKind.all, kind, { kind = it })
        TextInput(title, { title = it }, "Name", error = errors.title, maxLength = ExpiryRules.MAX_TITLE, placeholder = "e.g. Health insurance, Passport")
        DateInput("Expiry date", date, { date = it }, error = errors.date)
        TextInput(reference, { reference = it }, "Reference number", maxLength = ExpiryRules.MAX_REFERENCE, placeholder = "Optional: policy or document number")
        SwitchRow("Remind me", remind, { remind = it })
        if (remind) NumberInput(remindDays, { remindDays = it }, "Days before expiry", error = errors.remindDays)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = ExpiryRules.MAX_NOTES)
        errors.general?.let { Text(it, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("expiry_form_error")) }
    }
}

@Composable
private fun ExpiryDetail(item: ExpiryItem, today: Long, onClose: () -> Unit) {
    FormDialog(title = item.title, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        Text("${ExpiryRules.daysText(item.date, today)} (${Dates.formatDate(item.date)})", style = MaterialTheme.typography.bodyLarge)
        val facts = listOf(
            item.kind,
            if (item.reference.isBlank()) "" else "Reference number: ${item.reference}",
            when {
                item.remindDays < 0 -> "No reminder"
                item.remindDays == 0 -> "Reminder on the expiry date"
                else -> "Reminder ${item.remindDays} days before"
            },
        ).filter { it.isNotEmpty() }
        Text(facts.joinToString("\n"), color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium)
        if (item.notes.isNotBlank()) Text(item.notes, style = MaterialTheme.typography.bodyMedium)
    }
}
