package com.adone.app.feature.reading.data

import android.content.Context
import com.adone.app.core.database.dao.NoteDao
import com.adone.app.core.database.entity.Note
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.CardText
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.ReadingCodec
import com.adone.app.feature.reading.domain.ReadingState
import com.adone.app.feature.reading.domain.SavedLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** What happened to the note behind a card that was un-saved. */
enum class NoteRemoval { REMOVED, KEPT_EDITED, ALREADY_GONE }

/**
 * The three things Reading Corner touches: the bundled library file (read-only), its own small preferences
 * file, and the Knowledge `notes` table (through the core DAO only) for saved ideas. No network, ever.
 */
class ReadingRepository(private val context: Context, private val notes: NoteDao) {
    constructor(c: AppContainer) : this(c.appContext, c.db.noteDao())

    /** The library, parsed once per process. Null when the file is missing or has nothing usable in it. */
    suspend fun library(): Library? {
        cached?.let { return it }
        return withContext(Dispatchers.IO) {
            safelyOrNull {
                val bytes = context.assets.open(ASSET).use { input ->
                    val out = ByteArrayOutputStream(256 * 1024)
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        require(out.size() <= LibraryParser.MAX_CHARS) { "library too large" }
                    }
                    out.toByteArray()
                }
                LibraryParser.parse(String(bytes, Charsets.UTF_8)).also { cached = it }
            }
        }
    }

    suspend fun loadState(): ReadingState = withContext(Dispatchers.IO) {
        safelyOrNull { ReadingCodec.decode(prefs().all.mapValues { it.value as? String }) } ?: ReadingState()
    }

    /** Cheap once the file has been loaded: the values change in memory at once and are written in the background. */
    fun saveState(state: ReadingState) {
        safelyOrNull {
            val editor = prefs().edit()
            ReadingCodec.encode(state).forEach { (key, value) -> editor.putString(key, value) }
            editor.apply()
        }
    }

    /** Writes the card into Knowledge as an ordinary note, so it is searchable and travels with backups. */
    suspend fun createNote(card: IdeaCard, book: Book?): SavedLink {
        val note = Note(title = CardText.noteTitle(card), content = CardText.noteContent(card, book), tags = CardText.NOTE_TAG)
        notes.save(note)
        return SavedLink(note.id, CardText.hash(note.title, note.content))
    }

    /** Removes the note only while it is still exactly what AD ONE wrote; a note the user has edited is theirs and stays. */
    suspend fun removeNote(link: SavedLink): NoteRemoval {
        val note = notes.get(link.noteId) ?: return NoteRemoval.ALREADY_GONE
        if (CardText.hash(note.title, note.content) != link.hash) return NoteRemoval.KEPT_EDITED
        notes.softDelete(note.id)
        return NoteRemoval.REMOVED
    }

    suspend fun noteExists(noteId: String): Boolean = notes.get(noteId) != null

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        /** Preferences file holding read marks, streak, text size and saved-note ids. "Erase all data" should clear it. */
        const val PREFS = "reading_prefs"
        const val ASSET = "reading/library.json"

        @Volatile private var cached: Library? = null
    }
}
