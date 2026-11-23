package com.adone.app.feature.faith.data

import android.content.Context
import com.adone.app.core.di.AppContainer
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.util.Dates
import com.adone.app.core.util.JsonFileStore
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.faith.domain.BibleIndex
import com.adone.app.feature.faith.domain.Chapters
import com.adone.app.feature.faith.domain.FaithCodec
import com.adone.app.feature.faith.domain.FaithParsers
import com.adone.app.feature.faith.domain.FaithState
import com.adone.app.feature.faith.domain.Lectionaries
import com.adone.app.feature.faith.domain.Lectionary
import com.adone.app.feature.faith.domain.PrayerBook
import com.adone.app.feature.faith.domain.RefParser
import com.adone.app.feature.faith.domain.RosaryData
import com.adone.app.feature.faith.domain.SaintBook
import com.adone.app.feature.faith.domain.Saints
import com.adone.app.feature.faith.domain.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * The content of Faith: read-only files under `assets/faith/` (Bible translations, the Syro-Malabar lectionary,
 * prayers, the Rosary), plus one optional newer lectionary under `files/faith/`. No network, ever.
 *
 * Any of the files may be missing (the content is added separately from the code): every function then returns
 * null and the screens say "not installed yet". Nothing here throws.
 *
 * Memory: the small files are parsed once per process. Bible books are read one at a time when a chapter is
 * opened and only the last [BOOK_CACHE] stay in memory; a search reads each book and lets it go again.
 */
object FaithContent {
    /** Where "Open the official text" on the readings goes. Change it here. */
    const val OFFICIAL_READINGS_URL = "https://www.syromalabarliturgy.org/liturgical_texts"

    /** The Malayalam Catholic Bible (POC) is under copyright and is not bundled; this opens it online. Change it here. */
    const val POC_BIBLE_URL = "https://www.pocbible.com/"

    const val ASSET_DIR = "faith"
    const val LECTIONARY_FILE = "lectionary_sm.json"
    const val PRAYERS_FILE = "prayers.json"
    const val ROSARY_FILE = "rosary.json"
    const val SAINTS_FILE = "saints.json"
    const val BOOK_CACHE = 3
    private const val MAX_BYTES = FaithParsers.MAX_CHARS

    /** "Looked for, and this is what there was" (possibly nothing), so a missing file is not looked for again. */
    private class Slot<T>(val value: T?)

