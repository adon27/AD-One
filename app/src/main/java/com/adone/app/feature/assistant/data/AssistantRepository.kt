package com.adone.app.feature.assistant.data

import com.adone.app.core.database.dao.InboxItemDao
import com.adone.app.core.database.dao.ReminderDao
import com.adone.app.core.database.dao.TaskDao
import com.adone.app.core.database.entity.InboxItem
import com.adone.app.core.database.entity.Reminder
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.Recur
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.work.BriefingComposer
import com.adone.app.feature.assistant.domain.ReminderRules
import kotlinx.coroutines.flow.Flow

class AssistantRepository(
    private val reminderDao: ReminderDao,
    private val inbox: InboxItemDao,
    private val tasks: TaskDao,
    private val reminders: ReminderCenter,
    private val composeBriefing: suspend () -> String,
) {
    constructor(c: AppContainer) : this(
        c.db.reminderDao(), c.db.inboxItemDao(), c.db.taskDao(), c.reminderCenter, { BriefingComposer.compose(c) },
    )

    /** Reminders the user created here (not the ones other modules derive from their own records). */
    fun observeUserReminders(): Flow<List<Reminder>> = reminderDao.observeBySourceModule(SOURCE)

    /** Pending reminders of every module, for the Today tab. */
    fun observePending(): Flow<List<Reminder>> = reminderDao.observePending()

    fun observeInbox(): Flow<List<InboxItem>> = inbox.observeAll()

    suspend fun briefing(): String = composeBriefing()

    fun canScheduleExact(): Boolean = reminders.canScheduleExact()

    /**
     * Saves a user reminder and (re)schedules its alarm. A pending repeating reminder whose start is in the
     * past is moved to its next occurrence so it never fires for a moment that has already gone.
     */
    suspend fun saveReminder(reminder: Reminder) {
        val now = System.currentTimeMillis()
        val effective = if (!reminder.done && reminder.repeat != Repeat.NONE && reminder.triggerAt <= now) {
            reminder.copy(triggerAt = Recur.nextAfter(reminder.triggerAt, reminder.repeat, now) ?: reminder.triggerAt)
        } else reminder
        reminders.save(effective.copy(sourceModule = SOURCE))
    }

    suspend fun deleteReminder(id: String) = reminders.delete(id)

    suspend fun setDone(id: String, done: Boolean) {
        if (done) { reminders.setDone(id, true); return }
        // Re-opening: only user reminders, and never into the past.
        val r = reminderDao.get(id) ?: return
        if (!ReminderRules.canReopenDirectly(r.triggerAt, r.repeat, System.currentTimeMillis())) return
        saveReminder(r.copy(done = false))
    }

    suspend fun saveInboxItem(item: InboxItem) = inbox.save(item)

    suspend fun deleteInboxItem(id: String) = inbox.softDelete(id)

    suspend fun setProcessed(id: String, processed: Boolean) {
        val item = inbox.get(id) ?: return
        if (item.processed != processed) inbox.save(item.copy(processed = processed))
    }

    /** Turns a captured item into a task in Calendar & Tasks and marks the item processed. */
    suspend fun convertToTask(id: String): Boolean {
        val item = inbox.get(id) ?: return false
        val (title, notes) = ReminderRules.titleAndNotes(item.text)
        if (title.isBlank()) return false
        tasks.save(TaskItem(title = title, notes = notes))
        inbox.save(item.copy(processed = true))
        return true
    }

    companion object {
        /** `sourceModule` of user reminders; equal to [Routes.ASSISTANT]. */
        const val SOURCE = Routes.ASSISTANT
    }
}
