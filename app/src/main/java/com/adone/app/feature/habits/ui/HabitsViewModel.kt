package com.adone.app.feature.habits.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Habit
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Validate
import com.adone.app.feature.habits.data.HabitsRepository
import com.adone.app.feature.habits.domain.HabitStats
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class HabitRow(
    val habit: Habit,
    val scheduledToday: Boolean,
    val todayCount: Int,
    val streak: Int,
    val best: Int,
    val rate30: Float,
    /** Last 35 days, oldest first: null = not scheduled, otherwise done or not. */
    val history: List<Boolean?>,
)

data class HabitsUiState(val loading: Boolean = true, val rows: List<HabitRow> = emptyList(), val today: Long = Dates.today())

/** Field-level validation errors for the habit form; all null means valid. */
data class HabitFormErrors(val name: String? = null, val target: String? = null, val days: String? = null) {
    val ok get() = name == null && target == null && days == null
}

class HabitsViewModel(private val repo: HabitsRepository) : ViewModel() {
    private val today = Dates.today()

    val state: StateFlow<HabitsUiState> =
        combine(repo.observeHabits(), repo.observeCheckins(today - 400, today)) { habits, checkins ->
            val byHabit = checkins.groupBy { it.habitId }
            HabitsUiState(
                loading = false,
                today = today,
                rows = habits.map { h ->
                    val counts = byHabit[h.id].orEmpty().associate { it.date to it.count }
                    val created = Dates.epochDayOf(h.createdAt)
                    HabitRow(
                        habit = h,
                        scheduledToday = HabitStats.isScheduled(h.daysMask, today),
                        todayCount = counts[today] ?: 0,
                        streak = HabitStats.currentStreak(h.daysMask, h.targetPerDay, counts, today, created),
                        best = HabitStats.bestStreak(h.daysMask, h.targetPerDay, counts, today),
                        rate30 = HabitStats.completionRate(h.daysMask, h.targetPerDay, counts, today, created),
                        history = (today - 34..today).map { d ->
                            if (!HabitStats.isScheduled(h.daysMask, d) || d < created) null
                            else (counts[d] ?: 0) >= h.targetPerDay
                        },
                    )
                },
            )
        }.stateInVm(viewModelScope, HabitsUiState())

    fun validate(name: String, target: String, daysMask: Int) = HabitFormErrors(
        name = Validate.name(name, "Habit name", max = 60),
        target = Validate.positiveInt(target, "Times per day", max = 50),
        days = if (daysMask and 127 == 0) "Pick at least one day" else null,
    )

    /** Returns the validation result; saves only when valid. */
    fun save(existing: Habit?, name: String, description: String, target: String, daysMask: Int, reminderMinute: Int?): HabitFormErrors {
        val errors = validate(name, target, daysMask)
        if (!errors.ok) return errors
        val habit = (existing ?: Habit(name = name.trim())).copy(
            name = name.trim(), description = description.trim(), targetPerDay = target.trim().toInt(),
            daysMask = daysMask and 127, reminderMinute = reminderMinute,
        )
        viewModelScope.launch { repo.save(habit) }
        return errors
    }

    fun tap(habit: Habit) = viewModelScope.launch { repo.tap(habit, Dates.today()) }
    fun setArchived(habit: Habit, archived: Boolean) = viewModelScope.launch { repo.save(habit.copy(archived = archived)) }
    fun delete(habit: Habit) = viewModelScope.launch { repo.delete(habit.id) }
}
