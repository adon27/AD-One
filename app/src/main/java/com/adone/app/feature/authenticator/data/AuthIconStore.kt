package com.adone.app.feature.authenticator.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.authenticator.domain.AppRef
import com.adone.app.feature.authenticator.domain.IconFetchRules
import com.adone.app.feature.authenticator.domain.IssuerIcons
import com.adone.app.feature.authenticator.domain.IssuerName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

/**
 * Icons for the authenticator list. Three sources, in this order:
 *  1. the launcher icon of an installed app that clearly belongs to the issuer (offline);
 *  2. only when the user switched it on: the icon of the service's own website (see [IconHttp]);
 *  3. nothing — the screen then draws its letter tile.
 *
 * Only the issuer name is ever passed in. The account name, the secret and the codes never reach this class,
 * so they cannot appear in a request, a file name or a preference key. Nothing here writes to the log.
 * Nothing runs unless the authenticator screen asks for an icon: no background work is scheduled.
 *
 * Stored on the phone, outside the database (so "Erase all data" has to clear both):
 *  - SharedPreferences file [PREFS]: the online switch, "letter tile only" per account id, remembered misses per domain;
 *  - folder [CACHE_DIR] under the app's cache directory: one small PNG per website domain.
 * Both are plain, not encrypted: with the online option on, the cache folder names the websites whose icons were fetched.
 */
