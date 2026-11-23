package com.adone.app.feature.reading.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.Covers
import com.adone.app.feature.reading.domain.PackFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Real book covers, used only when the reader switched "Show real covers" on.
 *
 * For a book on screen: memory, then `cacheDir/reading_covers/<book id>.jpg`, then (only if the book was not
 * looked up in vain during the last [Covers.MISS_DAYS] days) one search at openlibrary.org with the title and
 * author, and one image download from covers.openlibrary.org. Nothing else is sent. The picture is checked for
 * a plausible size before it is decoded, decoded down to about [Covers.TARGET_WIDTH] pixels, and kept on disk
 * under a size cap with the least recently used files removed first. Every failure returns null, and the screen
 * then keeps showing the drawn cover.
 */
class CoverStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val dir: File get() = File(app.cacheDir, DIR)
    private val missFile: File get() = File(dir, MISSES)

    private val memory = object : LruCache<String, Bitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    private val perBook = ConcurrentHashMap<String, Mutex>()
    private val network = Semaphore(2)
    private val missLock = Mutex()
    @Volatile private var misses: MutableMap<String, Long>? = null

    /** The cover in memory, without any work. For the first frame. */
    fun cached(bookId: String): Bitmap? = memory.get(bookId)

    /** The cover of [book], or null (no cover, offline, or anything at all went wrong). Never throws, except cancellation. */
    suspend fun cover(book: Book): Bitmap? {
        val name = Covers.fileName(book.id) ?: return null
        memory.get(book.id)?.let { return it }
        val lock = perBook.getOrPut(book.id) { Mutex() }
        return lock.withLock {
            memory.get(book.id) ?: withContext(Dispatchers.IO) { safelyOrNull { load(book, name) } }?.also { memory.put(book.id, it) }
        }
    }

    private suspend fun load(book: Book, name: String): Bitmap? {
        val file = File(dir, name)
        if (file.isFile) {
            val bitmap = if (file.length() in 1..Covers.MAX_IMAGE_BYTES.toLong()) decode(file.readBytes()) else null
            if (bitmap != null) {
                file.setLastModified(System.currentTimeMillis())
                return bitmap
            }
            file.delete()
        }
        val today = Dates.today()
        if (Covers.isMiss(misses(), book.id, today)) return null
        return network.withPermit { fetch(book, file, today) }
    }

    private suspend fun fetch(book: Book, file: File, today: Long): Bitmap? {
        val search = ReadingHttp.get(Covers.searchUrl(book.title, book.author), Covers.MAX_SEARCH_BYTES, "application/json", 2, Covers::hostAllowed)
        val coverId = when (search) {
            is ReadingHttp.Reply.Ok -> Covers.coverId(PackFile.utf8(search.bytes).orEmpty())
            ReadingHttp.Reply.NotFound -> null
            // Offline or a service problem says nothing about the book: try again another time.
            is ReadingHttp.Reply.Failed -> return null
        }
        val url = coverId?.let { Covers.imageUrl(it) }
        if (url == null) { remember(book.id, today); return null }
        val bytes = when (val image = ReadingHttp.get(url, Covers.MAX_IMAGE_BYTES, "image/jpeg, image/*;q=0.8", 3, Covers::hostAllowed)) {
            is ReadingHttp.Reply.Ok -> image.bytes
            ReadingHttp.Reply.NotFound -> { remember(book.id, today); return null }
            is ReadingHttp.Reply.Failed -> return null
        }
        val bitmap = decode(bytes)
        if (bitmap == null) { remember(book.id, today); return null }
        store(file, bytes)
        return bitmap
    }

    /** Written under another name and moved into place, so a cut-short write never leaves half a picture. */
    private fun store(file: File, bytes: ByteArray) {
        safelyOrNull {
            val folder = dir
            if (!folder.isDirectory && !folder.mkdirs()) return@safelyOrNull
            val tmp = File(folder, file.name + ".part")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(file)) tmp.delete()
            trim()
        }
    }

    /** Keeps the folder under [Covers.MAX_CACHE_BYTES] and [Covers.MAX_CACHE_FILES], least recently used out first. */
    private fun trim() {
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val listed = files.map { Covers.Cached(it.name, it.length(), it.lastModified()) }
        val gone = Covers.toEvict(listed, keep = setOf(MISSES)).toHashSet()
        files.filter { it.name in gone }.forEach { it.delete() }
    }

    /**
     * A picture is decoded only after its header says it is a plausible cover, and only at the size it is shown,
     * so a hostile or huge image can cost neither much memory nor much time.
     */
    private fun decode(bytes: ByteArray): Bitmap? = safelyOrNull {
        if (bytes.isEmpty() || bytes.size > Covers.MAX_IMAGE_BYTES) return@safelyOrNull null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (!Covers.plausible(bounds.outWidth, bounds.outHeight)) return@safelyOrNull null
        val options = BitmapFactory.Options().apply {
            inSampleSize = Covers.sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private suspend fun misses(): Map<String, Long> = missLock.withLock {
        misses ?: (safelyOrNull { if (missFile.isFile && missFile.length() < MAX_MISS_FILE) Covers.decodeMisses(missFile.readText()) else null }
            ?: emptyMap()).toMutableMap().also { misses = it }
    }

    private suspend fun remember(bookId: String, today: Long) {
        misses()
        missLock.withLock {
            val map = misses ?: return
            map[bookId] = today
            safelyOrNull {
                val folder = dir
                if (folder.isDirectory || folder.mkdirs()) {
                    val tmp = File(folder, "$MISSES.part")
                    tmp.writeText(Covers.encodeMisses(map, today))
                    if (!tmp.renameTo(missFile)) tmp.delete()
                }
            }
        }
    }

    /** Forgets everything kept, on disk and in memory. Used when the reader switches real covers off. */
    suspend fun clear() {
        memory.evictAll()
        missLock.withLock { misses = null }
        withContext(Dispatchers.IO) { safelyOrNull { dir.listFiles()?.forEach { it.delete() } } }
    }

    companion object {
        /** Folder under the app's cache: Android may empty it at any time, and nothing is lost when it does. */
        const val DIR = "reading_covers"
        private const val MISSES = "misses.txt"
        private const val MAX_MISS_FILE = 256 * 1024
        private const val MEMORY_BYTES = 12 * 1024 * 1024

        @Volatile private var instance: CoverStore? = null
        fun get(context: Context): CoverStore =
            instance ?: synchronized(this) { instance ?: CoverStore(context).also { instance = it } }
    }
}
