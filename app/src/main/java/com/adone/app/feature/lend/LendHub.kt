package com.adone.app.feature.lend

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubItem
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.lend.data.LendStore
import com.adone.app.feature.lend.domain.Direction
import com.adone.app.feature.lend.domain.LendMath
import kotlinx.coroutines.flow.first

/** Money owed in the briefing, in search and in the lists of what is due. Register once at app start. */
object LendHub : HubSource {
    override val name: String = LEND_ROUTE

    override suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> =
        LendStore.store.read(c.appContext).entries.mapNotNull { e ->
            val due = e.dueDate ?: return@mapNotNull null
            if (e.isSettled) return@mapNotNull null
            val at = Dates.startOfDayMillis(due)
            if (at < fromMillis || at >= toMillis) null
            else HubItem(
                source = name, id = e.id,
                title = if (e.direction == Direction.I_OWE) "You owe ${e.person}" else "${e.person} owes you",
                detail = e.note.replace('\n', ' ').take(80).ifBlank { "Money to settle" },
                dueAt = at, route = LEND_ROUTE, kind = HubItem.DEBT, amountMinor = e.outstandingMinor,
            )
        }

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> =
        LendMath.search(LendStore.store.read(c.appContext).entries, query, limit).map { e ->
            HubHit(
                source = name, id = e.id, title = e.person,
                detail = if (e.direction == Direction.I_OWE) "You owe" else "Owes you", route = LEND_ROUTE, updatedAt = e.updatedAt,
            )
        }

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val today = Dates.epochDayOf(now)
        val late = LendStore.store.read(c.appContext).entries.filter { e -> !e.isSettled && e.dueDate != null && e.dueDate <= today }
        if (late.isEmpty()) return emptyList()
        val symbol = safelyOrNull { c.settings.settings.first().currencySymbol } ?: "₹"
        val out = ArrayList<HubLine>()
        val toCollect = late.filter { it.direction != Direction.I_OWE }
        val toPay = late.filter { it.direction == Direction.I_OWE }
        if (toCollect.isNotEmpty()) {
            out += HubLine(name, "To collect: ${Money.format(toCollect.sumOf { it.outstandingMinor }, symbol)} due from ${people(toCollect.map { it.person })}", LEND_ROUTE, priority = 45)
        }
        if (toPay.isNotEmpty()) {
            out += HubLine(name, "To pay back: ${Money.format(toPay.sumOf { it.outstandingMinor }, symbol)} due to ${people(toPay.map { it.person })}", LEND_ROUTE, priority = 60)
        }
        return out
    }

    private fun people(names: List<String>): String {
        val distinct = names.distinctBy { it.lowercase() }
        return if (distinct.size <= 2) distinct.joinToString(" and ") else "${distinct.size} people"
    }
}
