package com.adone.app.feature.snippets.data

import android.content.Context
import com.adone.app.feature.snippets.domain.Snippet
import com.adone.app.feature.snippets.domain.SnippetJson
import com.adone.app.feature.snippets.domain.SnippetRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * The feature's storage: one JSON file, `files/snippets/snippets.json` (no database table, so no migration).
 *
 * Every write goes to a temporary file that is flushed to disk and then renamed over the old one, so a crash
 * or power cut leaves either the old file or the new one, never half of each. One process-wide lock
 * serialises reads and writes. A file that cannot be read as snippets is never overwritten: it is moved
 * aside as `snippets.damaged.json` first.
 * "Erase all data" only has to delete the folder ([FOLDER]) and call [SnippetStore.forget].
 */
class SnippetStore private constructor(private val dir: File) {
    private val lock = Mutex()

    private fun readText(): String = try {
        val f = File(dir, FILE)
        // A file far larger than anything this feature writes is not ours any more: treat it as unreadable.
        if (!f.isFile) "" else if (f.length() > SnippetJson.MAX_FILE_BYTES) "?" else f.readText(Charsets.UTF_8)
    } catch (e: Exception) {
        ""
    } catch (e: OutOfMemoryError) {
        "?"
    }

    private fun load(): List<Snippet> = SnippetJson.decode(readText()) ?: emptyList()

    private fun write(snippets: List<Snippet>) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create the snippets folder")
        val target = File(dir, FILE)
        // Keep what is there when it could not be understood, so nothing readable by hand is destroyed.
        if (target.isFile && target.length() > 0 && SnippetJson.decode(readText()) == null) {
            val aside = File(dir, DAMAGED)
            aside.delete()
            target.renameTo(aside)
        }
        val tmp = File(dir, "$FILE.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(SnippetJson.encode(snippets).toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("Could not save snippets")
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }

    private fun changed() { revision.value = revision.value + 1 }

    suspend fun all(): List<Snippet> = io { load() }

    suspend fun get(id: String): Snippet? = io { load().firstOrNull { it.id == id } }

    /** Adds or replaces [snippet]. Returns false, changing nothing, when it is new and the store is full. */
    suspend fun save(snippet: Snippet): Boolean = io {
        val current = load()
        val exists = current.any { it.id == snippet.id }
        if (!exists && current.size >= SnippetRules.MAX_SNIPPETS) return@io false
        write(if (exists) current.map { if (it.id == snippet.id) snippet else it } else current + snippet)
        changed()
        true
    }

    /**
     * Saves text that arrived from outside the snippets screen (shared from another app) as a new, ordinary
     * snippet. Returns its id, or null when the text is empty or the store is full.
     */
    suspend fun addCaptured(title: String, text: String): String? {
        val body = text.take(SnippetRules.MAX_TEXT)
        if (body.isBlank()) return null
        val snippet = SnippetRules.build(null, UUID.randomUUID().toString(), title, body, tag = "", pinned = false, sensitive = false, now = System.currentTimeMillis())
        return if (save(snippet)) snippet.id else null
    }

    suspend fun delete(id: String) = io {
        val current = load()
        if (current.any { it.id == id }) { write(current.filter { it.id != id }); changed() }
    }

    suspend fun setPinned(id: String, pinned: Boolean) = io {
        val current = load()
        if (current.any { it.id == id && it.pinned != pinned }) {
            // Pinning is not an edit: updatedAt stays, so the order below the pinned ones does not jump.
            write(current.map { if (it.id == id) it.copy(pinned = pinned) else it })
            changed()
        }
    }

    companion object {
        /** Folder under the app's files directory that holds everything this feature stores. */
        const val FOLDER = "snippets"
        private const val FILE = "snippets.json"
        private const val DAMAGED = "snippets.damaged.json"

        /** Bumped after every write so open screens reload. */
        val revision = MutableStateFlow(0)

        @Volatile private var instance: SnippetStore? = null

        fun get(context: Context): SnippetStore = instance ?: synchronized(this) {
            instance ?: SnippetStore(File(context.applicationContext.filesDir, FOLDER)).also { instance = it }
        }

        /** Every snippet, re-read after each change. A read that fails shows as an empty list. */
        fun observe(context: Context): Flow<List<Snippet>> {
            val app = context.applicationContext
            return revision.map { get(app).all() }
        }

        /** Call after the folder was deleted from outside (Erase all data, restore) so open screens show what is on disk now. */
        @Suppress("UNUSED_PARAMETER")
        fun forget(context: Context) { revision.value = revision.value + 1 }
    }
}