class AuthIconStore private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val dir get() = File(context.cacheDir, CACHE_DIR)

    private class Installed(val at: Long, val apps: List<AppRef>, val infos: Map<String, ResolveInfo>)

    @Volatile private var installed: Installed? = null
    /** Normalised issuer name → matched package, "" for "no app". Dropped whenever the app list is read again. */
    private val matches = ConcurrentHashMap<String, String>()
    private val bitmaps = LruCache<String, Bitmap>(MAX_BITMAPS)
    private val domainLocks = ConcurrentHashMap<String, Mutex>()
    private val retryAfter = ConcurrentHashMap<String, Long>()

    // ── preferences ──

    /** Off by default. Switching it off also deletes every fetched icon and every remembered miss. */
    var onlineEnabled: Boolean
        get() = safelyOrNull { prefs.getBoolean(KEY_ONLINE, false) } ?: false
        set(value) {
            safelyOrNull { prefs.edit().putBoolean(KEY_ONLINE, value).apply() }
            if (!value) clearOnline()
        }

    /** Ids of the accounts the user set to "letter tile". */
    fun letterOnlyIds(): Set<String> = safelyOrNull {
        prefs.all.entries.filter { it.key.startsWith(LETTER_PREFIX) && it.value == true }.mapTo(HashSet()) { it.key.removePrefix(LETTER_PREFIX) }
    } ?: emptySet()

    fun setLetterOnly(accountId: String, letterOnly: Boolean) {
        safelyOrNull {
            val edit = prefs.edit()
            if (letterOnly) edit.putBoolean(LETTER_PREFIX + accountId, true) else edit.remove(LETTER_PREFIX + accountId)
            edit.apply()
        }
    }

    /** Call when accounts are deleted, so no id outlives its account. */
    fun forgetAccounts(accountIds: Collection<String>) {
        if (accountIds.isEmpty()) return
        safelyOrNull {
            val edit = prefs.edit()
            accountIds.forEach { edit.remove(LETTER_PREFIX + it) }
            edit.apply()
        }
    }

    private fun clearOnline() {
        safelyOrNull {
            val edit = prefs.edit()
            prefs.all.keys.filter { it.startsWith("miss_") }.forEach { edit.remove(it) }
            edit.apply()
        }
        retryAfter.clear()
        safelyOrNull { bitmaps.snapshot().keys.filter { it.startsWith(WEB) }.forEach { bitmaps.remove(it) } }
        // A handful of small files at most: deleting them is quicker than a thread hop.
        safelyOrNull { dir.listFiles()?.forEach { it.delete() } }
    }

    // ── lookup ──

    /** What is already in memory for this issuer; never blocks. Lets a row show its icon in its first frame. */
    fun peek(issuer: String, online: Boolean): Bitmap? = safelyOrNull {
        val name = IssuerIcons.normalize(issuer)
        if (name.key.isEmpty()) return@safelyOrNull null
        val pkg = matches[name.key]
        (if (!pkg.isNullOrEmpty()) bitmaps.get(APP + pkg) else null)
            ?: if (online) IssuerIcons.domainFor(name)?.let { bitmaps.get(WEB + it) } else null
    }

    /** The icon for [issuer], or null for "use the letter tile". Never throws; all work is off the main thread. */
    suspend fun load(issuer: String, online: Boolean): Bitmap? = safelyOrNull {
        val name = IssuerIcons.normalize(issuer)
        if (name.key.isEmpty()) return@safelyOrNull null
        withContext(Dispatchers.IO) {
            appIcon(name) ?: if (online && onlineEnabled) IssuerIcons.domainFor(name)?.let { webIcon(it) } else null
        }
    }

    // ── installed apps ──

    /**
     * Launcher apps only, which is what the manifest's `<queries>` entry for MAIN / LAUNCHER makes visible;
     * no QUERY_ALL_PACKAGES. Read again after [APPS_TTL_MS] so an install or uninstall is noticed.
     */
    @Synchronized
    private fun installedApps(): Installed {
        val now = System.currentTimeMillis()
        installed?.takeIf { now - it.at in 0 until APPS_TTL_MS }?.let { return it }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = safelyOrNull { pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0)) }.orEmpty()
        val apps = ArrayList<AppRef>(found.size)
        val infos = HashMap<String, ResolveInfo>()
        for (info in found) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || infos.containsKey(pkg)) continue
            val label = safelyOrNull { info.loadLabel(pm)?.toString() } ?: continue
            infos[pkg] = info
            apps += AppRef(label, pkg)
        }
        matches.clear()
        return Installed(now, apps, infos).also { installed = it }
    }

    private fun appIcon(name: IssuerName): Bitmap? {
        val list = installedApps()
        val pkg = matches.getOrPut(name.key) { IssuerIcons.bestApp(name, list.apps).orEmpty() }
        if (pkg.isEmpty()) return null
        bitmaps.get(APP + pkg)?.let { return it }
        val info = list.infos[pkg] ?: return null
        return safelyOrNull {
            val drawable = info.loadIcon(context.packageManager) ?: return@safelyOrNull null
            val bitmap = Bitmap.createBitmap(IconFetchRules.ICON_PX, IconFetchRules.ICON_PX, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.draw(Canvas(bitmap))
            bitmap
        }?.also { bitmaps.put(APP + pkg, it) }
    }

    // ── website icon ──

    private suspend fun webIcon(domain: String): Bitmap? {
        val fileName = IconFetchRules.cacheKey(domain) ?: return null
        val missKey = IconFetchRules.missKey(domain) ?: return null
        // One request at a time per domain: two accounts of the same service share the answer.
        return domainLocks.getOrPut(domain) { Mutex() }.withLock {
            bitmaps.get(WEB + domain)?.let { return@withLock it }
            val file = File(dir, fileName)
            if (file.isFile) {
                val cached = if (file.length() in 1..IconFetchRules.MAX_ICON_BYTES) decode(file.readBytes()) else null
                if (cached != null) {
                    bitmaps.put(WEB + domain, cached)
                    return@withLock cached
                }
                file.delete()
            }
            val now = System.currentTimeMillis()
            if (IconFetchRules.missStillValid(prefs.getLong(missKey, 0L), now)) return@withLock null
            if ((retryAfter[domain] ?: 0L) > now) return@withLock null
            when (val result = fetch(domain)) {
                is Fetched.Icon -> {
                    safelyOrNull { store(file, result.bitmap) }
                    bitmaps.put(WEB + domain, result.bitmap)
                    result.bitmap
                }
                Fetched.Miss -> {
                    prefs.edit().putLong(missKey, now).apply()
                    null
                }
                Fetched.Later -> {
                    retryAfter[domain] = now + IconFetchRules.RETRY_AFTER_MS
                    null
                }
            }
        }
    }

    private sealed interface Fetched {
        class Icon(val bitmap: Bitmap) : Fetched
        /** The site answered and has no icon this app can use: remembered for 30 days. */
        object Miss : Fetched
        /** No answer worth remembering (offline, timeout, server trouble): tried again later. */
        object Later : Fetched
    }

    /** `/favicon.ico` first (one request); only when that is no usable picture, the icon the home page declares. */
    private suspend fun fetch(domain: String): Fetched {
        val favicon = IconFetchRules.faviconUrl(domain) ?: return Fetched.Miss
        when (val r = IconHttp.get(domain, favicon, IconFetchRules.MAX_ICON_BYTES, truncate = false, accept = IconHttp.ACCEPT_IMAGE)) {
            is IconHttp.Reply.Ok -> decode(r.bytes)?.let { return Fetched.Icon(it) }
            IconHttp.Reply.Later -> return Fetched.Later
            IconHttp.Reply.Miss -> Unit
        }
        coroutineContext.ensureActive()
        val home = IconFetchRules.homeUrl(domain) ?: return Fetched.Miss
        val html = when (val r = IconHttp.get(domain, home, IconFetchRules.MAX_HTML_BYTES, truncate = true, accept = IconHttp.ACCEPT_HTML)) {
            is IconHttp.Reply.Ok -> String(r.bytes, Charsets.ISO_8859_1) // only ASCII markup is looked at
            IconHttp.Reply.Later -> return Fetched.Later
            IconHttp.Reply.Miss -> return Fetched.Miss
        }
        val declared = safelyOrNull { IconFetchRules.declaredIcon(html, domain) }
        if (declared == null || declared == favicon) return Fetched.Miss
        coroutineContext.ensureActive()
        return when (val r = IconHttp.get(domain, declared, IconFetchRules.MAX_ICON_BYTES, truncate = false, accept = IconHttp.ACCEPT_IMAGE)) {
            is IconHttp.Reply.Ok -> decode(r.bytes)?.let { Fetched.Icon(it) } ?: Fetched.Miss
            IconHttp.Reply.Later -> Fetched.Later
            IconHttp.Reply.Miss -> Fetched.Miss
        }
    }

    /** Bounded decode: the size is read first, oversized pictures are refused, the rest is downsampled to [IconFetchRules.ICON_PX]. */
    private fun decode(bytes: ByteArray): Bitmap? = safelyOrNull {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w < MIN_SOURCE_PX || h < MIN_SOURCE_PX || w > IconFetchRules.MAX_SOURCE_PX || h > IconFetchRules.MAX_SOURCE_PX) return@safelyOrNull null
        val options = BitmapFactory.Options().apply { inSampleSize = IconFetchRules.sampleSize(w, h) }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return@safelyOrNull null
        val longest = maxOf(raw.width, raw.height)
        if (longest <= IconFetchRules.ICON_PX) return@safelyOrNull raw
        val scale = IconFetchRules.ICON_PX.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(raw, maxOf(1, Math.round(raw.width * scale)), maxOf(1, Math.round(raw.height * scale)), true)
        if (scaled !== raw) raw.recycle()
        scaled
    }

    /** Written as this app's own small PNG, never as the bytes the site sent; then the folder is brought under its cap. */
    private fun store(file: File, bitmap: Bitmap) {
        val folder = dir.apply { mkdirs() }
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) || out.size() > IconFetchRules.MAX_ICON_BYTES) return
        val temp = File(folder, file.name + ".tmp")
        temp.writeBytes(out.toByteArray())
        if (!temp.renameTo(file)) temp.delete()
        var total = 0L
        for (f in folder.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }) {
            total += f.length()
            if (total > IconFetchRules.MAX_CACHE_BYTES || f.name.endsWith(".tmp")) f.delete()
        }
    }

    companion object {
        const val PREFS = "auth_icons_prefs"
        const val CACHE_DIR = "auth_icons"
        private const val KEY_ONLINE = "online"
        private const val LETTER_PREFIX = "letter_"
        private const val APP = "app:"
        private const val WEB = "web:"
        private const val MAX_BITMAPS = 64 // 96 x 96 px each: about 2.4 MB at most
        private const val APPS_TTL_MS = 2 * 60 * 1000L
        private const val MIN_SOURCE_PX = 32 // a 16 px favicon is a blur at tile size: the declared icon is tried instead

        @Volatile private var instance: AuthIconStore? = null

        /** Process-wide, so reopening the screen shows the icons at once. Holds the application context only. */
        fun get(context: Context): AuthIconStore =
            instance ?: synchronized(this) { instance ?: AuthIconStore(context.applicationContext).also { instance = it } }
    }
}

