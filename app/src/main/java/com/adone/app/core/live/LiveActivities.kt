package com.adone.app.core.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Something that is happening right now and that the dashboard should show as "running":
 * a voice recording, a long export, etc. Timers that live in the database (focus sessions,
 * safety check-ins) are derived from their rows instead and do not need to publish here.
 *
 * @param route   where tapping the item goes (a module or tool route)
 * @param startedAt wall-clock millis when it started, for an elapsed-time display, or null
 * @param endsAt    wall-clock millis when it ends, for a countdown, or null
 * @param paused    true while it is paused (the elapsed display then stops at [elapsedMs])
 */
data class LiveActivity(
    val route: String,
    val title: String,
    val detail: String = "",
    val startedAt: Long? = null,
    val endsAt: Long? = null,
    val paused: Boolean = false,
    val elapsedMs: Long? = null,
)

/** Process-wide registry of in-memory running activities. Safe to call from any thread. */
object LiveActivities {
    private val _items = MutableStateFlow<Map<String, LiveActivity>>(emptyMap())
    val items: StateFlow<Map<String, LiveActivity>> = _items

    /** Publishes or updates the activity stored under [key]; pass null to remove it. */
    fun publish(key: String, activity: LiveActivity?) {
        _items.update { current -> if (activity == null) current - key else current + (key to activity) }
    }
}
