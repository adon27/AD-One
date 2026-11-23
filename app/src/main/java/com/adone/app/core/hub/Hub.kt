package com.adone.app.core.hub

import com.adone.app.core.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The hub lets features that keep their own storage (bills, work log, websites…) show up in the places that
 * look across the whole app (morning briefing, search, "expiring soon", home-screen widgets) without any
 * feature importing another. A feature implements [HubSource]; the application registers it once at start.
 */

/** Something with a date: a bill to pay, a document that expires, money to collect, a renewal. */
data class HubItem(
    /** [HubSource.name] of the feature that owns it. */
    val source: String,
    val id: String,
    val title: String,
    /** One short line: who, how much, what kind. Never a secret. */
    val detail: String,
    /** Epoch millis of the day (or moment) it is due or expires. */
    val dueAt: Long,
    /** Navigation route that shows it (a route from core.ui.Routes or below it). */
    val route: String,
    val kind: String,
    /** Amount in minor units (paise) when money is involved; null otherwise. */
    val amountMinor: Long? = null,
) {
    companion object {
        const val BILL = "BILL"
        const val EXPIRY = "EXPIRY"
        const val DEBT = "DEBT"
        const val WORK = "WORK"
        const val OTHER = "OTHER"
    }
}

/** One search result from a feature's own storage. */
data class HubHit(
    val source: String,
    val id: String,
    val title: String,
    /** What it is, in a few words ("Bill", "Client", "Snippet"). */
    val detail: String,
    val route: String,
    val updatedAt: Long,
)

/** One line for the morning briefing ("Kochi: 29°, rain after 4 pm"). Higher [priority] is shown first. */
data class HubLine(val source: String, val text: String, val route: String, val priority: Int = 0)

/** Implement only what the feature has; every method defaults to "nothing". Must not throw for ordinary reasons. */
interface HubSource {
    /** Short stable name, normally the feature's route ("bills"). */
    val name: String

    /** Items due or expiring with fromMillis <= dueAt < toMillis. Overdue items are asked for with fromMillis = 0. */
    suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> = emptyList()

    /** Case-insensitive substring search over names and notes. Never searches secrets. */
    suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> = emptyList()

    /** Lines for today's briefing. Must work offline (use what is cached) and be quick. */
    suspend fun today(c: AppContainer, now: Long): List<HubLine> = emptyList()
}

object Hub {
    private const val SOURCE_TIMEOUT_MS = 4_000L
    private val registered = CopyOnWriteArrayList<HubSource>()

    val sources: List<HubSource> get() = registered

    /** Registering the same name again replaces the earlier source. */
    fun register(vararg source: HubSource) {
        for (s in source) {
            registered.removeAll { it.name == s.name }
            registered += s
        }
    }

    /** For tests. */
    fun clear() = registered.clear()

    /** A source that fails or is slow contributes nothing; the others are still shown. */
    private suspend fun <T> each(block: suspend (HubSource) -> List<T>): List<T> {
        val out = ArrayList<T>()
        for (s in registered) {
            try {
                withTimeoutOrNull(SOURCE_TIMEOUT_MS) { block(s) }?.let { out += it }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // left out
            }
        }
        return out
    }

    suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> =
        each { it.due(c, fromMillis, toMillis) }.filter { it.dueAt in fromMillis until toMillis }.sortedBy { it.dueAt }

    suspend fun search(c: AppContainer, query: String, limitPerSource: Int = 30): List<HubHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return each { it.search(c, q, limitPerSource).take(limitPerSource) }.sortedByDescending { it.updatedAt }
    }

    suspend fun today(c: AppContainer, now: Long): List<HubLine> =
        each { it.today(c, now) }.sortedByDescending { it.priority }
}
