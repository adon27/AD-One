package com.adone.app.core.util

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * One small JSON document kept in `files/<folder>/<fileName>`, for features that store their own data without
 * a database table (same idea as the website monitor's store).
 *
 *  - Writes go to a temporary file that is flushed to disk and then renamed over the old one, so a crash or
 *    power cut leaves either the old file or the new one.
 *  - Reads never throw. A file that cannot be decoded (or is far larger than anything the feature writes) is
 *    moved aside as `<fileName>.corrupt` and the store starts empty.
 *  - One lock serialises every read and write; the decoded value is cached and published as a flow.
 *
 * The functions taking a [File] do the work and are what unit tests use; the ones taking a [Context] resolve
 * the folder under the app's files directory.
 */
class JsonFileStore<T : Any>(
    /** Folder under the app's files directory. "Erase all data" deletes it and calls [forget]. */
    val folder: String,
    private val fileName: String,
    private val empty: T,
    private val maxBytes: Long = 4L * 1024 * 1024,
    /** Returns null when the text is not a document this store wrote. May throw; that also counts as null. */
    private val decode: (String) -> T?,
    private val encode: (T) -> String,
) {
    private val lock = Mutex()
    private val state = MutableStateFlow<T?>(null)

    fun dir(context: Context): File = File(context.applicationContext.filesDir, folder)

    suspend fun read(context: Context): T = readIn(dir(context))
    fun observe(context: Context): Flow<T> = observeIn(dir(context))
    suspend fun update(context: Context, transform: (T) -> T): T = updateIn(dir(context), transform)
    suspend fun reload(context: Context): T = reloadIn(dir(context))

    /** Deletes everything this store keeps and shows open screens the empty state. Never throws. */
    fun forget(context: Context) = forgetIn(dir(context))

    suspend fun readIn(dir: File): T = state.value ?: withContext(Dispatchers.IO) {
        lock.withLock { state.value ?: load(dir).also { state.value = it } }
    }

    /** The current value, then every later one. */
    fun observeIn(dir: File): Flow<T> = flow {
        readIn(dir)
        emitAll(state.filterNotNull())
    }

    /**
     * Applies [transform] to the stored value and saves the result. Returning the same instance means
     * "no change" and writes nothing. Throws IOException when the file cannot be written; the stored value
     * is then unchanged.
     */
    suspend fun updateIn(dir: File, transform: (T) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = state.value ?: load(dir)
            val next = transform(current)
            if (next !== current) write(dir, encode(next))
            state.value = next
            next
        }
    }

    /** Reads the file again, for when it was replaced from outside (restore from a backup). */
    suspend fun reloadIn(dir: File): T = withContext(Dispatchers.IO) {
        lock.withLock { load(dir).also { state.value = it } }
    }

    fun forgetIn(dir: File) {
        try { dir.deleteRecursively() } catch (t: Throwable) { /* nothing left to do */ }
        state.value = empty
    }

    private fun load(dir: File): T {
        val f = File(dir, fileName)
        return try {
            when {
                !f.isFile || f.length() == 0L -> empty
                f.length() > maxBytes -> { setAside(dir, f); empty }
                else -> {
                    val value = try { decode(f.readText(Charsets.UTF_8)) } catch (t: Throwable) { null }
                    if (value == null) setAside(dir, f)
                    value ?: empty
                }
            }
        } catch (t: Throwable) {
            empty
        }
    }

    /** Keeps the unreadable file for a person to look at, out of the way of the next save. */
    private fun setAside(dir: File, f: File) {
        try {
            val aside = File(dir, "$fileName.corrupt")
            aside.delete()
            if (!f.renameTo(aside)) f.delete()
        } catch (t: Throwable) {
            // The next save replaces the file anyway.
        }
    }

    private fun write(dir: File, text: String) {
        dir.mkdirs()
        val target = File(dir, fileName)
        val tmp = File(dir, "$fileName.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
        } catch (e: IOException) {
            tmp.delete()
            throw e
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("Could not save $fileName")
        }
    }
}

/** Reading helpers for those documents: every value is brought back into its allowed range. */
object JsonSafe {
    /** Calendar dates the stores accept: 1970-01-01 to about the year 2216. */
    const val MIN_DAY = 0L
    const val MAX_DAY = 90_000L

    /** The text as a JSON object, or null when it is not one (or is nested deeply enough to be an attack). */
    fun obj(text: String, maxDepth: Int = 20): JSONObject? = try {
        if (text.isBlank() || JsonGuard.tooDeep(text, maxDepth)) null else JSONObject(text)
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    }

    /** Ids are letters, digits and "-" (UUIDs); anything else is not a row this app wrote. */
    fun id(value: String?): String? =
        value?.takeIf { it.isNotEmpty() && it.length <= 64 && it.all { c -> c.isLetterOrDigit() || c == '-' } }

    fun text(o: JSONObject, key: String, max: Int): String =
        if (o.isNull(key)) "" else o.optString(key, "").filter { it == '\n' || !it.isISOControl() }.take(max)

    fun line(o: JSONObject, key: String, max: Int): String = text(o, key, max).replace('\n', ' ').trim()

    fun amount(o: JSONObject, key: String): Long = o.optLong(key, 0).coerceIn(0, Money.MAX_MINOR)

    /** An epoch day inside the accepted range, else null. */
    fun day(o: JSONObject, key: String): Long? =
        if (!o.has(key) || o.isNull(key)) null else o.optLong(key, -1).takeIf { it in MIN_DAY..MAX_DAY }

    fun validDay(day: Long?): Boolean = day != null && day in MIN_DAY..MAX_DAY
}
