package com.adone.app.feature.reading.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.adone.app.core.database.dao.NoteDao
import com.adone.app.core.database.entity.Note
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.CardText
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.PackFile
import com.adone.app.feature.reading.domain.PackRules
import com.adone.app.feature.reading.domain.PackVerdict
import com.adone.app.feature.reading.domain.ReadingCodec
import com.adone.app.feature.reading.domain.ReadingState
import com.adone.app.feature.reading.domain.SavedLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** What happened to the note behind a card that was un-saved. */
enum class NoteRemoval { REMOVED, KEPT_EDITED, ALREADY_GONE }

/**
 * What Reading Corner touches: the bundled library and packs (read-only), packs stored on the phone
 * ([LibraryStore]), its own small preferences file, and the Knowledge `notes` table (through the core DAO
 * only) for saved ideas. The network is used only by [LibraryUpdater] and [CoverStore], and only when the
 * reader switched those on or tapped "Check now".
 */
class ReadingRepository(private val context: Context, private val notes: NoteDao) {
    constructor(c: AppContainer) : this(c.appContext, c.db.noteDao())

    val store = LibraryStore(context)
    val choices = ReadingPrefs(context)

    /** The library with its packs, built once per process (see [LibraryStore]). Null when nothing at all could be read. */
    suspend fun library(): LoadedLibrary? = store.load()

    /**
     * Reads a file the reader picked, refusing anything over 5 MB before and while reading it, and checks it
     * with every pack rule. Never throws (cancellation aside).
     */
    suspend fun readPack(uri: Uri): PackFile.Checked = withContext(Dispatchers.IO) {
        val (name, size) = safelyOrNull { describe(uri) } ?: (null to null)
        val shown = "This file"
        when {
            name != null && !name.lowercase().endsWith(".json") -> refused("$shown is not a .json book pack")
            size != null && size > PackRules.MAX_BYTES -> refused("$shown is larger than 5 MB")
            else -> {
                val bytes = safelyOrNull {
                    (context.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use {
                        LibraryStore.readCapped(it, PackRules.MAX_BYTES)
                    }
                }
                if (bytes == null) refused("$shown could not be read, or is larger than 5 MB") else PackFile.check(bytes, shown)
            }
        }
    }

    /** "Check now" and the weekly job share this; never throws. */
    suspend fun checkForUpdates() = LibraryUpdater(context).check()

    /** Plans or cancels the weekly job to match the reader's choice. */
    fun scheduleUpdates() = ReadingUpdates.ensureScheduled(context)

    val covers: CoverStore get() = CoverStore.get(context)

    private fun refused(text: String) = PackFile.Checked(null, PackVerdict(null, listOf(text), 1))

    private fun describe(uri: Uri): Pair<String?, Long?> =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null to null
            val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
            val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
            name to size
        } ?: (null to null)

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
        const val ASSET = LibraryStore.LIBRARY_ASSET
    }
}
