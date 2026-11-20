package com.adone.app.feature.relationships.domain

import com.adone.app.core.util.Validate
import java.time.LocalDate
import java.time.LocalTime
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId

/** Field-level validation errors for the person form; all null means valid. */
data class PersonFormErrors(
    val name: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val birthdayDay: String? = null,
    val birthdayMonth: String? = null,
    val birthYear: String? = null,
    val keepInTouch: String? = null,
) {
    val ok get() = listOf(name, phone, email, birthdayDay, birthdayMonth, birthYear, keepInTouch).all { it == null }
}

/** Parsed, valid birthday inputs: all null when the person has no birthday. */
data class BirthdayInput(val day: Int? = null, val month: Int? = null, val year: Int? = null)

/** Pure relationship logic (unit tested). Dates are epoch days unless a LocalDate is taken. */
object PeopleRules {
    val relations = listOf("Family", "Friend", "Colleague", "Partner", "Other")
    val interactionKinds = listOf("Call", "Message", "Meeting", "Gift", "Other")
    val monthNames = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    const val MAX_KEEP_IN_TOUCH_DAYS = 3650
    const val MIN_BIRTH_YEAR = 1900
    const val BIRTHDAY_WINDOW_DAYS = 60L
    const val BIRTHDAY_REMINDER_MINUTE = 9 * 60

    fun monthName(month: Int): String = monthNames.getOrElse(month - 1) { "" }

    /** A day + month is valid when some year has it, so 29 February is allowed. */
    fun isValidDayMonth(day: Int, month: Int): Boolean = month in 1..12 && day in 1..YearMonth.of(2000, month).lengthOfMonth()

    /** A full date of birth must be a real calendar date (29 Feb only in leap years) and not in the future. */
    fun isValidBirthDate(day: Int, month: Int, year: Int, today: LocalDate): Boolean {
        if (month !in 1..12 || year !in MIN_BIRTH_YEAR..today.year) return false
        if (day !in 1..YearMonth.of(year, month).lengthOfMonth()) return false
        return !LocalDate.of(year, month, day).isAfter(today)
    }

    /**
     * Validates the birthday inputs of the person form (raw text for day and year, month 1..12 or null).
     * Day and month go together; a year is optional but needs both.
     */
    fun validateBirthday(dayText: String, month: Int?, yearText: String, today: LocalDate): Triple<String?, String?, String?> {
        val dayBlank = dayText.isBlank()
        val yearBlank = yearText.isBlank()
        if (dayBlank && month == null) {
            return Triple(null, null, if (yearBlank) null else "Enter the day and month too, or clear the year")
        }
        if (dayBlank) return Triple("Enter the day", null, null)
        if (month == null) return Triple(null, "Pick the month", null)
        val day = dayText.trim().toIntOrNull() ?: return Triple("Day must be a number", null, null)
        if (!isValidDayMonth(day, month)) return Triple("${monthName(month)} has no day $day", null, null)
        if (yearBlank) return Triple(null, null, null)
        val year = yearText.trim().toIntOrNull() ?: return Triple(null, null, "Year must be a number")
        if (year !in MIN_BIRTH_YEAR..today.year) return Triple(null, null, "Year must be between $MIN_BIRTH_YEAR and ${today.year}")
        if (day > YearMonth.of(year, month).lengthOfMonth()) return Triple("$year was not a leap year, so it had no $day ${monthName(month)}", null, null)
        if (LocalDate.of(year, month, day).isAfter(today)) return Triple(null, null, "Date of birth cannot be in the future")
        return Triple(null, null, null)
    }

    fun validatePerson(
        name: String, phone: String, email: String, dayText: String, month: Int?, yearText: String,
        keepInTouchText: String, today: LocalDate,
    ): PersonFormErrors {
        val (dayError, monthError, yearError) = validateBirthday(dayText, month, yearText, today)
        return PersonFormErrors(
            name = Validate.name(name, "Name", max = 80),
            phone = Validate.phone(phone, required = false),
            email = Validate.email(email) ?: Validate.maxLength(email.trim(), 120, "Email"),
            birthdayDay = dayError, birthdayMonth = monthError, birthYear = yearError,
            keepInTouch = Validate.optionalInt(keepInTouchText, "Days", min = 1, max = MAX_KEEP_IN_TOUCH_DAYS),
        )
    }

