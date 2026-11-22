package com.adone.app.feature.news.data

import android.content.Context
import com.adone.app.core.database.dao.NoteDao
import com.adone.app.core.database.entity.Note
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.news.domain.CachedSection
import com.adone.app.feature.news.domain.NewsCache
import com.adone.app.feature.news.domain.NewsItem
import com.adone.app.feature.news.domain.NewsSection
import com.adone.app.feature.news.domain.NewsSections
import com.adone.app.feature.news.domain.NewsText
import com.adone.app.feature.news.domain.RssParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection

/** Why a section could not be refreshed, in terms the screen can explain. */
enum class NewsError(val title: String, val message: String) {
    OFFLINE("Offline", "You are offline. News needs an internet connection."),
    TIMEOUT("Timed out", "The news service took too long to answer. Try again."),
    RATE_LIMITED("Too many requests", "Too many requests right now. Wait a minute and try again."),
    SERVICE("Service problem", "The news service is not available right now. Try again later."),
    EMPTY("Nothing found", "No recent stories were found for this section."),
}

sealed interface NewsResult<out T> {
    data class Ok<T>(val value: T) : NewsResult<T>
    data class Failed(val error: NewsError) : NewsResult<Nothing>
}

/**
 * Minimal HTTPS GET for the news hosts, built like the Weather tool's: HTTPS only, only the hosts listed in
 * [NewsSections.HOSTS], short timeouts and a response size cap. A redirect is followed by hand, at most
 * [MAX_REDIRECTS] times, and only to another address that passes the same two checks, so a feed can never
 * send the request to plain http or to a host nobody chose. The User-Agent is a fixed, browser-like string
 * that says "Android" and nothing about this phone (the system default names the model and build).
 */
internal object NewsHttp {
    private const val MAX_BYTES = RssParser.MAX_INPUT_CHARS
    private const val MAX_REDIRECTS = 3
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    private sealed interface Step {
        class Done(val result: NewsResult<String>) : Step
        class Redirect(val to: String) : Step
    }

    suspend fun get(url: String): NewsResult<String> = withContext(Dispatchers.IO) {
        var current = url
        for (hop in 0..MAX_REDIRECTS) {
            when (val step = once(current)) {
                is Step.Done -> return@withContext step.result
                is Step.Redirect -> current = step.to
            }
        }
        NewsResult.Failed(NewsError.SERVICE)
    }

    private fun failed(error: NewsError): Step = Step.Done(NewsResult.Failed(error))

    private fun once(url: String): Step {
        val parsed = try { URL(url) } catch (e: Exception) { return failed(NewsError.SERVICE) }
        if (parsed.protocol != "https" || parsed.host !in NewsSections.HOSTS) return failed(NewsError.SERVICE)
        var connection: HttpsURLConnection? = null
        return try {
            connection = (parsed.openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 15_000
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/rss+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5")
            }
            val code = connection.responseCode
            when {
                code == 429 -> failed(NewsError.RATE_LIMITED)
                code in 300..399 -> {
                    val location = connection.getHeaderField("Location")
                    val target = if (location.isNullOrBlank()) null else runCatching { URL(parsed, location.trim()).toString() }.getOrNull()
                    if (target == null) failed(NewsError.SERVICE) else Step.Redirect(target)
                }
                code !in 200..299 -> failed(NewsError.SERVICE)
                else -> {
                    val bytes = readCapped(connection.inputStream)
                    if (bytes == null) failed(NewsError.SERVICE)
                    else Step.Done(NewsResult.Ok(String(bytes, charsetOf(connection.contentType, bytes))))
                }
            }
        } catch (e: SocketTimeoutException) {
            failed(NewsError.TIMEOUT)
        } catch (e: javax.net.ssl.SSLException) {
            failed(NewsError.SERVICE)
        } catch (e: IOException) {
            // UnknownHostException, ConnectException, "network unreachable": no usable connection.
            failed(NewsError.OFFLINE)
        } catch (e: SecurityException) {
            failed(NewsError.OFFLINE)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // What the network stack or an answer nobody expected can still raise (a malformed header, no memory
            // for the body): a failed request, shown like any other service problem.
            failed(NewsError.SERVICE)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /** Reads at most [MAX_BYTES]; null when the body is larger. */
    private fun readCapped(stream: java.io.InputStream): ByteArray? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        out.toByteArray()
    }

    private val XML_ENCODING = Regex("encoding=[\"']([A-Za-z0-9._-]{1,30})[\"']")

    /** The charset the server names, else the one in the XML declaration, else UTF-8 (what every listed feed uses). */
    private fun charsetOf(contentType: String?, bytes: ByteArray): Charset {
        val fromHeader = contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()?.trim('"').orEmpty()
        val name = fromHeader.ifEmpty {
            XML_ENCODING.find(String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1))?.groupValues?.get(1).orEmpty()
        }
        return if (name.isEmpty()) Charsets.UTF_8 else runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }
}

/**
 * News preferences, the on-disk cache and the fetch. Nothing here runs unless the News screen asks for it:
 * no background work is scheduled and nothing is fetched while the tool is closed.
 *
 * Stored on the phone, outside the database (so "Erase all data" has to clear both):
 *  - SharedPreferences file [PREFS]: the town typed for Local, custom topics, hidden sections, "privacy note seen";
 *  - folder [CACHE_DIR] under the app's private files: one small JSON file per section.
 */
