package com.adone.app.feature.runbooks

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubSource
import com.adone.app.feature.runbooks.data.RunbooksStore
import com.adone.app.feature.runbooks.domain.RunbookRules

/** Runbooks in app-wide search. */
object RunbooksHub : HubSource {
    override val name: String = RUNBOOKS_ROUTE

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> {
        val books = RunbooksStore.get(c.appContext).load().runbooks
        return RunbookRules.search(books, query, limit.coerceIn(0, 100)).map { b ->
            HubHit(
                source = name, id = b.id, title = b.title,
                detail = "Runbook · " + (if (b.steps.size == 1) "1 step" else "${b.steps.size} steps") + (if (b.tag.isBlank()) "" else " · " + b.tag),
                route = runbookRoute(b.id), updatedAt = b.updatedAt,
            )
        }
    }
}