    /** Converts already validated inputs. */
    fun birthdayInput(dayText: String, month: Int?, yearText: String): BirthdayInput {
        val day = dayText.trim().toIntOrNull()
        if (day == null || month == null) return BirthdayInput()
        return BirthdayInput(day, month, yearText.trim().toIntOrNull())
    }

    /** The birthday as celebrated in [year]: 29 February falls on 28 February when the year is not a leap year. */
    fun birthdayIn(year: Int, month: Int, day: Int): LocalDate =
        if (month == 2 && day == 29 && !Year.isLeap(year.toLong())) LocalDate.of(year, 2, 28)
        else LocalDate.of(year, month, day.coerceAtMost(YearMonth.of(year, month).lengthOfMonth()))

    /** Next birthday on or after [today]. */
    fun nextBirthday(month: Int, day: Int, today: LocalDate): LocalDate {
        val thisYear = birthdayIn(today.year, month, day)
        return if (thisYear.isBefore(today)) birthdayIn(today.year + 1, month, day) else thisYear
    }

    fun daysUntilBirthday(month: Int, day: Int, today: LocalDate): Long =
        nextBirthday(month, day, today).toEpochDay() - today.toEpochDay()

    /** Age the person reaches on [birthday], or null when the birth year is unknown or inconsistent. */
    fun ageTurning(birthYear: Int?, birthday: LocalDate): Int? =
        birthYear?.let { birthday.year - it }?.takeIf { it in 0..150 }

    /** Current age in full years, or null when the birth year is unknown. */
    fun age(birthYear: Int?, month: Int, day: Int, today: LocalDate): Int? {
        if (birthYear == null) return null
        val hadBirthdayThisYear = !birthdayIn(today.year, month, day).isAfter(today)
        return (today.year - birthYear - if (hadBirthdayThisYear) 0 else 1).takeIf { it in 0..150 }
    }

    /**
     * Anchor for the yearly 09:00 birthday reminder. It is deliberately placed in the leap year 2000 so that
     * yearly stepping from it lands on 29 Feb in leap years and on 28 Feb otherwise; the reminder centre
     * advances a past repeating anchor to its next occurrence.
     */
    fun birthdayReminderAnchor(month: Int, day: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
        LocalDate.of(2000, month, day.coerceAtMost(YearMonth.of(2000, month).lengthOfMonth()))
            .atTime(LocalTime.of(BIRTHDAY_REMINDER_MINUTE / 60, BIRTHDAY_REMINDER_MINUTE % 60))
            .atZone(zone).toInstant().toEpochMilli()

    /** Day the person was last in contact: the latest interaction, or null when there is none. */
    fun daysSinceContact(lastInteractionDay: Long?, createdDay: Long, today: Long): Long =
        (today - (lastInteractionDay ?: createdDay)).coerceAtLeast(0)

    /**
     * Overdue to contact when the keep-in-touch interval has fully elapsed since the last interaction,
     * or since the person was added when nothing has been logged yet. No interval means never overdue.
     */
    fun isOverdue(keepInTouchDays: Int?, lastInteractionDay: Long?, createdDay: Long, today: Long): Boolean =
        keepInTouchDays != null && keepInTouchDays > 0 && daysSinceContact(lastInteractionDay, createdDay, today) >= keepInTouchDays

    /** Days until contact is due (negative = overdue by that many days), or null without an interval. */
    fun daysUntilContactDue(keepInTouchDays: Int?, lastInteractionDay: Long?, createdDay: Long, today: Long): Long? =
        if (keepInTouchDays == null || keepInTouchDays <= 0) null
        else keepInTouchDays - daysSinceContact(lastInteractionDay, createdDay, today)

    fun validateInteractionDate(date: Long?, today: Long): String? = when {
        date == null -> "Pick a date"
        date > today -> "Date cannot be in the future"
        else -> null
    }

    /** Case-insensitive search over name, relation, phone and email. A blank query matches everything. */
    fun matches(query: String, name: String, relation: String, phone: String, email: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return name.lowercase().contains(q) || relation.lowercase().contains(q) || email.lowercase().contains(q) ||
            (q.any { it.isDigit() } && phone.filter { it.isDigit() }.contains(q.filter { it.isDigit() }))
    }
}
