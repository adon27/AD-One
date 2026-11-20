package com.adone.app.feature.relationships.data

import com.adone.app.core.database.dao.InteractionDao
import com.adone.app.core.database.dao.LastContact
import com.adone.app.core.database.dao.PersonDao
import com.adone.app.core.database.entity.Interaction
import com.adone.app.core.database.entity.Person
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.feature.relationships.domain.PeopleRules
import kotlinx.coroutines.flow.Flow

class RelationshipsRepository(
    private val people: PersonDao,
    private val interactions: InteractionDao,
    private val reminders: ReminderCenter,
) {
    constructor(c: AppContainer) : this(c.db.personDao(), c.db.interactionDao(), c.reminderCenter)

    fun observePeople(): Flow<List<Person>> = people.observeAll()
    fun observePerson(id: String): Flow<Person?> = people.observe(id)
    fun observeLastContacts(): Flow<List<LastContact>> = interactions.observeLastContacts()
    fun observeInteractions(personId: String): Flow<List<Interaction>> = interactions.observeForPerson(personId)

    suspend fun savePerson(person: Person) {
        people.save(person)
        syncBirthdayReminder(person)
    }

    /** Soft-deletes the person together with their interaction log and clears the birthday reminder. */
    suspend fun deletePerson(id: String) {
        people.softDelete(id)
        interactions.softDeleteByPerson(id, System.currentTimeMillis())
        reminders.clearFor(Routes.RELATIONSHIPS, id)
    }

    suspend fun saveInteraction(interaction: Interaction) = interactions.save(interaction)
    suspend fun deleteInteraction(id: String) = interactions.softDelete(id)

    /** One yearly reminder at 09:00 on the birthday; removed when the person has no birthday. */
    private suspend fun syncBirthdayReminder(person: Person) {
        val month = person.birthdayMonth
        val day = person.birthdayDay
        if (month == null || day == null || !PeopleRules.isValidDayMonth(day, month)) {
            reminders.clearFor(Routes.RELATIONSHIPS, person.id)
        } else {
            reminders.setFor(
                Routes.RELATIONSHIPS, person.id,
                title = "Birthday: ${person.name}",
                note = "Today is ${person.name}'s birthday.",
                triggerAt = PeopleRules.birthdayReminderAnchor(month, day),
                repeat = Repeat.YEARLY,
            )
        }
    }
}
