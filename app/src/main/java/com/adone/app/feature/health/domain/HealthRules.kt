package com.adone.app.feature.health.domain

import com.adone.app.core.database.entity.MetricType
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

/** How several entries of one type on the same day collapse into a single daily value. */
enum class Aggregation { SUM, LATEST, AVERAGE }

data class MetricSpec(
    val type: String,
    val label: String,
    val unit: String,
    val min: Double,
    val max: Double,
    val wholeNumber: Boolean,
    val aggregation: Aggregation,
)

/** One logged value, reduced to what the arithmetic needs. Dates are epoch days. */
data class MetricPoint(val date: Long, val value: Double, val createdAt: Long = 0)

data class WeightChange(val latest: Double, val latestDate: Long, val previous: Double?, val delta: Double?)

data class WorkoutPoint(val date: Long, val minutes: Int, val calories: Int = 0)

data class WeekSummary(val count: Int = 0, val minutes: Int = 0, val calories: Int = 0)

/** Pure health rules and arithmetic (unit tested). */
object HealthRules {
    const val DIASTOLIC_MIN = 30.0
    const val DIASTOLIC_MAX = 200.0
    const val WORKOUT_MAX_MINUTES = 1440
    const val WORKOUT_MAX_CALORIES = 20000

    val specs: List<MetricSpec> = listOf(
        MetricSpec(MetricType.WEIGHT, "Weight", "kg", 1.0, 500.0, false, Aggregation.LATEST),
        MetricSpec(MetricType.WATER, "Water", "ml", 1.0, 10000.0, true, Aggregation.SUM),
        MetricSpec(MetricType.SLEEP, "Sleep", "h", 0.0, 24.0, false, Aggregation.SUM),
        MetricSpec(MetricType.STEPS, "Steps", "steps", 0.0, 200000.0, true, Aggregation.SUM),
        MetricSpec(MetricType.HEART_RATE, "Heart rate", "bpm", 20.0, 250.0, true, Aggregation.AVERAGE),
        MetricSpec(MetricType.BLOOD_PRESSURE, "Blood pressure", "mmHg", 50.0, 300.0, true, Aggregation.LATEST),
    )

    /** Unknown types fall back to the first spec so a corrupt row can never crash the UI. */
    fun spec(type: String): MetricSpec = specs.firstOrNull { it.type == type } ?: specs.first()

