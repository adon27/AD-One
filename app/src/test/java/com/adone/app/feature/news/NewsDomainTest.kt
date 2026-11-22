package com.adone.app.feature.news

import com.adone.app.feature.news.domain.Briefing
import com.adone.app.feature.news.domain.BriefingInput
import com.adone.app.feature.news.domain.CachedSection
import com.adone.app.feature.news.domain.NewsCache
import com.adone.app.feature.news.domain.NewsItem
import com.adone.app.feature.news.domain.NewsSections
import com.adone.app.feature.news.domain.NewsText
import com.adone.app.feature.news.domain.RssParser
import com.adone.app.feature.news.domain.Story
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class NewsDomainTest {

    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    /** "Now" for every test: Sunday 22 Nov 2026, 06:10 UTC. */
    private val now = at("2026-11-22T06:10:00Z")
    private val minute = NewsText.MINUTE
    private val hour = NewsText.HOUR
    private val day = NewsText.DAY

    // ── Fixtures ──

    private val googleXml = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/">
        <channel>
        <generator>NFE/5.0</generator>
        <title>Top stories - Google News</title>
        <link>https://news.google.com/?hl=en-IN&amp;gl=IN&amp;ceid=IN:en</link>
        <language>en-IN</language>
        <lastBuildDate>Sun, 22 Nov 2026 06:10:00 GMT</lastBuildDate>
        <description>Google News</description>
        <item>
        <title>Kerala rain: Red alert in three districts as IMD warns of heavy showers - The Hindu</title>
        <link>https://news.google.com/rss/articles/CBMiK2h0dHBzOi8vZXhhbXBsZQ?oc=5&amp;hl=en-IN</link>
        <guid isPermaLink="false">CBMiK2h0dHBzOi8vZXhhbXBsZQ</guid>
        <pubDate>Sun, 22 Nov 2026 05:30:00 GMT</pubDate>
        <description>&lt;a href="https://news.google.com/rss/articles/CBMiK2h0dHBzOi8vZXhhbXBsZQ?oc=5" target="_blank"&gt;Kerala rain: Red alert in three districts as IMD warns of heavy showers&lt;/a&gt;&amp;nbsp;&amp;nbsp;&lt;font color="#6f6f6f"&gt;The Hindu&lt;/font&gt;</description>
        <source url="https://www.thehindu.com">The Hindu</source>
        </item>
        <item>
        <title>Markets close higher; Sensex up 300 points - Mint - Business Standard</title>
        <link>https://news.google.com/rss/articles/CBMiMARKETS?oc=5</link>
        <guid isPermaLink="false">CBMiMARKETS</guid>
        <pubDate>Sun, 22 Nov 2026 04:00:00 GMT</pubDate>
        <description>&lt;ol&gt;&lt;li&gt;&lt;a href="https://news.google.com/rss/articles/CBMiMARKETS?oc=5"&gt;Markets close higher; Sensex up 300 points - Mint&lt;/a&gt;&amp;nbsp;&amp;nbsp;&lt;font color="#6f6f6f"&gt;Business Standard&lt;/font&gt;&lt;/li&gt;&lt;li&gt;&lt;a href="https://news.google.com/rss/articles/OTHER"&gt;Nifty ends above 25,000&lt;/a&gt;&amp;nbsp;&amp;nbsp;&lt;font color="#6f6f6f"&gt;Moneycontrol&lt;/font&gt;&lt;/li&gt;&lt;/ol&gt;</description>
        <source url="https://www.business-standard.com">Business Standard</source>
        </item>
        <item>
        <title>AT&amp;T &amp; partners unveil &#x20B9;5,000 crore plan &#8211; report - Reuters India</title>
        <link>https://news.google.com/rss/articles/CBMiATT?oc=5</link>
        <pubDate>Sat, 21 Nov 2026 18:15:00 GMT</pubDate>
        <description>&lt;a href="https://news.google.com/rss/articles/CBMiATT?oc=5"&gt;AT&amp;amp;T &amp;amp; partners unveil plan&lt;/a&gt;</description>
        <source url="https://www.reuters.com">Reuters India</source>
        </item>
        <item>
        <link>https://news.google.com/rss/articles/NOTITLE</link>
        <pubDate>Sat, 21 Nov 2026 18:15:00 GMT</pubDate>
        </item>
        <item>
        <title>Click here - Bad</title>
        <link>javascript:alert(1)</link>
        <guid>javascript:alert(1)</guid>
        <source url="https://bad.example">Bad</source>
        </item>
        </channel>
        </rss>
    """.trimIndent()

    private val hinduXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss xmlns:atom="http://www.w3.org/2005/Atom" xmlns:media="http://search.yahoo.com/mrss/" version="2.0">
        <channel>
        <title><![CDATA[Kerala News: Latest Kerala News Headlines | The Hindu]]></title>
        <link>https://www.thehindu.com/news/national/kerala/</link>
        <atom:link href="https://www.thehindu.com/news/national/kerala/feeder/default.rss" rel="self" type="application/rss+xml"/>
        <item>
        <title><![CDATA[Sabarimala pilgrimage: Devaswom Board tightens crowd control at Pampa]]></title>
        <description><![CDATA[<p>Virtual queue bookings capped at 70,000 a day. Spot booking counters will remain open at Nilakkal.</p>]]></description>
        <link><![CDATA[https://www.thehindu.com/news/national/kerala/sabarimala-crowd-control/article70012345.ece]]></link>
        <guid isPermaLink="false">article-70012345</guid>
        <category><![CDATA[Kerala]]></category>
        <pubDate><![CDATA[Sun, 22 Nov 2026 10:45:12 +0530]]></pubDate>
        <media:content height="675" medium="image" url="https://th-i.thgim.com/public/x.jpg" width="1200"/>
        </item>
        <item>
        <title><![CDATA[Explained - Why onion prices are rising]]></title>
        <description><![CDATA[ ]]></description>
        <link>https://www.thehindu.com/news/national/kerala/onion-prices/article70012399.ece</link>
        <pubDate>Sun, 22 Nov 2026 09:00:00 +0530</pubDate>
        </item>
        </channel>
        </rss>
    """.trimIndent()

    private val bbcXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:media="http://search.yahoo.com/mrss/" version="2.0">
        <channel>
        <title><![CDATA[BBC News]]></title>
        <description><![CDATA[BBC News - World]]></description>
        <link>https://www.bbc.co.uk/news/world</link>
        <image><url>https://news.bbcimg.co.uk/nol/shared/img/bbc_news_120x60.gif</url><title>BBC News</title><link>https://www.bbc.co.uk/news/world</link></image>
        <item>
        <title><![CDATA[UN climate talks end with last-minute deal]]></title>
        <description><![CDATA[Negotiators agreed a compromise text after two nights of overtime talks in Belém.]]></description>
        <link>https://www.bbc.com/news/articles/c0abc123def?at_medium=RSS&amp;at_campaign=rss</link>
        <guid isPermaLink="false">https://www.bbc.com/news/articles/c0abc123def#0</guid>
        <pubDate>Sat, 21 Nov 2026 22:04:51 GMT</pubDate>
        <media:thumbnail width="240" height="135" url="https://ichef.bbci.co.uk/x.jpg"/>
        </item>
        </channel>
        </rss>
    """.trimIndent()

    private fun feed(items: String) = "<rss version=\"2.0\"><channel><title>Feed</title>$items</channel></rss>"

    private fun news(title: String, source: String, link: String, publishedAt: Long? = now) = NewsItem(title, link, source, publishedAt)

    /** A headline that shares no word with any other number's headline. */
    private fun words(i: Int) = "w${i}a w${i}b w${i}c w${i}d"

    // ── RSS parsing ──

    @Test fun googleNews_readsItems_andDropsUnusableOnes() {
        val items = RssParser.parse(googleXml, now = now)
        assertEquals(3, items.size)
        val first = items[0]
        assertEquals("Kerala rain: Red alert in three districts as IMD warns of heavy showers", first.title)
        assertEquals("The Hindu", first.source)
        assertEquals("https://news.google.com/rss/articles/CBMiK2h0dHBzOi8vZXhhbXBsZQ?oc=5&hl=en-IN", first.link)
        assertEquals(at("2026-11-22T05:30:00Z"), first.publishedAt)
        // Google's description only repeats the headline, so there is no snippet.
        assertEquals("", first.snippet)
    }

    @Test fun googleNews_publisherIsTakenFromSource_evenWhenHeadlineHasADash() {
        val item = RssParser.parse(googleXml, now = now)[1]
        assertEquals("Markets close higher; Sensex up 300 points - Mint", item.title)
        assertEquals("Business Standard", item.source)
        assertEquals("", item.snippet)
    }

    @Test fun entities_areDecoded() {
        val item = RssParser.parse(googleXml, now = now)[2]
        assertEquals("AT&T & partners unveil ₹5,000 crore plan – report", item.title)
        assertEquals("Reuters India", item.source)
    }

    @Test fun theHindu_cdata_htmlDescription_andOffsetDate() {
        val items = RssParser.parse(hinduXml, "The Hindu", now)
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("Sabarimala pilgrimage: Devaswom Board tightens crowd control at Pampa", first.title)
        assertEquals("The Hindu", first.source)
        assertEquals("https://www.thehindu.com/news/national/kerala/sabarimala-crowd-control/article70012345.ece", first.link)
        assertEquals(at("2026-11-22T05:15:12Z"), first.publishedAt)
        // One sentence only, tags removed.
        assertEquals("Virtual queue bookings capped at 70,000 a day.", first.snippet)
        // A publisher's own headline keeps its dash: nothing is split off.
        assertEquals("Explained - Why onion prices are rising", items[1].title)
        assertEquals("The Hindu", items[1].source)
        assertEquals("", items[1].snippet)
    }

    @Test fun bbc_singleSentenceDescription_andEscapedLink() {
        val items = RssParser.parse(bbcXml, "BBC News", now)
        assertEquals(1, items.size)
        assertEquals("UN climate talks end with last-minute deal", items[0].title)
        assertEquals("BBC News", items[0].source)
        assertEquals("https://www.bbc.com/news/articles/c0abc123def?at_medium=RSS&at_campaign=rss", items[0].link)
        assertEquals(at("2026-11-21T22:04:51Z"), items[0].publishedAt)
        assertEquals("Negotiators agreed a compromise text after two nights of overtime talks in Belém.", items[0].snippet)
    }

    @Test fun missingFields() {
        val xml = feed(
            "<item><title>No date on this one at all</title><link>https://example.org/a</link></item>" +
                "<item><title>Only a permalink guid here</title><guid isPermaLink=\"true\">https://example.org/b</guid></item>" +
                "<item><title>No link anywhere</title></item>" +
                "<item><title></title><link>https://example.org/c</link></item>" +
                "<item><title>Empty link element</title><link></link></item>"
        )
        val items = RssParser.parse(xml, "Example", now)
        assertEquals(listOf("https://example.org/a", "https://example.org/b"), items.map { it.link })
        assertNull(items[0].publishedAt)
        assertEquals("Example", items[0].source)
    }

    @Test fun atomEntry_isRead() {
        val xml = "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>Atom</title><entry><title>Atom story headline here</title>" +
            "<link rel=\"alternate\" href=\"https://example.org/atom?a=1&amp;b=2\"/><updated>2026-11-22T05:00:00Z</updated>" +
            "<summary>Short.</summary></entry></feed>"
        val items = RssParser.parse(xml, now = now)
        assertEquals(1, items.size)
        assertEquals("Atom story headline here", items[0].title)
        assertEquals("https://example.org/atom?a=1&b=2", items[0].link)
        assertEquals(at("2026-11-22T05:00:00Z"), items[0].publishedAt)
        assertEquals("", items[0].source)
    }

    @Test fun htmlAndScriptInTitle_areRemoved() {
        val xml = feed("<item><title><![CDATA[Budget <b>2026</b>: what changes<script>alert(1)</script> for you]]></title><link>https://example.org/b</link></item>")
        assertEquals("Budget 2026: what changes for you", RssParser.parse(xml, "Example", now)[0].title)
    }

    @Test fun truncatedFile_keepsCompleteItems() {
        val second = googleXml.indexOf("<item>", googleXml.indexOf("<item>") + 1)
        assertEquals(1, RssParser.parse(googleXml.substring(0, second + 40), now = now).size)
        // Cut in the middle of a tag, and in the middle of the first item.
        assertEquals(0, RssParser.parse(googleXml.substring(0, googleXml.indexOf("<item>") + 3), now = now).size)
        assertEquals(0, RssParser.parse(googleXml.substring(0, googleXml.indexOf("<pubDate>Sun, 22 Nov 2026 05")), now = now).size)
    }

    @Test fun garbage_neverThrows() {
        assertTrue(RssParser.parse("", now = now).isEmpty())
        assertTrue(RssParser.parse("not xml at all", now = now).isEmpty())
        // Over the 2 MB cap: refused outright, however valid it looks.
        val huge = "<item><title>x</title>".repeat(250_000)
        assertTrue(huge.length > 5_000_000)
        assertTrue(RssParser.parse(huge, now = now).isEmpty())
        // Under the cap but hostile: unclosed items, unclosed tags, noise.
        assertTrue(RssParser.parse("<item>".repeat(300_000), now = now).isEmpty())
        assertTrue(RssParser.parse("<<<item <".repeat(200_000), now = now).isEmpty())
        val random = java.util.Random(7)
        val alphabet = "<>/&;itemlnk \n\"'=![CDATA]#x0"
        val noise = buildString { repeat(1_000_000) { append(alphabet[random.nextInt(alphabet.length)]) } }
        RssParser.parse(noise, now = now) // must simply return
    }

    @Test fun deepNesting_doesNotOverflow() {
        val xml = "<a>".repeat(50_000) + "<item><title>Deep but fine headline</title><link>https://example.org/deep</link></item>" + "</a>".repeat(50_000)
        assertEquals(1, RssParser.parse(xml, "Example", now).size)
    }

    @Test fun oversizedItem_isSkipped_laterItemsStillRead() {
        val xml = feed(
            "<item><title>Huge</title><description>" + "x".repeat(60_000) + "</description><link>https://example.org/huge</link></item>" +
                "<item><title>Normal sized headline</title><link>https://example.org/ok</link></item>"
        )
        assertEquals(listOf("https://example.org/ok"), RssParser.parse(xml, "Example", now).map { it.link })
    }

    @Test fun hostileLinks_areDropped() {
        val bad = listOf(
            "javascript:alert(1)", "intent://scan/#Intent;scheme=zxing;end", "file:///data/data/com.adone.app/databases/adone.db",
            "content://com.adone.app.files/x", "data:text/html,hi", "ftp://example.org/a", "//example.org/a", "example.org/a",
            "https://user:pass@evil.example/", "https://localhost/x", "http://192.168.1.1/admin", "https://exa mple.com/",
            "https://news.example.com:99999x/", "https://", "https://example.org/\"onload=", "",
        )
        for (link in bad) assertNull(link, NewsText.safeLink(link))
        val xml = feed(bad.mapIndexed { i, link -> "<item><title>Hostile headline number $i</title><link>${link.replace("&", "&amp;").replace("<", "&lt;")}</link></item>" }.joinToString(""))
        assertTrue(RssParser.parse(xml, "Example", now).isEmpty())

        assertEquals("https://ok.example.com/a", NewsText.safeLink("  https://ok.example.com/a  "))
        assertEquals("https://Example.com/Path", NewsText.safeLink("HTTPS://Example.com/Path"))
        assertEquals("http://plain.example.com/a", NewsText.safeLink("http://plain.example.com/a"))
        assertEquals("https://news.example.com:8443/x?y=1#z", NewsText.safeLink("https://news.example.com:8443/x?y=1#z"))
        assertNull(NewsText.safeLink(null))
        assertNull(NewsText.safeLink("https://example.org/" + "a".repeat(3000)))
    }

    @Test fun atMostSixtyItems_andRepeatedLinksOnce() {
        val many = feed((1..100).joinToString("") { "<item><title>Headline number $it here</title><link>https://example.org/$it</link></item>" })
        assertEquals(RssParser.MAX_ITEMS, RssParser.parse(many, "Example", now).size)
        val repeated = feed("<item><title>Same story once</title><link>https://example.org/s</link></item>".repeat(3))
        assertEquals(1, RssParser.parse(repeated, "Example", now).size)
    }

    @Test fun futureDates_areNowOrDropped() {
        fun dated(date: String) = RssParser.parse(feed("<item><title>Dated headline here</title><link>https://example.org/d</link><pubDate>$date</pubDate></item>"), "Example", now)[0].publishedAt
        assertEquals(now, dated("2026-11-22T06:20:00Z"))
        assertNull(dated("2026-11-25T06:20:00Z"))
        assertNull(dated("soon"))
    }

    // ── Headline and publisher ──

    @Test fun splitTitle_withKnownPublisher() {
        assertEquals(NewsText.Headline("A - B", "The Hindu"), NewsText.splitTitle("A - B - The Hindu", "The Hindu", guess = false))
        assertEquals(NewsText.Headline("Headline here", "Mint - Lounge"), NewsText.splitTitle("Headline here - Mint - Lounge", "Mint - Lounge", guess = false))
        assertEquals(NewsText.Headline("Story text", "The Hindu"), NewsText.splitTitle("Story text - the hindu", "The Hindu", guess = false))
        assertEquals(NewsText.Headline("Story text", "NDTV"), NewsText.splitTitle("Story text | NDTV", "NDTV", guess = false))
        // Nothing to remove: the headline is kept whole.
        assertEquals(NewsText.Headline("Plain headline", "BBC News"), NewsText.splitTitle("Plain headline", "BBC News", guess = false))
        assertEquals(NewsText.Headline("The Hindu", "The Hindu"), NewsText.splitTitle("The Hindu", "The Hindu", guess = false))
    }

    @Test fun splitTitle_guessesOnlyWhenAsked_andOnlyNames() {
        assertEquals(NewsText.Headline("Headline about something", "NDTV"), NewsText.splitTitle("Headline about something - NDTV", "", guess = true))
        assertEquals(NewsText.Headline("Headline about something - NDTV", ""), NewsText.splitTitle("Headline about something - NDTV", "", guess = false))
        val sentence = "India wins the series - what a finish it was for everyone there."
        assertEquals(NewsText.Headline(sentence, ""), NewsText.splitTitle(sentence, "", guess = true))
        assertEquals(NewsText.Headline("No dash at all", ""), NewsText.splitTitle("No dash at all", "", guess = true))
    }

    @Test fun decodeEntities_knownOnly() {
        assertEquals("Tom & Jerry’s ₹500 &unknown; & done", NewsText.decodeEntities("Tom &amp; Jerry&#8217;s &#x20B9;500 &unknown; & done"))
        assertEquals("a b", NewsText.clean(NewsText.decodeEntities("a&nbsp;&#10;b")))
        assertEquals("&#xZZ;", NewsText.decodeEntities("&#xZZ;"))
    }

    @Test fun snippet_rules() {
        assertEquals("", NewsText.snippet("Kerala rain: red alert The Hindu", "Kerala rain: Red alert"))
        assertEquals("", NewsText.snippet("Too short.", "Something else entirely"))
        assertEquals("First sentence of the summary is here.", NewsText.snippet("First sentence of the summary is here. Second one follows.", "Other headline"))
        val long = NewsText.snippet("word ".repeat(80).trim(), "Different")
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= NewsText.MAX_SNIPPET + 1)
    }

    // ── Dates and relative time ──

    @Test fun parseDate_rssForms() {
        val expected = at("2026-11-22T05:30:00Z")
        assertEquals(expected, NewsText.parseDate("Sun, 22 Nov 2026 05:30:00 GMT"))
        assertEquals(expected, NewsText.parseDate("22 Nov 2026 11:00:00 +0530"))
        assertEquals(expected, NewsText.parseDate("Sun, 22 Nov 26 05:30 GMT"))
        assertEquals(expected, NewsText.parseDate("Sun, 22 Nov 2026 00:30:00 EST"))
        assertEquals(expected, NewsText.parseDate("Sun 22 Nov 2026 05:30:00 UT"))
        assertEquals(expected, NewsText.parseDate("  Sun, 22 Nov 2026 11:00:00 IST "))
        assertEquals(expected, NewsText.parseDate("Sun, 22 November 2026 05:30:00 Z"))
    }

    @Test fun parseDate_isoForms() {
        val expected = at("2026-11-22T05:30:00Z")
        assertEquals(expected, NewsText.parseDate("2026-11-22T05:30:00Z"))
        assertEquals(expected, NewsText.parseDate("2026-11-22T11:00:00+05:30"))
        assertEquals(expected, NewsText.parseDate("2026-11-22T11:00:00+0530"))
        assertEquals(expected, NewsText.parseDate("2026-11-22 05:30:00"))
        assertEquals(expected + 123, NewsText.parseDate("2026-11-22T05:30:00.123Z"))
        assertEquals(at("2026-11-22T00:00:00Z"), NewsText.parseDate("2026-11-22"))
    }

    @Test fun parseDate_rejectsNonsense() {
        for (text in listOf("", "yesterday", "32 Nov 2026 05:30:00 GMT", "Sun, 22 Foo 2026 05:30:00 GMT", "1 Jan 1800 00:00:00 GMT", "2026-13-45T99:99:99Z", "22 Nov 2026", "x".repeat(500))) {
            assertNull(text, NewsText.parseDate(text))
        }
        assertNull(NewsText.parseDate(null))
    }

    @Test fun relativeTime() {
        val utc = ZoneOffset.UTC
        assertEquals("just now", NewsText.relative(now - 30_000, now, utc))
        assertEquals("just now", NewsText.relative(now + hour, now, utc))
        assertEquals("12 min ago", NewsText.relative(now - 12 * minute, now, utc))
        assertEquals("59 min ago", NewsText.relative(now - 59 * minute, now, utc))
        assertEquals("2 h ago", NewsText.relative(now - 2 * hour, now, utc))
        assertEquals("23 h ago", NewsText.relative(now - 24 * hour + minute, now, utc))
        assertEquals("1 d ago", NewsText.relative(now - 24 * hour, now, utc))
        assertEquals("3 d ago", NewsText.relative(now - 3 * day, now, utc))
        assertEquals("14 Nov", NewsText.relative(now - 8 * day, now, utc))
        assertEquals("", NewsText.relative(null, now, utc))
    }

    @Test fun bylineAndSpokenText() {
        val story = Story(news("Headline", "The Hindu", "https://example.org/h", now - 2 * hour), moreSources = 2)
        assertEquals("The Hindu · 2 h ago · +2 more sources", NewsText.byline(story, now, ZoneOffset.UTC))
        assertEquals("Headline, The Hindu, 2 h ago, +2 more sources", NewsText.spoken(story, now, ZoneOffset.UTC))
        val bare = Story(news("Headline", "", "https://example.org/h", null))
        assertEquals("", NewsText.byline(bare, now, ZoneOffset.UTC))
        assertEquals("Headline", NewsText.spoken(bare, now, ZoneOffset.UTC))
        assertEquals("+1 more source", NewsText.moreSources(1))
        assertEquals("", NewsText.moreSources(0))
    }

    @Test fun noteBody_hasHeadlinePublisherDateAndLink() {
        val item = news("Headline", "The Hindu", "https://example.org/h")
        assertEquals("Headline\n\nThe Hindu · 22 Nov 2026, 11:00 AM\nhttps://example.org/h\n\nSaved from Daily News.", NewsText.noteBody(item, "22 Nov 2026, 11:00 AM"))
        assertEquals("Headline\n\nhttps://example.org/h\n\nSaved from Daily News.", NewsText.noteBody(item.copy(source = ""), ""))
    }

    // ── Sections and queries ──

    @Test fun queries_areTidied_andEncoded() {
        assertEquals("Fort Kochi", NewsSections.cleanQuery("  Fort   Kochi \n"))
        assertNull(NewsSections.cleanQuery("a"))
        assertNull(NewsSections.cleanQuery("  ?! "))
        assertNull(NewsSections.cleanQuery(null))
        assertEquals(NewsSections.MAX_QUERY, NewsSections.cleanQuery("x".repeat(100))?.length)
        assertEquals("https://news.google.com/rss/search?q=Fort+Kochi+when:2d&hl=en-IN&gl=IN&ceid=IN:en", NewsSections.searchUrl("Fort Kochi"))
        assertTrue(NewsSections.searchUrl("a&b=c").contains("q=a%26b%3Dc+when:2d&hl="))
        assertEquals("\"Fort Kochi\"", NewsSections.phrase("Fort Kochi"))
        assertEquals("Kochi", NewsSections.phrase("Kochi"))
        assertEquals("https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en", NewsSections.topUrl())
        assertEquals("https://news.google.com/rss/headlines/section/topic/WORLD?hl=en-IN&gl=IN&ceid=IN:en", NewsSections.topicUrl("WORLD"))
    }

    @Test fun sections_localOnlyWithAPlace_andOnlyKnownHttpsHosts() {
        assertTrue(NewsSections.builtIn("").none { it.key == NewsSections.LOCAL })
        val withPlace = NewsSections.builtIn("Kochi")
        val keys = withPlace.map { it.key }
        assertEquals(keys.indexOf(NewsSections.KERALA) + 1, keys.indexOf(NewsSections.LOCAL))
        assertEquals("kochi", withPlace.first { it.key == NewsSections.LOCAL }.query)
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.containsAll(NewsSections.BRIEFING))
        for (section in withPlace + NewsSections.custom("ISRO launch")) {
            assertTrue(section.key, NewsSections.validKey(section.key))
            assertTrue(section.feeds.isNotEmpty())
            for (feed in section.feeds) {
                assertTrue(feed.url, feed.url.startsWith("https://"))
                assertTrue(feed.url, feed.url.removePrefix("https://").substringBefore('/') in NewsSections.HOSTS)
            }
        }
        // Kerala, India and World have a publisher feed to fall back on.
        for (key in listOf(NewsSections.KERALA, NewsSections.INDIA, NewsSections.WORLD)) assertTrue(withPlace.first { it.key == key }.feeds.size >= 2)
    }

    @Test fun topicKeys_areSafeAndStable() {
        assertTrue(NewsSections.topicKey("ISRO launch").startsWith("topic_isro_launch_"))
        assertEquals(NewsSections.topicKey("ISRO launch"), NewsSections.topicKey("isro LAUNCH"))
        assertFalse(NewsSections.topicKey("ISRO") == NewsSections.topicKey("ISRO launch"))
        for (topic in listOf("മലയാളം", "../../etc/passwd", "a b", "x".repeat(60))) assertTrue(topic, NewsSections.validKey(NewsSections.topicKey(topic)))
        assertFalse(NewsSections.validKey("../x"))
        assertFalse(NewsSections.validKey(""))
    }

    // ── De-duplication and the digest ──

    private val rainA = "Kerala rain: Red alert in three districts as IMD warns of heavy showers"
    private val rainB = "IMD issues red alert for three Kerala districts; heavy rain likely"

    @Test fun tokens_andSimilarity() {
        assertEquals(setOf("kerala", "rain", "red", "alert", "districts"), Briefing.tokens("Kerala rain: Red alert in 3 districts"))
        assertTrue(Briefing.similar(Briefing.tokens(rainA), Briefing.tokens(rainB)))
        assertFalse(Briefing.similar(Briefing.tokens(rainA), Briefing.tokens("Sensex ends 300 points higher as banks rally")))
        assertFalse(Briefing.similar(emptySet(), emptySet()))
        // Malayalam words stay whole (vowel signs are not word breaks).
        assertEquals(setOf("കേരളം", "മഴ"), Briefing.tokens("കേരളം: മഴ"))
    }

    @Test fun cluster_foldsTheSameStory_keepsEarliest_countsOtherPublishers() {
        val stories = Briefing.cluster(
            listOf(
                news(rainA, "The Hindu", "https://example.org/a", now - hour),
                news(words(1), "NDTV", "https://example.org/x", now - hour),
                news(rainB, "Onmanorama", "https://example.org/b", now - 3 * hour),
                news(rainA, "The Hindu", "https://example.org/a2", now - 2 * hour),
                news(words(1), "NDTV", "https://example.org/x", now - hour),
            )
        )
        assertEquals(2, stories.size)
        assertEquals("https://example.org/b", stories[0].item.link)
        assertEquals(1, stories[0].moreSources)
        assertEquals(listOf("The Hindu"), stories[0].otherSources)
        assertEquals("https://example.org/x", stories[1].item.link)
        assertEquals(0, stories[1].moreSources)
        assertTrue(Briefing.cluster(emptyList()).isEmpty())
    }

    @Test fun briefing_listsAStoryOnce_inItsFirstSection() {
        val a = news(rainA, "The Hindu", "https://example.org/a", now - hour)
        val built = Briefing.build(
            listOf(
                BriefingInput("top", "Top stories", listOf(a, news(words(1), "NDTV", "https://example.org/x", now - 2 * hour))),
                BriefingInput("kerala", "Kerala", listOf(
                    news(rainB, "Onmanorama", "https://example.org/b", now - 3 * hour),
                    news(words(3), "Mathrubhumi", "https://example.org/k3", now - 2 * hour),
                    news(words(2), "Manorama", "https://example.org/k2", now - hour),
                )),
                BriefingInput("india", "India", listOf(a, news(words(4), "PTI", "https://example.org/i1", now - hour))),
                BriefingInput("world", "World", emptyList()),
            )
        )
        assertEquals(listOf("top", "kerala", "india"), built.map { it.key })
        assertEquals(listOf("https://example.org/b", "https://example.org/x"), built[0].stories.map { it.item.link })
        assertEquals(1, built[0].stories[0].moreSources)
        // Newest first among stories with the same coverage.
        assertEquals(listOf("https://example.org/k2", "https://example.org/k3"), built[1].stories.map { it.item.link })
        assertEquals(listOf("https://example.org/i1"), built[2].stories.map { it.item.link })
        val links = built.flatMap { s -> s.stories.map { it.item.link } }
        assertEquals(links.size, links.toSet().size)
    }

    @Test fun briefing_limitsEachSection_keepingTheTopOfTheFeed() {
        val built = Briefing.build(
            listOf(
                BriefingInput("top", "Top stories", (1..10).map { news(words(it), "P$it", "https://example.org/t$it") }),
                BriefingInput("kerala", "Kerala", (11..20).map { news(words(it), "P$it", "https://example.org/k$it") }),
            )
        )
        assertEquals((1..Briefing.FIRST_SECTION_STORIES).map { "https://example.org/t$it" }, built[0].stories.map { it.item.link })
        assertEquals((11 until 11 + Briefing.SECTION_STORIES).map { "https://example.org/k$it" }, built[1].stories.map { it.item.link })
    }

    @Test fun briefing_moreCoverageRanksHigher_thenNewest() {
        val bill = "Parliament passes landmark data protection bill after long debate"
        val billAgain = "Data protection bill passed by Parliament after marathon debate"
        val built = Briefing.build(
            listOf(
                BriefingInput("india", "India", listOf(
                    news(words(1), "A", "https://example.org/s1", now - hour),
                    news(words(2), "B", "https://example.org/s2", now - 10 * minute),
                    news(bill, "Paper A", "https://example.org/s3", now - 3 * hour),
                )),
                BriefingInput("world", "World", listOf(news(billAgain, "Paper B", "https://example.org/t1", now - 2 * hour))),
            )
        )
        assertEquals(1, built.size)
        assertEquals(listOf("https://example.org/s3", "https://example.org/s2", "https://example.org/s1"), built[0].stories.map { it.item.link })
        assertEquals(listOf("Paper B"), built[0].stories[0].otherSources)
        assertTrue(Briefing.build(emptyList()).isEmpty())
    }

    // ── Cache ──

    private fun section(fetchedAt: Long) = CachedSection(
        fetchedAt, "The Hindu", "kochi",
        listOf(
            NewsItem("Fresh headline", "https://example.org/fresh", "The Hindu", fetchedAt - hour, "One sentence."),
            NewsItem("Undated \"quoted\" headline & more", "https://example.org/undated?a=1&b=2", "", null),
            NewsItem("മലയാളം തലക്കെട്ട്", "https://example.org/ml", "Mathrubhumi", fetchedAt - 2 * day),
        ),
    )

    @Test fun cache_roundTrip() {
        val original = section(now - hour)
        assertEquals(original, NewsCache.decode(NewsCache.encode(original), now))
    }

    @Test fun cache_expiry() {
        val original = section(now)
        val text = NewsCache.encode(original)
        // Two days on: the story that was already two days old is gone, the rest stay.
        val later = NewsCache.decode(text, now + 2 * day)
        assertNotNull(later)
        assertEquals(listOf("https://example.org/fresh", "https://example.org/undated?a=1&b=2"), later!!.items.map { it.link })
        // Past three days the whole entry is gone; so is one that claims to come from the future.
        assertNull(NewsCache.decode(text, now + 3 * day + 1))
        assertNull(NewsCache.decode(text, now - hour))
        assertEquals(1, NewsCache.fresh(original.items, now, now + 3 * day).size)
    }

    @Test fun cache_staleness() {
        assertTrue(NewsCache.isStale(null, now))
        assertFalse(NewsCache.isStale(now - 29 * minute, now))
        assertTrue(NewsCache.isStale(now - 31 * minute, now))
        assertTrue(NewsCache.isStale(now + hour, now))
    }

    @Test fun cache_unreadableOrHostileFiles() {
        for (text in listOf("", "{", "[]", "null", "{\"v\":2}", "{\"v\":1,\"fetchedAt\":$now}", "[".repeat(10_000), "{\"a\":".repeat(10_000))) {
            assertNull(NewsCache.decode(text, now))
        }
        val edited = "{\"v\":1,\"fetchedAt\":$now,\"via\":\"x\",\"query\":\"\",\"items\":[" +
            "{\"t\":\"Bad\",\"l\":\"javascript:alert(1)\",\"s\":\"p\"}," +
            "{\"t\":\"\",\"l\":\"https://example.org/untitled\"}," +
            "42," +
            "{\"t\":\"Good one\",\"l\":\"https://example.org/g\",\"s\":\"p\",\"p\":\"not a number\"}]}"
        val decoded = NewsCache.decode(edited, now)
        assertEquals(listOf("https://example.org/g"), decoded?.items?.map { it.link })
        assertNull(decoded?.items?.get(0)?.publishedAt)
        val onlyBad = "{\"v\":1,\"fetchedAt\":$now,\"items\":[{\"t\":\"Bad\",\"l\":\"file:///etc/hosts\"}]}"
        assertNull(NewsCache.decode(onlyBad, now))
    }
}
