package com.adone.app.feature.habits.data

import com.adone.app.core.database.dao.HabitCheckinDao
import com.adone.app.core.database.dao.HabitDao
import com.adone.app.core.database.entity.Habit
import com.adone.app.core.database.entity.HabitCheckin
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.habits.domain.HabitStats
import kotlinx.coroutines.flow.Flow

class HabitsRepository(
    private val habits: HabitDao,
    private val checkins: HabitCheckinDao,
    private val reminders: ReminderCenter,
) {
    constructor(c: AppContainer) : this(c.db.habitDao(), c.db.habitCheckinDao(), c.reminderCenter)

    fun observeHabits(): Flow<List<Habit>> = habits.observeAll()
    fun observeHabit(id: String): Flow<Habit?> = habits.observe(id)
    fun observeCheckins(from: Long, to: Long): Flow<List<HabitCheckin>> = checkins.observeBetween(from, to)
    fun observeCheckinsFor(habitId: String): Flow<List<HabitCheckin>> = checkins.observeForHabit(habitId)

    suspend fun save(habit: Habit) {
        habits.save(habit)
        syncReminders(habit)
    }

    suspend fun delete(habitId: String) {
        habits.softDelete(habitId)
        checkins.softDeleteByHabit(habitId, System.currentTimeMillis())
        for (bit in 0..6) reminders.clearFor(Routes.HABITS, "$habitId:$bit")
    }

    /** Advances today's (or any day's) count: 0 → 1 → … → target → 0. */
    suspend fun tap(habit: Habit, day: Long) {
        val existing = checkins.getForHabitDate(habit.id, day)
        val current = if (existing == null || existing.deleted) 0 else existing.count
        val next = HabitStats.nextCount(current, habit.targetPerDay)
        val row = (existing ?: HabitCheckin(id = "${habit.id}_$day", habitId = habit.id, date = day))
            .copy(count = next, deleted = next == 0)
        checkins.save(row)
    }

    /** One weekly reminder per scheduled weekday, so nudges only arrive on days the habit applies. */
    private suspend fun syncReminders(habit: Habit) {
        val today = Dates.today()
        for (bit in 0..6) {
            val sourceId = "${habit.id}:$bit"
            val scheduled = (habit.daysMask shr bit) and 1 == 1
            val minute = habit.reminderMinute
            if (minute == null || !scheduled || habit.archived) {
                reminders.clearFor(Routes.HABITS, sourceId)
            } else {
                // First date on/after today that falls on this weekday.
                val offset = ((bit - Dates.dayBit(today)) + 7) % 7
                reminders.setFor(
                    Routes.HABITS, sourceId, title = habit.name, note = "Time for your habit",
                    triggerAt = Dates.toMillis(today + offset, minute), repeat = Repeat.WEEKLY,
                )
            }
        }
    }
}
