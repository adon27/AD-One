package com.adone.app.feature.worklog.domain

/** One piece of logged work. Calendar date is an epoch day; money is in minor units (1/100). */
data class WorkEntry(
    val id: String,
    val day: Long,
    val client: String,
    val task: String,
    /** 1..[WorkRules.MAX_MINUTES]. */
    val minutes: Int,
    val billable: Boolean = true,
    /** Hourly rate in minor units; 0 = no rate. */
    val rateMinor: Long = 0,
    val tags: List<String> = emptyList(),
    /** Ticket number or other reference. */
    val ticket: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** A running timer. Only the start moment is stored, so it survives leaving the screen and the app being closed. */
data class WorkTimer(
    val startedAt: Long,
    val client: String,
    val task: String = "",
    val billable: Boolean = true,
    val rateMinor: Long = 0,
    val tags: List<String> = emptyList(),
    val ticket: String = "",
)

data class WorkData(val entries: List<WorkEntry> = emptyList(), val timer: WorkTimer? = null)

/** Totals of a set of entries. */
data class WorkSummary(val minutes: Int = 0, val billableMinutes: Int = 0, val amountMinor: Long = 0, val count: Int = 0)

/** Minutes of a timer that fall on one calendar day. */
data class DayMinutes(val day: Long, val minutes: Int)

/** Field-level validation errors for the entry form; all null means valid. */
data class WorkFormErrors(
    val client: String? = null,
    val task: String? = null,
    val duration: String? = null,
    val rate: String? = null,
    val day: String? = null,
) {
    val ok get() = client == null && task == null && duration == null && rate == null && day == null
}

/**
 * Where client names for the suggestions come from besides past entries. The application may set
 * [WorklogClientNames.provider] once at start (for example from the Clients & servers list); the work log
 * never imports another feature. When it is not set, suggestions come from past entries only.
 */
fun interface ClientNameProvider {
    suspend fun names(context: android.content.Context): List<String>
}

object WorklogClientNames {
    @Volatile var provider: ClientNameProvider? = null
}
