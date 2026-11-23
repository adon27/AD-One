package com.adone.app.feature.reading.data

import android.content.Context
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.domain.BookSort
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.LibraryMerge
import com.adone.app.feature.reading.domain.NewBooks
import com.adone.app.feature.reading.domain.PackInfo
import com.adone.app.feature.reading.domain.PackRules
import com.adone.app.feature.reading.domain.ReadingChoices
import com.adone.app.feature.reading.domain.ReadingPack
import com.adone.app.feature.reading.domain.UpdateChoice
import com.adone.app.feature.reading.domain.UpdateResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The library as the screens use it, with where it came from and what had to be left out. */
class LoadedLibrary(
    val library: Library,
    val packs: List<PackInfo>,
    /** Plain sentences about files that could not be used. Empty when everything loaded. */
    val problems: List<String>,
)

/** The reader's choices kept in the Reading Corner preferences file, next to (never mixed with) the progress. */
class ReadingPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(ReadingRepository.PREFS, Context.MODE_PRIVATE)

    private fun text(key: String): String? = safelyOrNull { prefs.getString(key, null) }
    private fun put(key: String, value: String) { safelyOrNull { prefs.edit().putString(key, value).apply() } }

    /** Automatic updates: not asked yet, on, or off. Off until the reader says otherwise. */
    var updates: UpdateChoice
        get() = UpdateChoice.of(text(KEY_UPDATES))
        set(value) = put(KEY_UPDATES, value.code)

    /** "Show real covers": off unless switched on. */
    var realCovers: Boolean
        get() = text(KEY_COVERS) == "on"
        set(value) = put(KEY_COVERS, if (value) "on" else "off")

    /** Shelves preferred for the daily five; empty means the whole library. */
    var preferred: Set<String>
        get() = ReadingChoices.decodePreferred(text(KEY_PREFER))
        set(value) = put(KEY_PREFER, ReadingChoices.encodePreferred(value))

    var sort: BookSort
        get() = BookSort.of(text(KEY_SORT))
        set(value) = put(KEY_SORT, value.key)

    /** When updates were last looked for (milliseconds), or 0. */
    val lastChecked: Long get() = text(KEY_CHECKED_AT)?.toLongOrNull()?.coerceAtLeast(0) ?: 0
    val lastResult: UpdateResult get() = UpdateResult.of(text(KEY_CHECK_RESULT))

    fun recordCheck(at: Long, result: UpdateResult) {
        safelyOrNull { prefs.edit().putString(KEY_CHECKED_AT, at.toString()).putString(KEY_CHECK_RESULT, result.code).apply() }
    }

    internal fun seenBooks(): Set<String>? = NewBooks.decodeSeen(text(KEY_SEEN))
    internal fun freshBooks(): Map<String, Long> = NewBooks.decodeFresh(text(KEY_FRESH))
    internal fun saveBooks(result: NewBooks.Result) {
        safelyOrNull {
            prefs.edit().putString(KEY_SEEN, NewBooks.encodeSeen(result.seen)).putString(KEY_FRESH, NewBooks.encodeFresh(result.fresh)).apply()
        }
    }

    companion object {
        // Every value is stored as text, like the progress keys of ReadingCodec in the same file.
        const val KEY_UPDATES = "updates"
        const val KEY_COVERS = "covers"
        const val KEY_PREFER = "prefer"
        const val KEY_SORT = "sort"
        const val KEY_CHECKED_AT = "updAt"
        const val KEY_CHECK_RESULT = "updResult"
        const val KEY_SEEN = "seenBooks"
        const val KEY_FRESH = "newBooks"
    }
}

/** How an attempt to store a pack ended. */
enum class InstallResult { DONE, NO_ROOM, FAILED }

/**
 * The files the library is made of, and the one place it is put together:
 *  - `assets/reading/library.json`, the built-in library (read-only);
 *  - `assets/reading/packs/NAME.json`, the packs that ship with the app (read-only);
 *  - `files/reading_packs/NAME.json`, packs the reader added from a file or that an update downloaded.
 *
 * Everything is read off the main thread, once per process, and kept; adding or removing a pack throws the
 * kept copy away and raises [revision] so an open screen loads the new one. A file that cannot be read is
 * skipped and named in [LoadedLibrary.problems]; it never stops the others from loading.
 */
class LibraryStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = ReadingPrefs(app)
    private val dir: File get() = File(app.filesDir, PACK_DIR)

    /** The library, built once per process. Null only when nothing at all could be read. */
    suspend fun load(): LoadedLibrary? {
        cached?.let { return it }
        return withContext(Dispatchers.IO) {
            loadLock.withLock { cached ?: safelyOrNull { build() }?.also { cached = it } }
        }
    }

    private fun build(): LoadedLibrary {
        val problems = ArrayList<String>()
        val base = safelyOrNull { LibraryParser.parseBooks(readAsset(LIBRARY_ASSET)) }
        if (base == null) problems += "The built-in library could not be read."

        val bundled = ArrayList<ReadingPack>()
        val assetNames = safelyOrNull { app.assets.list(PACKS_ASSET_DIR)?.toList() }.orEmpty()
            .filter { it.endsWith(SUFFIX) }.sorted().take(MAX_BUNDLED)
        for (name in assetNames) {
            val pack = safelyOrNull { LibraryParser.parsePack(readAsset("$PACKS_ASSET_DIR/$name")) }
            if (pack == null) problems += "The pack \"${name.removeSuffix(SUFFIX).take(MAX_SHOWN_NAME)}\" that came with the app could not be read and was skipped."
            else bundled += pack
        }

        val installed = ArrayList<ReadingPack>()
        for (file in packFiles()) {
            val shown = file.name.removeSuffix(SUFFIX).take(MAX_SHOWN_NAME)
            val pack = safelyOrNull {
                require(file.length() <= PackRules.MAX_BYTES) { "too large" }
                LibraryParser.parsePack(String(file.readBytes(), Charsets.UTF_8))
            }
            // A file whose name and content disagree was not put there by the app: it is not trusted to replace anything.
            if (pack == null || pack.name + SUFFIX != file.name) problems += "The added pack \"$shown\" is damaged and was skipped. Remove it, then add it again."
            else installed += pack
        }

        val merged = LibraryMerge.merge(base.orEmpty(), bundled, installed)
        val today = Dates.today()
        val news = NewBooks.update(prefs.seenBooks(), prefs.freshBooks(), merged.books.map { it.id }, today)
        if (news.changed) prefs.saveBooks(news)
        return LoadedLibrary(Library(merged.books, news.newIds), merged.packs, problems)
    }

    /** Names of pack files on the phone that could not be used (damaged), so the screen can offer to remove them. */
    suspend fun damagedFiles(): List<String> = withContext(Dispatchers.IO) {
        // Before the library is built nothing is known to be damaged (and every file would look so).
        val packs = cached?.packs ?: return@withContext emptyList()
        val good = packs.filter { it.removable }.mapTo(HashSet()) { it.name }
        safelyOrNull { packFiles().map { it.name.removeSuffix(SUFFIX) }.filter { it !in good } }.orEmpty()
    }

    private fun packFiles(): List<File> =
        dir.listFiles()?.filter { it.isFile && it.name.endsWith(SUFFIX) && PackRules.validName(it.name.removeSuffix(SUFFIX)) }
            ?.sortedBy { it.name }?.take(MAX_INSTALLED).orEmpty()

    private fun readAsset(path: String): String = app.assets.open(path).use { String(readCapped(it, LibraryParser.MAX_CHARS), Charsets.UTF_8) }

    /**
     * Stores [text], which [PackRules] has already passed as [pack], as `files/reading_packs/NAME.json`.
     * The file is written under another name, flushed to storage, and only then moved into place in one step,
     * so there is never a half-written pack: either the old file is there or the new one.
     */
    suspend fun install(pack: ReadingPack, text: String): InstallResult = withContext(Dispatchers.IO) {
        if (!PackRules.validName(pack.name)) return@withContext InstallResult.FAILED
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > PackRules.MAX_BYTES) return@withContext InstallResult.FAILED
        writeLock.withLock {
            val result = safelyOrNull {
                val folder = dir
                if (!folder.isDirectory && !folder.mkdirs()) return@safelyOrNull InstallResult.FAILED
                val target = File(folder, pack.name + SUFFIX)
                val others = folder.listFiles()?.filter { it.isFile && it.name != target.name }.orEmpty()
                // Something left behind by a write that was cut short.
                others.filter { it.name.endsWith(TMP) }.forEach { it.delete() }
                val packs = others.filter { it.name.endsWith(SUFFIX) }
                if (packs.size >= MAX_INSTALLED || packs.sumOf { it.length() } + bytes.size > MAX_TOTAL_BYTES) return@safelyOrNull InstallResult.NO_ROOM
                val tmp = File(folder, pack.name + SUFFIX + TMP)
                try {
                    FileOutputStream(tmp).use { out ->
                        out.write(bytes)
                        out.flush()
                        out.fd.sync()
                    }
                    try {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (e: AtomicMoveNotSupportedException) {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
                InstallResult.DONE
            } ?: InstallResult.FAILED
            if (result == InstallResult.DONE) changed()
            result
        }
    }

    /** Deletes a pack stored on the phone. Read marks and saved ideas are kept: they are not in this folder. */
    suspend fun remove(name: String): Boolean = withContext(Dispatchers.IO) {
        if (!PackRules.validName(name)) return@withContext false
        writeLock.withLock {
            val file = File(dir, name + SUFFIX)
            val gone = safelyOrNull { !file.exists() || file.delete() } ?: false
            if (gone) changed()
            gone
        }
    }

    private fun changed() {
        cached = null
        _revision.value = _revision.value + 1
    }

    companion object {
        const val LIBRARY_ASSET = "reading/library.json"
        const val PACKS_ASSET_DIR = "reading/packs"

        /** Folder under the app's private files that holds added and downloaded packs. Backups carry it; "Erase all data" clears it. */
        const val PACK_DIR = "reading_packs"

        const val MAX_INSTALLED = 40
        private const val MAX_BUNDLED = 100

        /** Below the 32 MB a backup accepts for one tool folder. */
        const val MAX_TOTAL_BYTES = 30L * 1024 * 1024
        private const val MAX_SHOWN_NAME = 40
        private const val SUFFIX = ".json"
        private const val TMP = ".tmp"

        @Volatile private var cached: LoadedLibrary? = null
        private val loadLock = Mutex()
        private val writeLock = Mutex()
        private val _revision = MutableStateFlow(0)

        /** Goes up whenever the packs on the phone change (also from the background update), or after [forget]. */
        val revision: StateFlow<Int> get() = _revision

        /** Drops what is kept in memory. Call after a restore or "Erase all data" replaced the files underneath. */
        fun forget() {
            cached = null
            _revision.value = _revision.value + 1
        }

        /** Reads at most [max] bytes; a longer stream is refused, never cut short. */
        internal fun readCapped(input: InputStream, max: Int): ByteArray {
            val out = ByteArrayOutputStream(64 * 1024)
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                require(out.size() <= max) { "too large" }
            }
            return out.toByteArray()
        }
    }
}