/**
 * Minimal HTTPS GET for one icon, built like the News tool's: HTTPS only, short timeouts, a response size cap,
 * and a fixed browser-like User-Agent that says nothing about this phone. Redirects are followed by hand, at most
 * [IconFetchRules.MAX_REDIRECTS] times, and only to the same site ([IconFetchRules.resolveAllowed]): a site can
 * never send the request to plain http or to another host. No cookies are sent or kept, and no third-party
 * favicon service is involved.
 */
internal object IconHttp {
    const val ACCEPT_IMAGE = "image/png, image/x-icon, image/vnd.microsoft.icon, image/webp, image/jpeg, image/gif, image/*;q=0.8"
    const val ACCEPT_HTML = "text/html"
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    sealed interface Reply {
        class Ok(val bytes: ByteArray) : Reply
        object Miss : Reply
        object Later : Reply
    }

    private class Redirect(val to: String?)

    /** Blocking; call on an IO dispatcher. [truncate] keeps the first [maxBytes] of a longer body instead of refusing it. */
    fun get(domain: String, url: String, maxBytes: Int, truncate: Boolean, accept: String): Reply {
        var current = IconFetchRules.resolveAllowed(domain, url, url) ?: return Reply.Miss
        for (hop in 0..IconFetchRules.MAX_REDIRECTS) {
            when (val step = once(current, maxBytes, truncate, accept)) {
                is Reply -> return step
                is Redirect -> current = step.to?.let { IconFetchRules.resolveAllowed(domain, current, it) } ?: return Reply.Miss
                else -> return Reply.Later
            }
        }
        return Reply.Miss
    }

