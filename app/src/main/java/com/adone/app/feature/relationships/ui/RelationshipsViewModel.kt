package com.adone.app.feature.relationships.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Interaction
import com.adone.app.core.database.entity.Person
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.feature.relationships.data.RelationshipsRepository
import com.adone.app.feature.relationships.domain.PeopleRules
import com.adone.app.feature.relationships.domain.PersonFormErrors
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

/** A person with everything derived from today's date. */
data class PersonRow(
    val person: Person,
    val lastContactDay: Long?,
    val overdue: Boolean,
    /** Days until the next contact is due (negative = overdue), null without a keep-in-touch interval. */
    val contactDueIn: Long?,
    /** Next birthday as an epoch day, null when no birthday is stored. */
    val nextBirthday: Long?,
    val daysUntilBirthday: Long?,
    val turning: Int?,
)

data class RelationshipsUiState(val loading: Boolean = true, val today: Long = Dates.today(), val rows: List<PersonRow> = emptyList()) {
    /** Birthdays in the next 60 days, soonest first. */
    val birthdays: List<PersonRow>
        get() = rows.filter { it.daysUntilBirthday != null && it.daysUntilBirthday <= PeopleRules.BIRTHDAY_WINDOW_DAYS }
            .sortedBy { it.daysUntilBirthday }
}

data class PersonDetailUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val row: PersonRow? = null,
    val interactions: List<Interaction> = emptyList(),
) {
    /** The person does not exist (any more): the screen closes itself. */
    val missing get() = !loading && row == null
}

/** Raw text of the person form. */
data class PersonDraft(
    val name: String, val relation: String, val phone: String, val email: String,
    val birthdayDay: String, val birthdayMonth: Int?, val birthYear: String,
    val keepInTouchDays: String, val notes: String,
)

data class InteractionFormErrors(val date: String? = null) {
    val ok get() = date == null
}

internal fun personRow(person: Person, lastContactDay: Long?, today: Long): PersonRow {
    val todayDate = Dates.date(today)
    val created = Dates.epochDayOf(person.createdAt)
    val month = person.birthdayMonth
    val day = person.birthdayDay
    val next = if (month != null && day != null && PeopleRules.isValidDayMonth(day, month)) PeopleRules.nextBirthday(month, day, todayDate) else null
    return PersonRow(
        person = person,
        lastContactDay = lastContactDay,
        overdue = PeopleRules.isOverdue(person.keepInTouchDays, lastContactDay, created, today),
        contactDueIn = PeopleRules.daysUntilContactDue(person.keepInTouchDays, lastContactDay, created, today),
        nextBirthday = next?.toEpochDay(),
        daysUntilBirthday = next?.let { it.toEpochDay() - today },
        turning = next?.let { PeopleRules.ageTurning(person.birthYear, it) },
    )
}

/** Validates a draft and, when valid, turns it into the entity to save. Shared by the list and the detail screen. */
internal fun buildPerson(existing: Person?, d: PersonDraft): Pair<PersonFormErrors, Person?> {
    val errors = PeopleRules.validatePerson(d.name, d.phone, d.email, d.birthdayDay, d.birthdayMonth, d.birthYear, d.keepInTouchDays, LocalDate.now())
    if (!errors.ok) return errors to null
    val birthday = PeopleRules.birthdayInput(d.birthdayDay, d.birthdayMonth, d.birthYear)
    val person = (existing ?: Person(name = d.name.trim())).copy(
        name = d.name.trim(),
        relation = d.relation.takeIf { it in PeopleRules.relations } ?: "Other",
        phone = d.phone.trim(), email = d.email.trim(),
        birthdayDay = birthday.day, birthdayMonth = birthday.month, birthYear = birthday.year,
        keepInTouchDays = d.keepInTouchDays.trim().toIntOrNull(),
        notes = d.notes.trim().take(2000),
    )
    return errors to person
}

class RelationshipsViewModel(private val repo: RelationshipsRepository) : ViewModel() {
    private val today = Dates.today()

    val state: StateFlow<RelationshipsUiState> =
        combine(repo.observePeople(), repo.observeLastContacts()) { people, contacts ->
            val last = contacts.associate { it.personId to it.lastDate }
            RelationshipsUiState(loading = false, today = today, rows = people.map { personRow(it, last[it.id], today) })
        }.stateInVm(viewModelScope, RelationshipsUiState())

    /** Returns the validation result; saves only when valid. */
    fun savePerson(existing: Person?, draft: PersonDraft): PersonFormErrors {
        val (errors, person) = buildPerson(existing, draft)
        if (person != null) viewModelScope.launch { repo.savePerson(person) }
        return errors
    }

    fun deletePerson(id: String) = viewModelScope.launch { repo.deletePerson(id) }
}

class PersonDetailViewModel(private val repo: RelationshipsRepository, private val personId: String) : ViewModel() {
    private val today = Dates.today()

    val state: StateFlow<PersonDetailUiState> =
        combine(repo.observePerson(personId), repo.observeInteractions(personId)) { person, interactions ->
            PersonDetailUiState(
                loading = false,
                today = today,
                row = person?.let { personRow(it, interactions.maxOfOrNull { i -> i.date }, today) },
                interactions = interactions,
            )
        }.stateInVm(viewModelScope, PersonDetailUiState())

    fun savePerson(existing: Person?, draft: PersonDraft): PersonFormErrors {
        val (errors, person) = buildPerson(existing, draft)
        if (person != null) viewModelScope.launch { repo.savePerson(person) }
        return errors
    }

    fun deletePerson() = viewModelScope.launch { repo.deletePerson(personId) }

    /** Returns the validation result; saves only when valid. */
    fun saveInteraction(existing: Interaction?, date: Long?, kind: String, note: String): InteractionFormErrors {
        val errors = InteractionFormErrors(date = PeopleRules.validateInteractionDate(date, Dates.today()))
        if (!errors.ok) return errors
        val interaction = (existing ?: Interaction(personId = personId, date = date!!)).copy(
            date = date!!, kind = kind.takeIf { it in PeopleRules.interactionKinds } ?: "Other", note = note.trim().take(500),
        )
        viewModelScope.launch { repo.saveInteraction(interaction) }
        return errors
    }

    fun deleteInteraction(id: String) = viewModelScope.launch { repo.deleteInteraction(id) }
}
