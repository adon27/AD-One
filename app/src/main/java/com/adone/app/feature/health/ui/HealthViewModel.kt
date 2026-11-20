package com.adone.app.feature.health.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.HealthMetric
import com.adone.app.core.database.entity.MetricType
import com.adone.app.core.database.entity.Workout
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Validate
import com.adone.app.feature.health.data.HealthRepository
import com.adone.app.feature.health.domain.HealthRules
import com.adone.app.feature.health.domain.MetricPoint
import com.adone.app.feature.health.domain.WeekSummary
import com.adone.app.feature.health.domain.WeightChange
import com.adone.app.feature.health.domain.WorkoutPoint
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.format.TextStyle
import java.util.Locale

data class TodaySummary(
    val waterMl: Double = 0.0,
    val waterGoalMl: Int = 2500,
    val steps: Double = 0.0,
    val stepsGoal: Int = 8000,
    val sleepHours: Double = 0.0,
    val sleepGoalHours: Int = 8,
    val weight: WeightChange? = null,
)

data class HealthUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val summary: TodaySummary = TodaySummary(),
    val byType: Map<String, List<HealthMetric>> = emptyMap(),
    /** Per metric type: the last 7 days as (weekday label, daily value). */
    val charts: Map<String, List<Pair<String, Float>>> = emptyMap(),
    val workouts: List<Workout> = emptyList(),
    val week: WeekSummary = WeekSummary(),
)

data class MetricFormErrors(val value: String? = null, val value2: String? = null, val date: String? = null) {
    val ok get() = value == null && value2 == null && date == null
}

data class WorkoutFormErrors(val name: String? = null, val duration: String? = null, val calories: String? = null, val date: String? = null) {
    val ok get() = name == null && duration == null && calories == null && date == null
}

data class GoalFormErrors(val water: String? = null, val steps: String? = null, val sleep: String? = null) {
    val ok get() = water == null && steps == null && sleep == null
}

class HealthViewModel(private val repo: HealthRepository) : ViewModel() {

    val state: StateFlow<HealthUiState> =
        combine(repo.observeMetrics(), repo.observeWorkouts(), repo.observeSettings()) { metrics, workouts, settings ->
            val today = Dates.today()
            val byType = metrics.groupBy { it.type }
            val points = byType.mapValues { (_, list) -> list.map { MetricPoint(it.date, it.value, it.createdAt) } }
            fun todayValue(type: String) = HealthRules.dayValue(type, points[type].orEmpty(), today)
            HealthUiState(
                loading = false,
                today = today,
                summary = TodaySummary(
                    waterMl = todayValue(MetricType.WATER), waterGoalMl = settings.waterGoalMl,
                    steps = todayValue(MetricType.STEPS), stepsGoal = settings.stepsGoal,
                    sleepHours = todayValue(MetricType.SLEEP), sleepGoalHours = settings.sleepGoalHours,
                    weight = HealthRules.weightChange(points[MetricType.WEIGHT].orEmpty()),
                ),
                byType = byType,
                charts = MetricType.all.associateWith { type ->
                    HealthRules.dailyValues(type, points[type].orEmpty(), today - 6, today).map { (day, v) ->
                        Dates.date(day).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) to v.toFloat()
                    }
                },
                workouts = workouts,
                week = HealthRules.weekSummary(workouts.map { WorkoutPoint(it.date, it.durationMin, it.calories) }, today),
            )
        }.stateInVm(viewModelScope, HealthUiState())

    fun validateMetric(type: String, value: String, value2: String, date: Long?) = MetricFormErrors(
        value = HealthRules.validateValue(type, value),
        value2 = if (type == MetricType.BLOOD_PRESSURE) HealthRules.validateDiastolic(value, value2) else null,
        date = HealthRules.validateDate(date, Dates.today()),
    )

    /** Returns the validation result; saves only when valid. */
    fun saveMetric(existing: HealthMetric?, type: String, value: String, value2: String, date: Long?, note: String): MetricFormErrors {
        val errors = validateMetric(type, value, value2, date)
        if (!errors.ok) return errors
        val v = HealthRules.parse(value)!!
        val v2 = if (type == MetricType.BLOOD_PRESSURE) HealthRules.parse(value2) else null
        val metric = (existing ?: HealthMetric(type = type, value = v, date = date!!))
            .copy(type = type, value = v, value2 = v2, date = date!!, note = note.trim().take(300))
        viewModelScope.launch { repo.saveMetric(metric) }
        return errors
    }

    fun addWater(ml: Int) = viewModelScope.launch {
        repo.saveMetric(HealthMetric(type = MetricType.WATER, value = ml.toDouble(), date = Dates.today()))
    }

    fun deleteMetric(id: String) = viewModelScope.launch { repo.deleteMetric(id) }

    fun validateWorkout(name: String, duration: String, calories: String, date: Long?) = WorkoutFormErrors(
        name = Validate.name(name, "Workout name", max = 60),
        duration = HealthRules.validateDuration(duration),
        calories = HealthRules.validateCalories(calories),
        date = HealthRules.validateDate(date, Dates.today()),
    )

    fun saveWorkout(existing: Workout?, name: String, kind: String, duration: String, calories: String, date: Long?, note: String): WorkoutFormErrors {
        val errors = validateWorkout(name, duration, calories, date)
        if (!errors.ok) return errors
        val workout = (existing ?: Workout(name = name.trim(), durationMin = duration.trim().toInt(), date = date!!)).copy(
            name = name.trim(), kind = kind, durationMin = duration.trim().toInt(),
            calories = calories.trim().toIntOrNull() ?: 0, date = date!!, note = note.trim().take(500),
        )
        viewModelScope.launch { repo.saveWorkout(workout) }
        return errors
    }

    fun deleteWorkout(id: String) = viewModelScope.launch { repo.deleteWorkout(id) }

    fun saveGoals(water: String, steps: String, sleep: String): GoalFormErrors {
        val errors = GoalFormErrors(
            water = HealthRules.validateGoal(water, "Water goal", 250, 10000),
            steps = HealthRules.validateGoal(steps, "Steps goal", 500, 100000),
            sleep = HealthRules.validateGoal(sleep, "Sleep goal", 3, 14),
        )
        if (!errors.ok) return errors
        viewModelScope.launch { repo.setGoals(water.trim().toInt(), steps.trim().toInt(), sleep.trim().toInt()) }
        return errors
    }

    companion object {
        val WORKOUT_KINDS = listOf("Cardio", "Strength", "Yoga", "Sport", "Other")
    }
}
