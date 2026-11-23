package com.adone.app.feature.bills

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubItem
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.bills.data.BillsStore
import com.adone.app.feature.bills.domain.BillMath
import com.adone.app.feature.bills.domain.Cycle
import kotlinx.coroutines.flow.first

/** Bills in the briefing, in search and in the lists of what is due. Register once at app start. */
object BillsHub : HubSource {
    override val name: String = BILLS_ROUTE

    override suspend fun due(c: AppContainer, fromMillis: Long, toMillis: Long): List<HubItem> =
        BillsStore.store.read(c.appContext).bills.filter { it.active }.mapNotNull { b ->
            val at = Dates.startOfDayMillis(b.nextDue)
            if (at < fromMillis || at >= toMillis) null
            else HubItem(
                source = name, id = b.id, title = b.name,
                detail = listOf(Cycle.describe(b.cycle, b.customDays), if (b.autoPay) "auto-pay" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                dueAt = at, route = BILLS_ROUTE, kind = HubItem.BILL, amountMinor = b.amountMinor,
            )
        }

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> =
        BillMath.search(BillsStore.store.read(c.appContext).bills, query, limit).map { b ->
            HubHit(source = name, id = b.id, title = b.name, detail = if (b.category.isBlank()) "Bill" else "Bill · ${b.category}", route = BILLS_ROUTE, updatedAt = b.updatedAt)
        }

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val today = Dates.epochDayOf(now)
        val active = BillsStore.store.read(c.appContext).bills.filter { it.active }
        if (active.isEmpty()) return emptyList()
        val symbol = safelyOrNull { c.settings.settings.first().currencySymbol } ?: "₹"
        fun sum(list: List<com.adone.app.feature.bills.domain.Bill>) = Money.format(list.sumOf { it.amountMinor }, symbol)
        val out = ArrayList<HubLine>()
        val overdue = active.filter { it.nextDue < today }
        if (overdue.isNotEmpty()) {
            out += HubLine(name, if (overdue.size == 1) "Bill overdue: ${overdue[0].name}, ${sum(overdue)}" else "${overdue.size} bills overdue, ${sum(overdue)} in all", BILLS_ROUTE, priority = 80)
        }
        val dueToday = active.filter { it.nextDue == today }
        if (dueToday.isNotEmpty()) {
            out += HubLine(name, if (dueToday.size == 1) "Bill due today: ${dueToday[0].name}, ${sum(dueToday)}" else "${dueToday.size} bills due today, ${sum(dueToday)} in all", BILLS_ROUTE, priority = 70)
        }
        val soon = active.filter { it.nextDue in (today + 1)..(today + 3) }
        if (soon.isNotEmpty()) {
            out += HubLine(name, if (soon.size == 1) "Bill due ${Dates.relative(soon[0].nextDue, today).lowercase()}: ${soon[0].name}, ${sum(soon)}" else "${soon.size} bills due in the next 3 days, ${sum(soon)} in all", BILLS_ROUTE, priority = 40)
        }
        return out
    }
}
