package com.adone.app.feature.knowledge.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.adone.app.core.database.dao.FlashcardDao
import com.adone.app.core.database.dao.LearningItemDao
import com.adone.app.core.database.dao.NoteDao
import com.adone.app.core.database.entity.Flashcard
import com.adone.app.core.database.entity.LearningItem
import com.adone.app.core.database.entity.Note
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.userMessage
import com.adone.app.feature.knowledge.domain.CardSchedule
import com.adone.app.feature.knowledge.domain.Grade
import com.adone.app.feature.knowledge.domain.LearningRules
import com.adone.app.feature.knowledge.domain.Sm2
import com.adone.app.feature.knowledge.domain.TagOps
import com.adone.app.feature.knowledge.domain.Tags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class KnowledgeRepository(
    private val notes: NoteDao,
    private val learning: LearningItemDao,
    private val cards: FlashcardDao,
) {
    constructor(c: AppContainer) : this(c.db.noteDao(), c.db.learningItemDao(), c.db.flashcardDao())

    fun observeNotes(): Flow<List<Note>> = notes.observeAll()
    fun observeLearning(): Flow<List<LearningItem>> = learning.observeAll()
    fun observeCards(): Flow<List<Flashcard>> = cards.observeAll()

    suspend fun getNote(id: String): Note? = notes.get(id)
    suspend fun saveNote(note: Note) = notes.save(note)
    suspend fun deleteNote(id: String) = notes.softDelete(id)
    suspend fun setPinned(id: String, pinned: Boolean) {
        notes.get(id)?.let { notes.save(it.copy(pinned = pinned)) }
    }

    /** Archiving also unpins: an archived note is out of the way by definition. */
    suspend fun setArchived(id: String, archived: Boolean) {
        notes.get(id)?.let { notes.save(it.copy(archived = archived, pinned = if (archived) false else it.pinned)) }
    }

    /** Renames a tag on every note that has it (archived ones included). Returns how many notes changed. */
    suspend fun renameTag(old: String, new: String): Int {
        var changed = 0
        notes.getAll().filter { Tags.has(it.tags, old) }.forEach {
            notes.save(it.copy(tags = TagOps.rename(it.tags, old, new)))
            changed++
        }
        return changed
    }

    /** Removes a tag from every note; the notes themselves stay. */
    suspend fun deleteTag(tag: String): Int {
        var changed = 0
        notes.getAll().filter { Tags.has(it.tags, tag) }.forEach {
            notes.save(it.copy(tags = TagOps.remove(it.tags, tag)))
            changed++
        }
        return changed
    }

    suspend fun saveLearning(item: LearningItem) = learning.save(item)
    suspend fun deleteLearning(id: String) = learning.softDelete(id)

    /** "+1": reads the current row so two quick taps never lose an update. */
    suspend fun incrementLearning(id: String) {
        val item = learning.get(id) ?: return
        if (!LearningRules.canIncrement(item.doneUnits, item.totalUnits)) return
        val done = LearningRules.increment(item.doneUnits, item.totalUnits)
        learning.save(item.copy(doneUnits = done, status = LearningRules.resolveStatus(item.status, done, item.totalUnits)))
    }

    suspend fun saveCard(card: Flashcard) = cards.save(card)
    suspend fun deleteCard(id: String) = cards.softDelete(id)

    /** Applies a review answer with SM-2 and stores the new schedule. */
    suspend fun grade(id: String, grade: Grade, today: Long) {
        val card = cards.get(id) ?: return
        // A double tap must not grade the same showing twice: once rescheduled, the card is no longer due.
        if (!Sm2.isDue(card.dueDate, today)) return
        val next = Sm2.review(CardSchedule(card.ease, card.intervalDays, card.reps, card.dueDate), grade, today)
        cards.save(card.copy(ease = next.ease, intervalDays = next.intervalDays, reps = next.reps, dueDate = next.dueDate))
    }

    suspend fun renameDeck(oldName: String, newName: String) {
        cards.getAll().filter { it.deck == oldName }.forEach { cards.save(it.copy(deck = newName)) }
    }

    /** Decks only exist through their cards, so deleting a deck soft-deletes every card in it. */
    suspend fun deleteDeck(name: String) {
        cards.getAll().filter { it.deck == name }.forEach { cards.softDelete(it.id) }
    }
}

/** Reading and writing note files the user picked with the system file picker. Nothing else is touched. */
object NoteFileIo {
    /** Largest text file that is read on import. */
    const val MAX_IMPORT_BYTES = 512 * 1024

    data class PickedText(val fileName: String, val text: String)

    sealed interface ReadResult {
        data class Ok(val file: PickedText) : ReadResult
        data class Failed(val reason: String) : ReadResult
    }

    suspend fun read(resolver: ContentResolver, uri: Uri): ReadResult = withContext(Dispatchers.IO) {
        try {
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "note.txt"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
            }
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_IMPORT_BYTES) return@withContext ReadResult.Failed("\"$name\" is larger than 512 KB and was not imported.")
                }
                out.toByteArray()
            } ?: return@withContext ReadResult.Failed("The file could not be opened.")
            // A text file has no NUL bytes; this keeps images and other binaries out.
            if (bytes.any { it == 0.toByte() }) return@withContext ReadResult.Failed("\"$name\" is not a text file.")
            ReadResult.Ok(PickedText(name, String(bytes, Charsets.UTF_8)))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            ReadResult.Failed(e.userMessage("The file could not be read."))
        }
    }

    suspend fun write(resolver: ContentResolver, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        try {
            resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
    }
}