    private val indexes = HashMap<String, Slot<BibleIndex>>()
    private val books = object : LinkedHashMap<String, Chapters>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Chapters>?): Boolean = size > BOOK_CACHE
    }
    @Volatile private var lectionary: Slot<Lectionary>? = null
    @Volatile private var prayers: Slot<PrayerBook>? = null
    @Volatile private var rosary: Slot<RosaryData>? = null
    @Volatile private var saints: Slot<SaintBook>? = null

    private fun read(input: InputStream): String? {
        val out = ByteArrayOutputStream(64 * 1024)
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** The text of `assets/faith/<path>`, or null when it is not there or cannot be read. */
    private fun asset(context: Context, path: String): String? =
        safelyOrNull { context.applicationContext.assets.open("$ASSET_DIR/$path").use { read(it) } }

    /** `books.json` of a translation, or null when that translation is not installed. */
    suspend fun index(context: Context, key: String): BibleIndex? {
        if (key !in Translations.keys) return null
        synchronized(indexes) { indexes[key] }?.let { return it.value }
        return withContext(Dispatchers.IO) {
            val parsed = FaithParsers.bibleIndex(asset(context, "bible/$key/books.json"))
            synchronized(indexes) { indexes[key] = Slot(parsed) }
            parsed
        }
    }

    /** The translations that are installed, in the fixed order. */
    suspend fun indexes(context: Context): Map<String, BibleIndex> {
        val out = LinkedHashMap<String, BibleIndex>()
        for (key in Translations.keys) index(context, key)?.let { out[key] = it }
        return out
    }

    /** One book. [keep] false reads it without putting it in the cache (searching). */
    suspend fun chapters(context: Context, key: String, code: String, keep: Boolean = true): Chapters? {
        if (key !in Translations.keys || !RefParser.isCode(code)) return null
        val id = "$key/$code"
        synchronized(books) { books[id] }?.let { return it }
        return withContext(Dispatchers.IO) {
            val parsed = FaithParsers.chapters(asset(context, "bible/$key/$code.json"))
            if (parsed != null && keep) synchronized(books) { books[id] = parsed }
            parsed
        }
    }

    private fun overrideFile(context: Context): File = File(File(context.applicationContext.filesDir, FaithStore.FOLDER), LECTIONARY_FILE)

    /** The lectionary in use: the bundled one, or the newer one from `files/faith/` (see [Lectionaries.choose]). */
    suspend fun lectionary(context: Context): Lectionary? {
        lectionary?.let { return it.value }
        return withContext(Dispatchers.IO) {
            val bundled = FaithParsers.lectionary(asset(context, LECTIONARY_FILE))
            val override = safelyOrNull {
                val f = overrideFile(context)
                if (f.isFile && f.length() in 1L..MAX_BYTES.toLong()) FaithParsers.lectionary(f.readText(Charsets.UTF_8)) else null
            }
            Lectionaries.choose(bundled, override).also { lectionary = Slot(it) }
        }
    }

    /**
     * For an updater: offers a newer lectionary file. It is kept (as `files/faith/lectionary_sm.json`) and used
     * from now on only when it can be read and its version is higher than the one in use; otherwise nothing
     * changes and false is returned. This function does not download anything.
     */
    suspend fun installLectionary(context: Context, text: String): Boolean = withContext(Dispatchers.IO) {
        val candidate = FaithParsers.lectionary(text) ?: return@withContext false
        if (candidate.days.isEmpty() || !Lectionaries.isNewer(candidate, lectionary(context))) return@withContext false
        safelyOrNull {
            val target = overrideFile(context)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$LECTIONARY_FILE.tmp")
            FileOutputStream(tmp).use { out -> out.write(text.toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync() }
            if (!tmp.renameTo(target)) { tmp.delete(); error("rename failed") }
            lectionary = Slot(candidate)
            true
        } ?: false
    }

    suspend fun prayers(context: Context): PrayerBook? {
        prayers?.let { return it.value }
        return withContext(Dispatchers.IO) { FaithParsers.prayers(asset(context, PRAYERS_FILE)).also { prayers = Slot(it) } }
    }

    suspend fun rosary(context: Context): RosaryData? {
        rosary?.let { return it.value }
        return withContext(Dispatchers.IO) { FaithParsers.rosary(asset(context, ROSARY_FILE)).also { rosary = Slot(it) } }
    }

    suspend fun saints(context: Context): SaintBook? {
        saints?.let { return it.value }
        return withContext(Dispatchers.IO) { Saints.parse(asset(context, SAINTS_FILE)).also { saints = Slot(it) } }
    }

    /** After the folder under `files/` was erased or restored: the lectionary is chosen again on next use. */
    fun lectionaryChanged() { lectionary = null }
}

/**
 * What the user keeps in Faith: one JSON file, `files/faith/state.json` (bookmarks, highlights, notes, plan
 * progress, favourite prayers, settings). "Erase all data" calls [forget]; a backup copies the folder [FOLDER].
 */
object FaithStore {
    const val FOLDER = "faith"

    val store = JsonFileStore(
        folder = FOLDER, fileName = "state.json", empty = FaithState(),
        maxBytes = 2L * 1024 * 1024, decode = FaithCodec::decode, encode = FaithCodec::encode,
    )

    /** Erases everything the user made in Faith and any downloaded lectionary. Never throws. */
    fun forget(context: Context) {
        store.forget(context)
        FaithContent.lectionaryChanged()
    }

    /** After a restore replaced the folder. */
    suspend fun reload(context: Context) {
        store.reload(context)
        FaithContent.lectionaryChanged()
    }
}

/** The optional "Daily reading" notification, kept as one repeating reminder of the app's reminder centre. */
object FaithReminder {
    /** `sourceModule` of the reminder. The notification opens this route once the reminder centre maps it. */
    const val MODULE = "faith"
    const val ID = "daily-reading"

    /** [minuteOfDay] below 0 switches the reminder off. */
    suspend fun apply(c: AppContainer, minuteOfDay: Int) {
        if (minuteOfDay !in 0..1439) {
            c.reminderCenter.clearFor(MODULE, ID)
        } else {
            c.reminderCenter.setFor(
                sourceModule = MODULE, sourceId = ID, title = "Daily reading",
                note = "Today's readings and a verse are ready.",
                triggerAt = Dates.toMillis(Dates.today(), minuteOfDay), repeat = Repeat.DAILY,
            )
        }
    }
}
