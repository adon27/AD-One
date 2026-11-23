package com.adone.app.feature.reading.domain

import java.util.Locale

/** A shelf of the library. The known shelves are fixed in code; the content files refer to categories by [key]. */
data class ReadingCategory(val key: String, val name: String)

object ReadingCategories {
    val all: List<ReadingCategory> = listOf(
        ReadingCategory("habits", "Habits & Productivity"),
        ReadingCategory("mind", "Mind & Psychology"),
        ReadingCategory("money", "Money & Careers"),
        ReadingCategory("health", "Health, Sleep & Body"),
        ReadingCategory("thinking", "Thinking & Decisions"),
        ReadingCategory("philosophy", "Philosophy & Meaning"),
        ReadingCategory("science", "Science & Nature"),
        ReadingCategory("history", "History & Society"),
        ReadingCategory("people", "Communication & Relationships"),
        ReadingCategory("creativity", "Creativity & Learning"),
        ReadingCategory("future", "Technology & the Future"),
        ReadingCategory("faith", "Faith & Spirit"),
        ReadingCategory("work", "Work & Career"),
        ReadingCategory("family", "Family & Relationships"),
    )
    val keys: Set<String> = all.map { it.key }.toSet()

    /** Where a book goes when a newer pack uses a category this version of the app has never heard of. */
    val MORE = ReadingCategory("more", "More")

    /** Every shelf that can be shown, the catch-all last. */
    val shelves: List<ReadingCategory> = all + MORE

    /** A category key as a content file may write it: a short plain word. Anything else is not a category at all. */
    private val KEY = Regex("[a-z0-9_]{1,24}")
    fun wellFormed(key: String): Boolean = KEY.matches(key)

    fun of(key: String): ReadingCategory? = all.firstOrNull { it.key == key }

    /** The shelf a category is shown on: its own when the app knows it, else "More". Never fails. */
    fun shelf(key: String): ReadingCategory = of(key) ?: MORE
    fun shelfKey(key: String): String = if (key in keys) key else MORE.key
    fun name(key: String): String = shelf(key).name
}

/** One idea from a book, explained in the app's own words. [tryThis] is an optional one-line action. */
data class IdeaCard(val id: String, val bookId: String, val title: String, val body: String, val tryThis: String = "")

/** [year] is text because the classics need "c. 4th century BCE". [minutes] is the reading time of all its cards. */
data class Book(
    val id: String,
    val title: String,
    val author: String,
    val year: String,
    val category: String,
    val why: String,
    val minutes: Int,
    val cards: List<IdeaCard>,
    /** Name of the pack the book came from; "" for the library that has always shipped with the app. */
    val pack: String = "",
)

/**
 * The whole library, immutable once loaded. Lookups are by the short ids used in the content files.
 * [newIds] are the books that arrived recently (see [NewBooks]); they carry a "New" marker for a while.
 */
class Library(val books: List<Book>, val newIds: Set<String> = emptySet()) {
    val cards: List<IdeaCard> = books.flatMap { it.cards }
    val cardIds: List<String> = cards.map { it.id }
    private val bookById: Map<String, Book> = books.associateBy { it.id }
    private val cardById: Map<String, IdeaCard> = cards.associateBy { it.id }
    private val byShelf: Map<String, List<Book>> = books.groupBy { ReadingCategories.shelfKey(it.category) }

    // Built once with the library (which is loaded off the main thread), so searching never lower-cases the text again.
    private val bookText: Map<String, String> = books.associate { it.id to fold("${it.title} ${it.author} ${ReadingCategories.name(it.category)}") }
    private val cardText: Map<String, String> = cards.associate { c ->
        val b = bookById[c.bookId]
        c.id to fold("${c.title} ${c.body} ${c.tryThis} ${b?.title.orEmpty()} ${b?.author.orEmpty()}")
    }

    val isEmpty: Boolean get() = cards.isEmpty()

    /** The shelves that have at least one book, in their fixed order, "More" last. */
    val shelves: List<ReadingCategory> = ReadingCategories.shelves.filter { byShelf[it.key]?.isNotEmpty() == true }

    /** Books that arrived recently, in library order. */
    val newBooks: List<Book> = if (newIds.isEmpty()) emptyList() else books.filter { it.id in newIds }

    fun book(id: String): Book? = bookById[id]
    fun card(id: String): IdeaCard? = cardById[id]
    fun bookOf(card: IdeaCard): Book? = bookById[card.bookId]

    /** Books on the shelf [key]; "more" gives every book whose category this version of the app does not know. */
    fun inCategory(key: String): List<Book> = byShelf[key].orEmpty()
    fun isNew(book: Book): Boolean = book.id in newIds
    fun searchText(book: Book): String = bookText[book.id].orEmpty()
    fun searchText(card: IdeaCard): String = cardText[card.id].orEmpty()

    companion object {
        val EMPTY = Library(emptyList())
        fun fold(text: String): String = text.lowercase(Locale.ROOT)
    }
}

/** Every piece of text made from a card: what is shared, what is saved as a note, what a screen reader says. */
object CardText {
    const val NOTE_TAG = "reading"
    private const val MAX_NOTE_TITLE = 100

    /** Shown on every card: an idea is never presented without its source. */
    fun attribution(book: Book?): String = if (book == null) "" else "From ${book.title} by ${book.author}"

    private fun blocks(card: IdeaCard, book: Book?): List<String> = listOf(
        card.body.trim(),
        if (card.tryThis.isBlank()) "" else "Try this: ${card.tryThis.trim()}",
        attribution(book),
    ).filter { it.isNotBlank() }

    fun noteTitle(card: IdeaCard): String = card.title.trim().take(MAX_NOTE_TITLE)
    fun noteContent(card: IdeaCard, book: Book?): String = blocks(card, book).joinToString("\n\n")

    fun share(card: IdeaCard, book: Book?): String = (listOf(card.title.trim()) + blocks(card, book)).joinToString("\n\n")

    /** One block for TalkBack: title, body, action, source. */
    fun spoken(card: IdeaCard, book: Book?): String = (listOf(card.title.trim().trimEnd('.', '?', '!') + ".") + blocks(card, book)).joinToString(" ")

    /**
     * Fingerprint of a note as AD ONE wrote it (FNV-1a, 32 bit, as 8 hex digits). Stored next to the note id so
     * that "unsave" can tell an untouched note from one the user has since edited, even after the library text changes.
     */
    fun hash(title: String, content: String): String {
        var h = 0x811C9DC5.toInt()
        for (ch in "$title\n$content") {
            h = h xor ch.code
            h *= 16777619
        }
        return h.toUInt().toString(16).padStart(8, '0')
    }
}

/** Short texts with numbers in them, kept here so the wording and plurals are tested. */
object ReadingText {
    fun ideas(n: Int): String = if (n == 1) "1 idea" else "$n ideas"
    fun days(n: Int): String = if (n == 1) "1 day" else "$n days"
    fun minutes(n: Int): String = if (n <= 1) "1 min" else "$n min"

    /** The line on the completion screen, for example "5 ideas today · streak 3". */
    fun completion(readToday: Int, streak: Int): String = "${ideas(readToday)} today · streak $streak"

    fun bookLine(book: Book): String = listOf(book.author, book.year).filter { it.isNotBlank() }.joinToString(" · ")
    fun bookMeta(book: Book): String = "${ideas(book.cards.size)} · ${minutes(book.minutes)}"
    fun books(n: Int): String = if (n == 1) "1 book" else "$n books"
    fun packs(n: Int): String = if (n == 1) "1 pack" else "$n packs"
}