    private fun once(url: String, maxBytes: Int, truncate: Boolean, accept: String): Any {
        var connection: HttpsURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 10_000
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
            }
            val code = connection.responseCode
            when {
                code in 200..299 -> {
                    if (!truncate && connection.contentLengthLong > maxBytes) Reply.Miss
                    else readCapped(connection.inputStream, maxBytes, truncate)?.takeIf { it.isNotEmpty() }?.let { Reply.Ok(it) } ?: Reply.Miss
                }
                code in 300..399 -> Redirect(connection.getHeaderField("Location")?.takeIf { it.isNotBlank() })
                code == 408 || code == 429 || code >= 500 -> Reply.Later
                else -> Reply.Miss
            }
        } catch (e: IOException) {
            Reply.Later // offline, timeout, TLS trouble (a captive portal): says nothing about the site
        } catch (e: Throwable) {
            Reply.Later
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /** At most [maxBytes]; a longer body is cut there when [truncate], else null. */
    private fun readCapped(stream: java.io.InputStream, maxBytes: Int, truncate: Boolean): ByteArray? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buffer, 0, minOf(buffer.size, maxBytes + 1 - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > maxBytes) return if (truncate) out.toByteArray().copyOf(maxBytes) else null
        }
        out.toByteArray()
    }
}
