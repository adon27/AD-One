package com.adone.app.feature.relationships.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Interaction
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.relationships.data.RelationshipsRepository
import com.adone.app.feature.relationships.domain.PeopleRules
import kotlinx.coroutines.launch

/** Starts an external app; returns false instead of crashing when no app can handle the intent. */
private fun launchExternal(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

@Composable
fun PersonDetailScreen(personId: String, onBack: () -> Unit) {
    val vm = adViewModel(key = "person:$personId") { PersonDetailViewModel(RelationshipsRepository(it), personId) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var editPerson by rememberSaveable { mutableStateOf(false) }
    var deletePerson by rememberSaveable { mutableStateOf(false) }
    var newInteraction by rememberSaveable { mutableStateOf(false) }
    var editInteractionId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteInteractionId by rememberSaveable { mutableStateOf<String?>(null) }

    // The person was deleted (here, or by a sync / restore): leave the screen exactly once.
    val missing = state.missing
    LaunchedEffect(missing) { if (missing) onBack() }

    val row = state.row
    fun open(intent: Intent, failure: String) {
        if (!launchExternal(context, intent)) scope.launch { snackbar.showSnackbar(failure) }
    }

    ScreenScaffold(
        title = row?.person?.name ?: "Person",
        onBack = onBack,
        snackbar = snackbar,
        actions = {
            if (row != null) {
                IconButton(onClick = { editPerson = true }, modifier = Modifier.testTag("person_edit")) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit person")
                }
                IconButton(onClick = { deletePerson = true }, modifier = Modifier.testTag("person_delete")) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete person")
                }
            }
        },
        fab = { if (row != null) AddFab("Log contact") { newInteraction = true } },
    ) { padding ->
        if (row == null) {
            CenterMessage(if (state.loading) "Loading…" else "This person no longer exists.")
            return@ScreenScaffold
        }
        val p = row.person
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 96.dp),
        ) {
            item(key = "details") {
                AdCard {
                    Text(p.name, style = MaterialTheme.typography.titleLarge)
                    Text(p.relation, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                    Spacer(Modifier.height(8.dp))
                    if (row.overdue) {
                        val by = -(row.contactDueIn ?: 0)
                        OverdueBadge(if (by > 0) "Overdue to contact by $by day${if (by == 1L) "" else "s"}" else "Overdue to contact — due today")
                        Spacer(Modifier.height(4.dp))
                    }
                    DetailLine("Last contacted", row.lastContactDay?.let { "${Dates.relative(it, state.today)} (${Dates.formatDate(it)})" } ?: "Nothing logged yet")
                    p.keepInTouchDays?.let { days ->
                        val due = row.contactDueIn
                        DetailLine(
                            "Keep in touch",
                            "Every $days day${if (days == 1) "" else "s"}" + if (!row.overdue && due != null) " · next contact due ${inDays(due)}" else "",
                        )
                    }
                    if (p.phone.isNotBlank()) DetailLine("Phone", p.phone)
                    if (p.email.isNotBlank()) DetailLine("Email", p.email)
                    val month = p.birthdayMonth
                    val day = p.birthdayDay
                    if (month != null && day != null) {
                        DetailLine("Birthday", "$day ${PeopleRules.monthName(month)}" + (p.birthYear?.let { " $it" } ?: ""))
                        birthdayText(row)?.let { DetailLine("Next birthday", "$it · reminder at 9:00") }
                    }
                    if (p.notes.isNotBlank()) DetailLine("Notes", p.notes)
                }
            }
            item(key = "actions") {
                if (p.phone.isBlank() && p.email.isBlank()) {
                    Text(
                        "Add a phone number or an email address to call or message from here.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (p.phone.isNotBlank()) {
                            ActionButton(Icons.Filled.Call, "Call", "action_call") {
                                open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", p.phone.trim(), null)), "No phone app is available on this device.")
                            }
                            ActionButton(Icons.AutoMirrored.Filled.Send, "Message", "action_message") {
                                open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", p.phone.trim(), null)), "No messaging app is available on this device.")
                            }
                        }
                        if (p.email.isNotBlank()) {
                            ActionButton(Icons.Filled.Email, "Email", "action_email") {
                                open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", p.email.trim(), null)), "No email app is available on this device.")
                            }
                        }
                    }
                }
            }
            item(key = "h:log") { SectionHeader("Contact log (${state.interactions.size})") }
            if (state.interactions.isEmpty()) {
                item(key = "log_empty") {
                    Text("No contact logged yet. Use \"Log contact\" after you talk or meet.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
            items(state.interactions, key = { it.id }) { i ->
                ListRow(
                    title = "${i.kind} · ${Dates.formatDay(i.date)}",
                    subtitle = listOfNotNull(Dates.relative(i.date, state.today), i.note.takeIf { it.isNotBlank() }).joinToString(" · "),
                    onClick = { editInteractionId = i.id }, onEdit = { editInteractionId = i.id }, onDelete = { deleteInteractionId = i.id },
                )
            }
        }
    }

    if (row != null && editPerson) {
        PersonForm(row.person, onSave = { vm.savePerson(row.person, it) }, onClose = { editPerson = false })
    }
    if (row != null && deletePerson) {
        ConfirmDialog(
            title = "Delete person?",
            text = "\"${row.person.name}\", their contact log and birthday reminder will be deleted.",
            onConfirm = { deletePerson = false; vm.deletePerson() },
            onDismiss = { deletePerson = false },
        )
    }
    if (row != null && newInteraction) InteractionForm(null, state.today, vm, onClose = { newInteraction = false })
    state.interactions.firstOrNull { it.id == editInteractionId }?.let { i ->
        InteractionForm(i, state.today, vm, onClose = { editInteractionId = null })
    }
    state.interactions.firstOrNull { it.id == deleteInteractionId }?.let { i ->
        ConfirmDialog(
            title = "Delete entry?",
            text = "The ${i.kind.lowercase()} on ${Dates.formatDate(i.date)} will be removed from the contact log.",
            onConfirm = { vm.deleteInteraction(i.id); deleteInteractionId = null },
            onDismiss = { deleteInteractionId = null },
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, modifier = Modifier.width(120.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.height(48.dp).testTag(tag)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun InteractionForm(existing: Interaction?, today: Long, vm: PersonDetailViewModel, onClose: () -> Unit) {
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: today) }
    var kind by rememberSaveable { mutableStateOf(existing?.kind?.takeIf { it in PeopleRules.interactionKinds } ?: PeopleRules.interactionKinds.first()) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(InteractionFormErrors()) }

    FormDialog(
        title = if (existing == null) "Log contact" else "Edit contact",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveInteraction(existing, date, kind, note)
            if (errors.ok) onClose()
        },
    ) {
        DateInput("Date", date, { date = it }, error = errors.date)
        DropdownInput("Kind", PeopleRules.interactionKinds, kind, { kind = it })
        TextInput(note, { note = it }, "Note", singleLine = false, maxLength = 500)
    }
}
