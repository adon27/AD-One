package com.adone.app.feature.knowledge.domain

import com.adone.app.core.database.entity.LearningStatus
import java.util.Locale

/** Comma-separated tag handling for notes (unit tested). */
object Tags {
    const val MAX_TAGS = 20
    const val MAX_TAG_LENGTH = 30

    /** Trimmed, leading '#' removed, lower case, inner whitespace collapsed, no blanks, no duplicates, order kept. */
    fun parse(raw: String): List<String> =
        raw.split(',', '\n')
            .map { it.trim().trimStart('#').trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").take(MAX_TAG_LENGTH).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_TAGS)

    /** Canonical stored form: "kotlin, android". */
    fun normalise(raw: String): String = parse(raw).joinToString(", ")

    /** Every tag used across [rawTags], alphabetical, for filter chips. */
    fun all(rawTags: List<String>): List<String> = rawTags.flatMap { parse(it) }.distinct().sorted()

    fun has(raw: String, tag: String): Boolean = tag in parse(raw)
}

data class UnitErrors(val total: String? = null, val done: String? = null)

/** Learning progress and status rules (unit tested). */
object LearningRules {
    const val MAX_UNITS = 100_000
    val kinds = listOf("Book", "Course", "Article", "Video", "Other")

    /** Display order: what is being worked on first. */
    val statusOrder = listOf(LearningStatus.IN_PROGRESS, LearningStatus.PLANNED, LearningStatus.DONE)

    fun statusLabel(status: String): String = when (status) {
        LearningStatus.IN_PROGRESS -> "In progress"
        LearningStatus.DONE -> "Done"
        else -> "Planned"
    }

    fun parseUnits(raw: String): Int? = if (raw.isBlank()) 0 else raw.trim().toIntOrNull()

    /** Total and done are optional whole numbers; done may never exceed total. */
    fun validateUnits(totalRaw: String, doneRaw: String): UnitErrors {
        val total = parseUnits(totalRaw)
        val done = parseUnits(doneRaw)
        val totalError = when {
            total == null -> "Total units must be a whole number"
            total < 0 || total > MAX_UNITS -> "Total units must be between 0 and $MAX_UNITS"
            else -> null
        }
        val doneError = when {
            done == null -> "Done units must be a whole number"
            done < 0 -> "Done units cannot be negative"
            totalError == null && done > total!! -> "Done units cannot be more than total units"
            else -> null
        }
        return UnitErrors(totalError, doneError)
    }

    /**
     * Status after an edit or a progress change:
     * finishing every unit means DONE, and any progress on a PLANNED item starts it.
     * Otherwise the status the user chose stands (items without units are managed by hand).
     */
    fun resolveStatus(chosen: String, done: Int, total: Int): String = when {
        total > 0 && done >= total -> LearningStatus.DONE
        // Units were added (or progress reduced) after finishing: an item with open units is not done.
        total > 0 && chosen == LearningStatus.DONE -> if (done > 0) LearningStatus.IN_PROGRESS else LearningStatus.PLANNED
        done > 0 && chosen == LearningStatus.PLANNED -> LearningStatus.IN_PROGRESS
        chosen in LearningStatus.all -> chosen
        else -> LearningStatus.PLANNED
    }

    fun canIncrement(done: Int, total: Int): Boolean = total > 0 && done < total

    /** Done units after a "+1" tap; never beyond the total. */
    fun increment(done: Int, total: Int): Int = if (canIncrement(done, total)) done + 1 else done.coerceIn(0, total.coerceAtLeast(0))

    fun progress(done: Int, total: Int): Float = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

    fun percent(done: Int, total: Int): Int = (progress(done, total) * 100).toInt()
}

/** Text rules shared by the knowledge forms. */
object KnowledgeText {
    /** Deck names are trimmed with inner whitespace collapsed so "Spanish  A1" and "Spanish A1" are one deck. */
    fun deckName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    /** Case-insensitive search; a blank query matches everything. */
    fun matches(query: String, vararg fields: String): Boolean {
        val q = query.trim()
        return q.isEmpty() || fields.any { it.contains(q, ignoreCase = true) }
    }
}
