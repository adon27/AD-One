package com.adone.app.feature.relationships.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Person
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.relationships.data.RelationshipsRepository
import com.adone.app.feature.relationships.domain.PeopleRules
import com.adone.app.feature.relationships.domain.PersonFormErrors
import androidx.compose.ui.text.input.KeyboardType

private const val TAB_PEOPLE = 0
private const val TAB_BIRTHDAYS = 1
private const val NO_MONTH = 0

internal fun inDays(days: Long): String = when (days) {
    0L -> "today"
    1L -> "tomorrow"
    else -> "in $days days"
}

internal fun lastContactText(row: PersonRow, today: Long): String =
    row.lastContactDay?.let { "Last contact ${Dates.relative(it, today).lowercase()}" } ?: "No contact logged yet"

internal fun birthdayText(row: PersonRow): String? {
    val next = row.nextBirthday ?: return null
    val days = row.daysUntilBirthday ?: return null
    return listOfNotNull(Dates.formatDay(next), inDays(days), row.turning?.let { "turns $it" }).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelationshipsScreen(onBack: () -> Unit, onOpenPerson: (String) -> Unit) {
    val vm = adViewModel { RelationshipsViewModel(RelationshipsRepository(it)) }
    val state by vm.state.collectState()

    var tab by rememberSaveable { mutableStateOf(TAB_PEOPLE) }
    var query by rememberSaveable { mutableStateOf("") }
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "Relationships",
        onBack = onBack,
        fab = { AddFab("Add person") { showCreate = true } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                listOf("People", "Birthdays").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) }, modifier = Modifier.testTag("tab_$label"))
                }
            }
            when {
                state.loading -> CenterMessage("Loading…")
                state.rows.isEmpty() -> EmptyState(
                    Icons.Filled.People, "No people yet", "Add the people who matter to remember birthdays and keep in touch.",
                )
                tab == TAB_PEOPLE -> PeopleTab(
                    state, query, { query = it }, onOpenPerson,
                    onEdit = { editingId = it }, onDelete = { deletingId = it },
                )
                else -> BirthdaysTab(state, onOpenPerson, onEdit = { editingId = it }, onDelete = { deletingId = it })
            }
        }
    }

    if (showCreate) PersonForm(null, onSave = { vm.savePerson(null, it) }, onClose = { showCreate = false })
    state.rows.firstOrNull { it.person.id == editingId }?.let { row ->
        PersonForm(row.person, onSave = { vm.savePerson(row.person, it) }, onClose = { editingId = null })
    }
    state.rows.firstOrNull { it.person.id == deletingId }?.let { row ->
        ConfirmDialog(
            title = "Delete person?",
            text = "\"${row.person.name}\", their contact log and birthday reminder will be deleted.",
            onConfirm = { vm.deletePerson(row.person.id); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun PeopleTab(
    state: RelationshipsUiState, query: String, onQuery: (String) -> Unit, onOpen: (String) -> Unit,
    onEdit: (String) -> Unit, onDelete: (String) -> Unit,
) {
    val visible = remember(state.rows, query) {
        state.rows.filter { PeopleRules.matches(query, it.person.name, it.person.relation, it.person.phone, it.person.email) }
    }
    val overdue = state.rows.count { it.overdue }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)) {
        item(key = "search") { TextInput(query, onQuery, "Search people", placeholder = "Name, relation, phone or email", maxLength = 80) }
        item(key = "h:people") {
            SectionHeader(if (overdue > 0) "${visible.size} people · $overdue overdue to contact" else "${visible.size} people")
        }
        if (visible.isEmpty()) {
            item(key = "none") { Text("Nobody matches \"${query.trim()}\".", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 12.dp)) }
        }
        items(visible, key = { it.person.id }) { row ->
            val p = row.person
            ListRow(
                title = p.name,
                subtitle = "${p.relation} · ${lastContactText(row, state.today)}",
                trailing = if (row.overdue) ({ OverdueBadge() }) else null,
                onClick = { onOpen(p.id) }, onEdit = { onEdit(p.id) }, onDelete = { onDelete(p.id) },
            )
        }
    }
}

/** Icon plus text, so the overdue state never depends on colour alone. */
@Composable
internal fun OverdueBadge(text: String = "Overdue") {
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Overdue to contact" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = AdColors.Warn)
    }
}

@Composable
private fun BirthdaysTab(state: RelationshipsUiState, onOpen: (String) -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    val birthdays = state.birthdays
    if (birthdays.isEmpty()) {
        EmptyState(
            Icons.Filled.DateRange, "No birthdays in the next ${PeopleRules.BIRTHDAY_WINDOW_DAYS} days",
            "Add a birthday to a person and it will appear here with a reminder at 9:00 on the day.",
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        item(key = "h:birthdays") { SectionHeader("Next ${PeopleRules.BIRTHDAY_WINDOW_DAYS} days") }
        items(birthdays, key = { it.person.id }) { row ->
            val p = row.person
            ListRow(
                title = p.name,
                subtitle = birthdayText(row),
                leading = { Icon(Icons.Filled.DateRange, contentDescription = "Birthday", tint = AdColors.Blue) },
                onClick = { onOpen(p.id) }, onEdit = { onEdit(p.id) }, onDelete = { onDelete(p.id) },
            )
        }
    }
}

/** Create / edit form for a person; used by the list and by the detail screen. */
@Composable
internal fun PersonForm(existing: Person?, onSave: (PersonDraft) -> PersonFormErrors, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var relation by rememberSaveable { mutableStateOf(existing?.relation?.takeIf { it in PeopleRules.relations } ?: "Friend") }
    var phone by rememberSaveable { mutableStateOf(existing?.phone ?: "") }
    var email by rememberSaveable { mutableStateOf(existing?.email ?: "") }
    var day by rememberSaveable { mutableStateOf(existing?.birthdayDay?.toString() ?: "") }
    var month by rememberSaveable { mutableStateOf(existing?.birthdayMonth ?: NO_MONTH) }
    var year by rememberSaveable { mutableStateOf(existing?.birthYear?.toString() ?: "") }
    var keep by rememberSaveable { mutableStateOf(existing?.keepInTouchDays?.toString() ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var errors by remember { mutableStateOf(PersonFormErrors()) }

    FormDialog(
        title = if (existing == null) "Add person" else "Edit person",
        onDismiss = onClose,
        onSave = {
            errors = onSave(PersonDraft(name, relation, phone, email, day, month.takeIf { it != NO_MONTH }, year, keep, notes))
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = errors.name, maxLength = 80)
        DropdownInput("Relation", PeopleRules.relations, relation, { relation = it })
        TextInput(phone, { phone = it }, "Phone", error = errors.phone, keyboardType = KeyboardType.Phone, maxLength = 20)
        TextInput(email, { email = it }, "Email", error = errors.email, keyboardType = KeyboardType.Email, maxLength = 120)
        Text("Birthday (optional)", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        NumberInput(day, { if (it.length <= 2) day = it }, "Birthday day", error = errors.birthdayDay)
        DropdownInput(
            "Birthday month", listOf(NO_MONTH) + (1..12), month, { month = it }, error = errors.birthdayMonth,
            optionLabel = { if (it == NO_MONTH) "None" else PeopleRules.monthName(it) },
        )
        NumberInput(year, { if (it.length <= 4) year = it }, "Birth year (optional)", error = errors.birthYear)
        NumberInput(keep, { if (it.length <= 4) keep = it }, "Keep in touch every (days)", error = errors.keepInTouch)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = 2000)
    }
}
