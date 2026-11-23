package com.adone.app.feature.news

import com.adone.app.feature.news.domain.CachedSection
import com.adone.app.feature.news.domain.NewsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsHubTest {
    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000

    private fun item(title: String, n: Int) = NewsItem(title, "https://example.com/story/$n", "Example Times", null)

    private fun section(fetchedAt: Long, vararg titles: String) =
        CachedSection(fetchedAt, "Google News", "", titles.mapIndexed { i, t -> item(t, (fetchedAt % 1000).toInt() * 100 + i) })

    @Test fun theFirstHeadlinesOfTheMostImportantSectionAreUsed() {
        val top = section(now - hour, "Monsoon reaches the coast early", "Parliament passes the budget", "Cricket final ends in a tie", "New metro line opens")
        val world = section(now - hour - 1, "Summit agrees on climate fund")
        val lines = NewsHub.headlines(listOf("Top stories" to top, "World" to world), now)
        assertEquals(listOf("Monsoon reaches the coast early", "Parliament passes the budget", "Cricket final ends in a tie"), lines)
    }

    @Test fun yesterdaysDownloadIsNotNews() {
        val old = section(now - 25 * hour, "Something that happened")
        assertTrue(NewsHub.headlines(listOf("Top stories" to old), now).isEmpty())
        val fresh = section(now - 2 * hour, "Summit agrees on climate fund")
        assertEquals(listOf("Summit agrees on climate fund"), NewsHub.headlines(listOf("Top stories" to old, "World" to fresh), now))
    }

    @Test fun nothingCachedGivesNothing() {
        assertTrue(NewsHub.headlines(emptyList(), now).isEmpty())
        assertTrue(NewsHub.headlines(listOf("Top stories" to CachedSection(now, "", "", emptyList())), now).isEmpty())
    }

    @Test fun headlinesAreBoundedAndOnOneLine() {
        val odd = section(now, "A very long headline " + "x".repeat(5_000), "Two\nlines\there")
        val lines = NewsHub.headlines(listOf("Top stories" to odd), now)
        assertTrue(lines.size <= NewsHub.MAX_HEADLINES)
        assertTrue(lines.all { it.length <= 140 && !it.contains('\n') && !it.contains('\t') })
    }
}
