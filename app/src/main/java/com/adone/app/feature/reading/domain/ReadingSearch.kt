package com.adone.app.feature.reading.domain

/** What a search found. [moreCards] is true when the list of ideas was cut at [ReadingSearch.MAX_CARDS]. */
data class SearchHits(val books: List<Book> = emptyList(), val cards: List<IdeaCard> = emptyList(), val moreCards: Boolean = false) {
    val isEmpty: Boolean get() = books.isEmpty() && cards.isEmpty()
}

/**
 * Search across book titles, authors, categories and the text of every card. Every word typed must appear
 * (as part of a word, in any order, ignoring case). Ideas whose title matches come before those that match
 * only in the body.
 */
object ReadingSearch {
    const val MIN_QUERY = 2
    const val MAX_CARDS = 60
    private const val MAX_TERMS = 6

    fun terms(query: String): List<String> =
        Library.fold(query).split(Regex("\\s+")).map { it.trim(',', '.', ';', ':', '"', '\'', '?', '!') }.filter { it.isNotEmpty() }.distinct().take(MAX_TERMS)

    /** False for an empty or one-letter query, which would match nearly everything. */
    fun isSearchable(query: String): Boolean = terms(query).sumOf { it.length } >= MIN_QUERY

    fun search(library: Library, query: String): SearchHits {
        if (!isSearchable(query)) return SearchHits()
        val terms = terms(query)
        val books = library.books.filter { b -> library.searchText(b).let { text -> terms.all { it in text } } }
        val matching = library.cards.filter { c -> library.searchText(c).let { text -> terms.all { it in text } } }
        val (inTitle, inBody) = matching.partition { c -> Library.fold(c.title).let { title -> terms.all { it in title } } }
        val ranked = inTitle + inBody
        return SearchHits(books, ranked.take(MAX_CARDS), ranked.size > MAX_CARDS)
    }
}
