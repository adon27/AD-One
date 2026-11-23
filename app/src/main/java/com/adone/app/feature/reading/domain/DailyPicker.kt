package com.adone.app.feature.reading.domain

/**
 * Chooses "Today's five". Pure: the same library, day and read marks always give the same cards.
 *
 * The library is walked in cycles. A cycle is as many days as it takes to show every card once at
 * [PER_DAY] a day; each cycle has its own shuffled order, seeded by the cycle number, and day d of the
 * cycle takes the d-th slice of that order. So the cards change every day and none comes back until the
 * whole library has been offered. Cards the reader has already seen elsewhere are swapped for unread ones.
 */
object DailyPicker {
    const val PER_DAY = 5

    /** Days needed to offer [cards] cards once. */
    fun cycleDays(cards: Int, perDay: Int = PER_DAY): Int = if (cards <= 0 || perDay <= 0) 1 else (cards + perDay - 1) / perDay

    /** The shuffled order of one cycle. Sorted first, so it does not depend on the order of the content file. */
    fun order(ids: Collection<String>, cycle: Long): List<String> {
        val list = ids.distinct().sorted().toMutableList()
        val random = SplitMix(cycle * 0x9E3779B97F4A7C15uL.toLong() + 0x5EED)
        for (i in list.lastIndex downTo 1) {
            val j = random.below(i + 1)
            val t = list[i]; list[i] = list[j]; list[j] = t
        }
        return list
    }

    fun pick(ids: Collection<String>, epochDay: Long, read: Set<String> = emptySet(), perDay: Int = PER_DAY): List<String> {
        val n = ids.distinct().size
        if (n == 0 || perDay <= 0) return emptyList()
        val days = cycleDays(n, perDay).toLong()
        val order = order(ids, Math.floorDiv(epochDay, days))
        val start = Math.floorMod(epochDay, days).toInt() * perDay
        val count = minOf(perDay, n)
        // The last day of a cycle may run past the end; it is topped up from the start of the same order.
        val slots = MutableList(count) { order[(start + it) % n] }
        val taken = slots.toHashSet()
        // Replacements come from what follows today's slice, so an unread card is brought forward, never pushed back.
        var cursor = start + count
        var scanned = 0
        for (i in slots.indices) {
            if (slots[i] !in read) continue
            while (scanned < n) {
                val candidate = order[cursor % n]
                cursor++; scanned++
                if (candidate !in read && taken.add(candidate)) { slots[i] = candidate; break }
            }
            // Nothing unread is left: the library has been read through, and the day's own cards are shown again.
        }
        return slots
    }

    /**
     * The cards "Today's five" is drawn from. With no preference it is the whole library. With preferred
     * shelves it is their cards, for as long as at least [perDay] of them are still unread; after that (or when
     * the preference matches nothing, for example after a pack was removed) the whole library is used again,
     * so a preference can never leave the day empty or stuck on cards already read.
     */
    fun pool(library: Library, preferred: Set<String>, read: Set<String> = emptySet(), perDay: Int = PER_DAY): List<String> {
        if (preferred.isEmpty()) return library.cardIds
        val ids = library.books.filter { ReadingCategories.shelfKey(it.category) in preferred }.flatMap { b -> b.cards.map { it.id } }
        return if (ids.count { it !in read } >= perDay) ids else library.cardIds
    }

    /**
     * Keeps the cards chosen for [today] fixed for the whole day (reading one must not reshuffle the rest, and
     * neither must a pack that arrives during the day). A new choice is made on a new day, or when a chosen
     * card is no longer in the library.
     */
    fun forDay(state: ReadingState, library: Library, today: Long, preferred: Set<String> = emptySet()): ReadingState {
        val keep = state.todayDay == today && state.todayIds.isNotEmpty() && state.todayIds.all { library.card(it) != null }
        return if (keep) state else state.copy(todayDay = today, todayIds = pick(pool(library, preferred, state.read), today, state.read))
    }

    /**
     * After the reader changed which shelves they prefer: today's cards are chosen again only while none of
     * them has been read, so a day already begun is never rearranged. Otherwise the change counts from tomorrow.
     */
    fun afterPreferenceChange(state: ReadingState, library: Library, today: Long, preferred: Set<String>): ReadingState =
        if (state.todayIds.any { it in state.read }) state
        else state.copy(todayDay = today, todayIds = pick(pool(library, preferred, state.read), today, state.read))

    /** SplitMix64: tiny, well mixed, and identical on every device, unlike a platform random source might be. */
    private class SplitMix(private var state: Long) {
        fun next(): Long {
            state += 0x9E3779B97F4A7C15uL.toLong()
            var z = state
            z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
            z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
            return z xor (z ushr 31)
        }

        fun below(bound: Int): Int = Math.floorMod(next(), bound.toLong()).toInt()
    }
}

/** Which cards a reading session shows, and where it starts. */
object ReaderSets {
    const val TODAY = "today"
    const val BOOK = "book"
    const val SAVED = "saved"

    fun resolve(library: Library, state: ReadingState, kind: String, arg: String): List<String> = when (kind) {
        TODAY -> state.todayIds.filter { library.card(it) != null }
        BOOK -> library.book(arg)?.cards?.map { it.id }.orEmpty()
        SAVED -> state.saved.keys.filter { library.card(it) != null }
        else -> emptyList()
    }

    /** [requested] when it is a real position, else the first card not read yet, else the beginning. */
    fun startIndex(ids: List<String>, read: Set<String>, requested: Int): Int =
        if (requested in ids.indices) requested else ids.indexOfFirst { it !in read }.coerceAtLeast(0)

    /** The book to offer under "Continue": the one last read from, while it is started but not finished. */
    fun continueBook(library: Library, state: ReadingState): Book? =
        library.book(state.lastBook)?.takeIf { b -> b.cards.any { it.id in state.read } && b.cards.any { it.id !in state.read } }

    fun readIn(book: Book, read: Set<String>): Int = book.cards.count { it.id in read }
}
