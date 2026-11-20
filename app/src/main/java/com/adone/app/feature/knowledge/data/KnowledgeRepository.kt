package com.adone.app.feature.knowledge.data

import com.adone.app.core.database.dao.FlashcardDao
import com.adone.app.core.database.dao.LearningItemDao
import com.adone.app.core.database.dao.NoteDao
import com.adone.app.core.database.entity.Flashcard
import com.adone.app.core.database.entity.LearningItem
import com.adone.app.core.database.entity.Note
import com.adone.app.core.di.AppContainer
import com.adone.app.feature.knowledge.domain.CardSchedule
import com.adone.app.feature.knowledge.domain.Grade
import com.adone.app.feature.knowledge.domain.LearningRules
import com.adone.app.feature.knowledge.domain.Sm2
import kotlinx.coroutines.flow.Flow

class KnowledgeRepository(
    private val notes: NoteDao,
    private val learning: LearningItemDao,
    private val cards: FlashcardDao,
) {
    constructor(c: AppContainer) : this(c.db.noteDao(), c.db.learningItemDao(), c.db.flashcardDao())

    fun observeNotes(): Flow<List<Note>> = notes.observeAll()
    fun observeLearning(): Flow<List<LearningItem>> = learning.observeAll()
    fun observeCards(): Flow<List<Flashcard>> = cards.observeAll()

    suspend fun saveNote(note: Note) = notes.save(note)
    suspend fun deleteNote(id: String) = notes.softDelete(id)
    suspend fun setPinned(id: String, pinned: Boolean) {
        notes.get(id)?.let { notes.save(it.copy(pinned = pinned)) }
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