    fun parse(raw: String): Double? = raw.trim().toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }

    private fun rangeError(raw: String, label: String, min: Double, max: Double, whole: Boolean): String? {
        if (raw.isBlank()) return "$label is required"
        val v = parse(raw) ?: return "$label must be a number"
        if (whole && v != Math.floor(v)) return "$label must be a whole number"
        return if (v < min || v > max) "$label must be between ${formatNumber(min)} and ${formatNumber(max)}" else null
    }

    /** Validates the main value of a metric (systolic pressure for blood pressure). */
    fun validateValue(type: String, raw: String): String? {
        val s = spec(type)
        val label = if (s.type == MetricType.BLOOD_PRESSURE) "Systolic" else s.label
        return rangeError(raw, label, s.min, s.max, s.wholeNumber)
    }

    /** Validates diastolic pressure, including "systolic must be greater than diastolic". */
    fun validateDiastolic(rawSystolic: String, rawDiastolic: String): String? {
        rangeError(rawDiastolic, "Diastolic", DIASTOLIC_MIN, DIASTOLIC_MAX, true)?.let { return it }
        val sys = parse(rawSystolic) ?: return null
        val dia = parse(rawDiastolic) ?: return null
        return if (sys <= dia) "Diastolic must be lower than systolic" else null
    }

    fun validateDate(date: Long?, today: Long): String? = when {
        date == null -> "Date is required"
        date > today -> "Date cannot be in the future"
        else -> null
    }

    fun validateDuration(raw: String): String? {
        if (raw.isBlank()) return "Duration is required"
        val n = raw.trim().toIntOrNull() ?: return "Duration must be a whole number"
        return when {
            n <= 0 -> "Duration must be greater than zero"
            n > WORKOUT_MAX_MINUTES -> "Duration must be at most $WORKOUT_MAX_MINUTES minutes"
            else -> null
        }
    }

    fun validateCalories(raw: String): String? {
        if (raw.isBlank()) return null
        val n = raw.trim().toIntOrNull() ?: return "Calories must be a whole number"
        return if (n < 0 || n > WORKOUT_MAX_CALORIES) "Calories must be between 0 and $WORKOUT_MAX_CALORIES" else null
    }

    /** Validates a goal typed by the user against the range the settings store accepts. */
    fun validateGoal(raw: String, label: String, min: Int, max: Int): String? {
        if (raw.isBlank()) return "$label is required"
        val n = raw.trim().toIntOrNull() ?: return "$label must be a whole number"
        return if (n < min || n > max) "$label must be between $min and $max" else null
    }

    /** The single value representing [day] for [type]; 0 when nothing was logged. */
    fun dayValue(type: String, points: List<MetricPoint>, day: Long): Double {
        val ofDay = points.filter { it.date == day }
        if (ofDay.isEmpty()) return 0.0
        return when (spec(type).aggregation) {
            Aggregation.SUM -> ofDay.sumOf { it.value }
            Aggregation.AVERAGE -> ofDay.sumOf { it.value } / ofDay.size
            Aggregation.LATEST -> ofDay.maxByOrNull { it.createdAt }!!.value
        }
    }

    /** One value per day for every day in [from]..[to] (inclusive), oldest first. */
    fun dailyValues(type: String, points: List<MetricPoint>, from: Long, to: Long): List<Pair<Long, Double>> {
        if (from > to) return emptyList()
        val relevant = points.filter { it.date in from..to }
        return (from..to).map { d -> d to dayValue(type, relevant, d) }
    }

    /** Latest weight and its difference from the entry before it (by date, then by creation time). */
    fun weightChange(points: List<MetricPoint>): WeightChange? {
        if (points.isEmpty()) return null
        val sorted = points.sortedWith(compareByDescending<MetricPoint> { it.date }.thenByDescending { it.createdAt })
        val latest = sorted[0]
        val previous = sorted.getOrNull(1)
        return WeightChange(latest.value, latest.date, previous?.value, previous?.let { round1(latest.value - it.value) })
    }

    fun weekStart(epochDay: Long): Long = LocalDate.ofEpochDay(epochDay).with(DayOfWeek.MONDAY).toEpochDay()

    /** Workouts from Monday of the current week up to and including [today]. */
    fun weekSummary(workouts: List<WorkoutPoint>, today: Long): WeekSummary {
        val start = weekStart(today)
        val week = workouts.filter { it.date in start..today }
        return WeekSummary(week.size, week.sumOf { it.minutes }, week.sumOf { it.calories })
    }

    /** Share of a goal reached, 0..1; a goal of zero or less counts as not started. */
    fun progress(value: Double, goal: Double): Float =
        if (goal <= 0.0) 0f else (value / goal).coerceIn(0.0, 1.0).toFloat()

    private fun round1(v: Double): Double = Math.round(v * 10.0) / 10.0

    /** At most one decimal, no trailing ".0". */
    fun formatNumber(v: Double): String {
        val r = round1(v)
        return if (r == Math.floor(r)) r.toLong().toString() else String.format(Locale.US, "%.1f", r)
    }

    /** Exact text for putting a stored value back into an input field. */
    fun editText(v: Double): String = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

    fun format(type: String, value: Double, value2: Double? = null): String {
        val s = spec(type)
        return if (s.type == MetricType.BLOOD_PRESSURE && value2 != null) {
            "${formatNumber(value)}/${formatNumber(value2)} ${s.unit}"
        } else "${formatNumber(value)} ${s.unit}"
    }

    /** "+0.5 kg", "-1.2 kg" or "No change". */
    fun formatDelta(delta: Double, unit: String): String = when {
        delta > 0 -> "+${formatNumber(delta)} $unit"
        delta < 0 -> "-${formatNumber(-delta)} $unit"
        else -> "No change"
    }
}
