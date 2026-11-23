package com.adone.app.feature.expiry

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubItem
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.core.util.Dates
import com.adone.app.feature.expiry.data.ExpiryStore
import com.adone.app.feature.expiry.domain.ExpiryRules

/**
 * The feature's own entries for the briefing, search and the lists of what is due. Register once at app start.
 * Only its own entries: what it shows from other features reaches the hub through those features.
 */
object ExpiryHub : HubSource {
    override val name: String = EXPIRY_ROUTE

    override suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> =
        ExpiryStore.store.read(c.appContext).items.mapNotNull { i ->
            val at = Dates.startOfDayMillis(i.date)
            if (at < fromMillis || at >= toMillis) null
            else HubItem(source = name, id = i.id, title = i.title, detail = i.kind, dueAt = at, route = EXPIRY_ROUTE, kind = HubItem.EXPIRY)
        }

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> =
        ExpiryRules.search(ExpiryStore.store.read(c.appContext).items, query, limit).map { i ->
            HubHit(source = name, id = i.id, title = i.title, detail = "Expiry · ${i.kind}", route = EXPIRY_ROUTE, updatedAt = i.updatedAt)
        }

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val today = Dates.epochDayOf(now)
        val items = ExpiryStore.store.read(c.appContext).items
        val out = ArrayList<HubLine>()
        val expired = items.filter { it.date < today }
        if (expired.isNotEmpty()) {
            out += HubLine(name, if (expired.size == 1) "Expired: ${expired[0].title}" else "${expired.size} things have expired", EXPIRY_ROUTE, priority = 65)
        }
        val soon = items.filter { it.date in today..(today + 7) }.sortedBy { it.date }
        if (soon.isNotEmpty()) {
            out += HubLine(
                name,
                if (soon.size == 1) "${soon[0].title}: ${ExpiryRules.daysText(soon[0].date, today).lowercase()}" else "${soon.size} things expire within a week",
                EXPIRY_ROUTE, priority = 55,
            )
        }
        return out
    }
}
