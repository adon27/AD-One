package com.adone.app.feature.clients

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubItem
import com.adone.app.core.hub.HubSource
import com.adone.app.core.util.Dates
import com.adone.app.feature.clients.data.ClientsStore
import com.adone.app.feature.clients.domain.ClientRules

/** Clients, servers, websites and services in app-wide search; their renewal dates in "expiring soon". */
object ClientsHub : HubSource {
    override val name: String = CLIENTS_ROUTE

    override suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> {
        val clients = ClientsStore.get(c.appContext).load().clients
        return ClientRules.due(clients, fromMillis, toMillis) { Dates.startOfDayMillis(it) }.map { (r, at) ->
            HubItem(
                source = name, id = r.id, title = r.title + " renewal", detail = r.clientName + " · " + r.what,
                dueAt = at, route = clientRoute(r.clientId), kind = HubItem.EXPIRY, amountMinor = r.costMinor,
            )
        }
    }

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> {
        val clients = ClientsStore.get(c.appContext).load().clients
        return ClientRules.search(clients, query, limit.coerceIn(0, 100)).map { h ->
            HubHit(source = name, id = h.id, title = h.title, detail = h.detail, route = clientRoute(h.clientId), updatedAt = h.updatedAt)
        }
    }
}
