package com.adone.app.feature.faith

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.faith.data.FaithContent
import com.adone.app.feature.faith.data.FaithStore
import com.adone.app.feature.faith.domain.FaithBriefing
import com.adone.app.feature.faith.domain.FaithMarks
import com.adone.app.feature.faith.domain.Lectionaries
import com.adone.app.feature.faith.domain.OnlineBible
import com.adone.app.feature.faith.domain.Psalms
import com.adone.app.feature.faith.domain.Saints
import com.adone.app.feature.faith.domain.Translations

/** Faith in the briefing ("today's readings") and in search (prayers, saints, notes on verses). Register once at app start. */
object FaithHub : HubSource {
    override val name: String = FAITH_ROUTE

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val context = c.appContext
        val day = Dates.epochDayOf(now)
        val index = safelyOrNull { FaithContent.index(context, Translations.DRB) }
        val bookName: (String) -> String = { code -> index?.book(code)?.name ?: OnlineBible.ESV_NAMES[code] ?: code }
        val lect = safelyOrNull { FaithContent.lectionary(context) }?.day(Lectionaries.iso(day))
        val saint = safelyOrNull { FaithContent.saints(context) }?.let { Saints.forDate(it, Dates.date(day)).firstOrNull() }
        val text = FaithBriefing.line(lect, saint?.let { s -> s.name.en.ifBlank { s.name.ml } }, bookName) ?: return emptyList()
        return listOf(HubLine(name, text, FAITH_ROUTE, priority = 30))
    }

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> {
        val context = c.appContext
        val out = ArrayList<HubHit>()
        val q = query.trim()
        if (q.isEmpty()) return out
        safelyOrNull { FaithContent.prayers(context) }?.let { book ->
            book.prayers.filter { it.title.contains(q) }.take(limit).forEach {
                out += HubHit(name, "prayer:${it.id}", it.title.en.ifBlank { it.title.ml }, "Prayer", FaithRoutes.prayer(it.id), 0)
            }
        }
        safelyOrNull { FaithContent.saints(context) }?.let { book ->
            book.all.filter { it.saint.name.contains(q) }.distinctBy { it.saint.id }.take(limit).forEach {
                out += HubHit(name, "saint:${it.saint.id}", it.saint.name.en.ifBlank { it.saint.name.ml }, "Saint · ${Saints.dayLabel(it.day)}", FaithRoutes.saint(it.day, it.saint.id), 0)
            }
        }
        val state = safelyOrNull { FaithStore.store.read(context) }
        if (state != null) {
            val index = safelyOrNull { FaithContent.index(context, Translations.DRB) }
            for (m in FaithMarks.searchNotes(state, q, limit)) {
                val book = index?.book(m.code)?.name ?: OnlineBible.ESV_NAMES[m.code] ?: m.code
                val where = if (m.code == Psalms.CODE) Psalms.readerTitle("Psalm", m.chapter) + ":${m.verse}" else "$book ${m.chapter}:${m.verse}"
                out += HubHit(name, "note:${m.code}.${m.chapter}.${m.verse}", m.mark.note.lineSequence().first().take(80), "Bible note · $where", FaithRoutes.read(m.code, m.chapter, m.verse), m.mark.updatedAt)
            }
        }
        return out.take(limit)
    }
}
