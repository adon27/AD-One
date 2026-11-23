package com.adone.app.feature.news

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.news.data.NewsRepository
import com.adone.app.feature.news.domain.Briefing
import com.adone.app.feature.news.domain.BriefingInput
import com.adone.app.feature.news.domain.CachedSection
import com.adone.app.feature.news.domain.NewsSections
import com.adone.app.feature.news.domain.NewsText

/**
 * Headlines for the morning briefing, taken from what the Daily News tool last downloaded. Nothing is
 * fetched here: the news is only ever downloaded while that tool is open, so when it has not been opened
 * in the last day there are no lines.
 */
object NewsHub : HubSource {
    override val name: String = NEWS_ROUTE

    const val MAX_HEADLINES = 3
    /** Headlines downloaded longer ago than this are yesterday's news. */
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000
    private const val TOP_PRIORITY = 10
    private const val MAX_HEADLINE_CHARS = 140

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val repo = safelyOrNull { NewsRepository(c) } ?: return emptyList()
        val hidden = safelyOrNull { repo.hidden } ?: NewsSections.DEFAULT_HIDDEN
        val catalogue = safelyOrNull { NewsSections.builtIn(repo.place) } ?: return emptyList()
        val cached = ArrayList<Pair<String, CachedSection>>()
        for (key in NewsSections.BRIEFING) {
            if (key != NewsSections.TOP && key in hidden) continue
            val section = catalogue.firstOrNull { it.key == key } ?: continue
            safelyOrNull { repo.cached(section) }?.let { cached += section.title to it }
        }
        return safelyOrNull { headlines(cached, now) }.orEmpty()
            .mapIndexed { i, title -> HubLine(name, title, NEWS_ROUTE, TOP_PRIORITY - i) }
    }

    /**
     * The first [MAX_HEADLINES] stories of the digest built from [sections] (title to what is cached, most
     * important section first), leaving out sections downloaded more than [MAX_AGE_MS] ago.
     */
    fun headlines(sections: List<Pair<String, CachedSection>>, now: Long): List<String> {
        val recent = sections.filter { (_, section) -> now - section.fetchedAt in -5 * NewsText.MINUTE..MAX_AGE_MS }
        if (recent.isEmpty()) return emptyList()
        val digest = Briefing.build(recent.mapIndexed { i, (title, section) -> BriefingInput("s$i", title, section.items) })
        return digest.asSequence().flatMap { it.stories.asSequence() }
            .map { NewsText.clean(it.item.title).take(MAX_HEADLINE_CHARS) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_HEADLINES)
            .toList()
    }
}
