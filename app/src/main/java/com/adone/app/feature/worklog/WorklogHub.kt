package com.adone.app.feature.worklog

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.feature.worklog.data.WorkStore
import com.adone.app.feature.worklog.domain.WorkExport
import com.adone.app.feature.worklog.domain.WorkRules

/** The work log in app-wide search, and a briefing line while a timer is running. */
object WorklogHub : HubSource {
    override val name: String = WORKLOG_ROUTE

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> {
        val data = WorkStore.get(c.appContext).load()
        return WorkRules.search(data.entries, query, limit.coerceIn(0, 100)).map { e ->
            HubHit(
                source = name, id = e.id, title = e.task.take(80).ifBlank { e.client },
                detail = "Work log · " + e.client.ifBlank { WorkRules.NO_CLIENT } + " · " + WorkExport.isoDate(e.day),
                route = WORKLOG_ROUTE, updatedAt = e.updatedAt,
            )
        }
    }

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val timer = WorkStore.get(c.appContext).load().timer ?: return emptyList()
        return listOf(HubLine(source = name, text = WorkRules.timerLine(timer, now), route = WORKLOG_ROUTE, priority = 5))
    }
}