class NewsRepository(
    private val notes: NoteDao,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.noteDao(), c.appContext)

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cacheDir get() = File(context.filesDir, CACHE_DIR).apply { mkdirs() }

    // ── Preferences ──

    /** The town or district for the Local tab; "" when not set. */
    var place: String
        get() = NewsSections.cleanQuery(prefs.getString("place", "")).orEmpty()
        set(value) { prefs.edit().putString("place", value).apply() }

    /** Custom search topics in the order they were added (one per line: a string set would lose the order). */
    var topics: List<String>
        get() = (prefs.getString("topics", "") ?: "").split('\n').mapNotNull { NewsSections.cleanQuery(it) }
            .distinctBy { it.lowercase() }.take(NewsSections.MAX_TOPICS)
        set(value) { prefs.edit().putString("topics", value.joinToString("\n")).apply() }

    /** Keys of the sections the user turned off. */
    var hidden: Set<String>
        get() = prefs.getStringSet("hidden", null)?.toSet() ?: NewsSections.DEFAULT_HIDDEN
        set(value) { prefs.edit().putStringSet("hidden", value.toSet()).apply() }

    var privacySeen: Boolean
        get() = prefs.getBoolean("privacy_seen", false)
        set(value) { prefs.edit().putBoolean("privacy_seen", value).apply() }

    // ── Cache ──

    private fun cacheFile(key: String): File? = if (NewsSections.validKey(key)) File(cacheDir, "$key.json") else null

    /** The last download of this section that is still worth showing: memory first, then its private cache file. */
    suspend fun cached(section: NewsSection): CachedSection? {
        val now = System.currentTimeMillis()
        memory[section.key]?.takeIf { it.query == section.query && now - it.fetchedAt <= NewsCache.MAX_AGE_MS }?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = cacheFile(section.key)
            if (file == null || !file.isFile || file.length() > NewsCache.MAX_FILE_CHARS * 4L) null
            else safelyOrNull { NewsCache.decode(file.readText(), now) }?.takeIf { it.query == section.query }
        }?.also { memory[section.key] = it }
    }

    /**
     * Downloads the section and stores it. The section's feeds are tried in order, so when the main source
     * fails or comes back empty the publisher feed listed after it is used instead. The cache is only ever
     * replaced by a successful download: a failure leaves the last good copy in place.
     */
    suspend fun refresh(section: NewsSection): NewsResult<CachedSection> {
        var failure = NewsResult.Failed(NewsError.SERVICE)
        for (feed in section.feeds) {
            when (val response = NewsHttp.get(feed.url)) {
                is NewsResult.Failed -> failure = response
                is NewsResult.Ok -> {
                    val now = System.currentTimeMillis()
                    val items = withContext(Dispatchers.Default) {
                        safelyOrNull { NewsCache.fresh(RssParser.parse(response.value, feed.publisher, now), now, now) }
                    }.orEmpty()
                    if (items.isEmpty()) {
                        failure = NewsResult.Failed(NewsError.EMPTY)
                    } else {
                        val result = CachedSection(now, feed.label, section.query, items)
                        memory[section.key] = result
                        withContext(Dispatchers.IO) {
                            runCatching { cacheFile(section.key)?.writeText(NewsCache.encode(result)) }
                            runCatching { trimCache(now) } // the cache is a convenience: failing to tidy it must not fail the refresh
                        }
                        return NewsResult.Ok(result)
                    }
                }
            }
        }
        return failure
    }

    /** Removes what is kept for a section the user removed (a custom topic, or Local after the place changed). */
    suspend fun forget(key: String) {
        memory.remove(key)
        withContext(Dispatchers.IO) { runCatching { cacheFile(key)?.delete() } }
    }

    /** Deletes cache files older than three days, then the oldest ones until the folder is under its size cap. */
    private fun trimCache(now: Long) {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
        val (expired, kept) = files.partition { now - it.lastModified() > NewsCache.MAX_AGE_MS }
        expired.forEach { it.delete() }
        var total = 0L
        for (file in kept.sortedByDescending { it.lastModified() }) {
            total += file.length()
            if (total > NewsCache.MAX_TOTAL_BYTES) file.delete()
        }
    }

    // ── Notes ──

    /**
     * "Save to notes": an ordinary note in the Knowledge module, written through the same DAO call that module
     * uses, holding the headline, publisher, date and link. The title is cut to the 100 characters Knowledge
     * allows; the body carries the full headline.
     */
    suspend fun saveToNotes(item: NewsItem) {
        val link = NewsText.safeLink(item.link) ?: throw IllegalArgumentException("unusable link")
        val published = item.publishedAt?.let { Dates.formatDateTime(it) }.orEmpty()
        notes.save(Note(title = item.title.take(NOTE_TITLE_MAX), content = NewsText.noteBody(item.copy(link = link), published), tags = "news"))
    }

    companion object {
        const val PREFS = "news_prefs"
        const val CACHE_DIR = "news_cache"
        private const val NOTE_TITLE_MAX = 100

        /** Process-wide, so reopening the screen shows the last stories instantly. */
        private val memory = ConcurrentHashMap<String, CachedSection>()
    }
}
