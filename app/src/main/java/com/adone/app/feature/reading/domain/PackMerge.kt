package com.adone.app.feature.reading.domain

/** Where a pack came from. */
enum class PackOrigin { BUNDLED, INSTALLED }

/** A pack as the "Library and updates" screen lists it. */
data class PackInfo(
    val name: String,
    val title: String,
    val version: Int,
    val origin: PackOrigin,
    /** Books of this pack that are in the library. */
    val books: Int,
    val cards: Int,
    /** Books left out because an earlier source already had the same id or title. */
    val dropped: Int = 0,
    /** True for a pack on the phone that is not used because the app itself carries the same or a newer version. */
    val superseded: Boolean = false,
    /** True when a copy of this pack is stored on the phone (so it can be removed). */
    val removable: Boolean = false,
)

class MergedLibrary(val books: List<Book>, val packs: List<PackInfo>)

/**
 * Puts the library together from its sources. Pure, never throws, and the result depends only on what the
 * sources hold, not on the order files happen to be listed in.
 *
 * Order of sources: the built-in library, then the bundled packs by name, then packs that exist only on the
 * phone by name. A pack on the phone with the same name as a bundled one replaces it when its version is
 * higher (it takes the bundled pack's place in the order); otherwise the bundled one is used.
 *
 * A book is left out when an earlier source already has its id, its normalised title, or (for a card) the
 * card id. Nothing a later source does can change or remove a book from an earlier one, which is what keeps
 * read marks and saved ideas pointing at the same text.
 */
object LibraryMerge {
    fun merge(base: List<Book>, bundled: List<ReadingPack>, installed: List<ReadingPack>): MergedLibrary {
        val bundledByName = LinkedHashMap<String, ReadingPack>()
        for (p in bundled.sortedWith(compareBy<ReadingPack> { it.name }.thenByDescending { it.version })) bundledByName.putIfAbsent(p.name, p)
        val installedByName = LinkedHashMap<String, ReadingPack>()
        for (p in installed.sortedWith(compareBy<ReadingPack> { it.name }.thenByDescending { it.version })) installedByName.putIfAbsent(p.name, p)

        val bookIds = HashSet<String>()
        val cardIds = HashSet<String>()
        val titles = HashSet<String>()
        val books = ArrayList<Book>()

        /** Adds what is not already there; returns books added, cards added and books dropped. */
        fun take(source: List<Book>, pack: String): Triple<Int, Int, Int> {
            var added = 0; var cards = 0; var dropped = 0
            for (b in source) {
                val title = PackRules.norm(b.title)
                if (b.id in bookIds || b.id in cardIds || title in titles) { dropped++; continue }
                val fresh = b.cards.filter { it.id !in cardIds && it.id !in bookIds && it.id != b.id }.distinctBy { it.id }
                if (fresh.isEmpty()) { dropped++; continue }
                bookIds += b.id
                titles += title
                fresh.forEach { cardIds += it.id }
                books += if (fresh.size == b.cards.size && b.pack == pack) b else b.copy(cards = fresh, pack = pack)
                added++; cards += fresh.size
            }
            return Triple(added, cards, dropped)
        }

        take(base, "")
        val infos = ArrayList<PackInfo>()
        for ((name, shipped) in bundledByName) {
            val local = installedByName[name]
            val useLocal = local != null && local.version > shipped.version
            val used = if (useLocal) local!! else shipped
            val (added, cards, dropped) = take(used.books, name)
            infos += PackInfo(name, used.title, used.version, if (useLocal) PackOrigin.INSTALLED else PackOrigin.BUNDLED, added, cards, dropped, removable = useLocal)
            if (local != null && !useLocal) {
                infos += PackInfo(name, local.title, local.version, PackOrigin.INSTALLED, 0, 0, superseded = true, removable = true)
            }
        }
        for ((name, local) in installedByName) {
            if (name in bundledByName) continue
            val (added, cards, dropped) = take(local.books, name)
            infos += PackInfo(name, local.title, local.version, PackOrigin.INSTALLED, added, cards, dropped, removable = true)
        }
        return MergedLibrary(books, infos)
    }

    /** The version of each pack that is in use: what an update is compared with. */
    fun versions(packs: List<PackInfo>): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (p in packs) out[p.name] = maxOf(out[p.name] ?: 0, p.version)
        return out
    }
}

/** What a pack file holds, shown before the reader confirms adding it. */
data class PackPreview(
    val name: String,
    val title: String,
    val version: Int,
    val books: Int,
    val cards: Int,
    /** Books that are not in the library yet. */
    val newBooks: Int,
    /** The version of this pack already in use, or 0. */
    val currentVersion: Int,
) {
    val isOlder: Boolean get() = currentVersion > 0 && version < currentVersion
    val isSame: Boolean get() = currentVersion > 0 && version == currentVersion

    companion object {
        /**
         * @param library the library as it is now
         * A book counts as new when neither its id nor its title is in the library already, leaving aside the
         * books of the pack it would replace (those are counted as new only when they really are).
         */
        fun of(pack: ReadingPack, library: Library, currentVersion: Int): PackPreview {
            val others = library.books.filter { it.pack != pack.name }
            val ids = others.mapTo(HashSet()) { it.id }
            val titles = others.mapTo(HashSet()) { PackRules.norm(it.title) }
            val known = library.books.mapTo(HashSet()) { it.id }
            val fresh = pack.books.count { it.id !in ids && PackRules.norm(it.title) !in titles && it.id !in known }
            return PackPreview(pack.name, pack.title, pack.version, pack.books.size, pack.cardCount, fresh, currentVersion)
        }
    }
}

/**
 * Remembers which books the reader's library has already held, so that books arriving later can carry a
 * "New" marker for [DAYS] days. Pure; the two values are stored as short strings in the preferences file.
 */
object NewBooks {
    const val DAYS = 14L
    private const val MAX = 20_000
    // The same shape the progress file accepts, so no book the library can hold is forgotten between runs.
    private val ID = Regex("[A-Za-z0-9_-]{1,32}")

    class Result(val seen: Set<String>, val fresh: Map<String, Long>, val changed: Boolean) {
        val newIds: Set<String> get() = fresh.keys
    }

    /**
     * @param seen every book id seen so far, or null the very first time (then nothing is marked new: the
     *   library the reader starts with is not news)
     * @param fresh book id to the day it first appeared
     */
    fun update(seen: Set<String>?, fresh: Map<String, Long>, current: Collection<String>, today: Long): Result {
        val currentSet = current.toHashSet()
        if (seen == null) return Result(currentSet, emptyMap(), true)
        val kept = fresh.filter { (id, day) -> id in currentSet && today - day in 0 until DAYS }
        val arrived = currentSet.filter { it !in seen }
        val nextFresh = if (arrived.isEmpty()) kept else kept + arrived.associateWith { today }
        val nextSeen = if (arrived.isEmpty()) seen else seen + arrived
        return Result(nextSeen, nextFresh, arrived.isNotEmpty() || kept.size != fresh.size)
    }

    fun encodeSeen(seen: Set<String>): String = seen.sorted().joinToString(",")
    fun decodeSeen(raw: String?): Set<String>? =
        raw?.splitToSequence(',')?.map { it.trim() }?.filter { ID.matches(it) }?.take(MAX)?.toSet()

    fun encodeFresh(fresh: Map<String, Long>): String = fresh.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }
    fun decodeFresh(raw: String?): Map<String, Long> {
        val out = HashMap<String, Long>()
        raw.orEmpty().splitToSequence(',').take(MAX).forEach { entry ->
            val id = entry.substringBefore(':').trim()
            val day = entry.substringAfter(':', "").trim().toLongOrNull()
            if (ID.matches(id) && day != null) out[id] = day
        }
        return out
    }
}

/** How the books of a shelf are ordered. [key] is what is stored. */
enum class BookSort(val key: String, val label: String) {
    SHELF("shelf", "Shelf order"),
    TITLE("title", "Title"),
    AUTHOR("author", "Author"),
    UNREAD("unread", "Unread first"),
    SHORTEST("short", "Shortest");

    companion object {
        fun of(key: String?): BookSort = entries.firstOrNull { it.key == key } ?: SHELF

        private val ARTICLE = Regex("^(the|a|an) ")
        private fun titleKey(b: Book): String = PackRules.norm(b.title).replace(ARTICLE, "")

        /** Sorted by the author's last name, as on a shelf. */
        private fun authorKey(b: Book): String {
            val words = PackRules.norm(b.author.substringBefore(" and ").substringBefore(',').substringBefore('&'))
            return words.substringAfterLast(' ') + " " + words
        }

        /** Stable: books that compare equal keep their library order. New books lead every order except by name. */
        fun sort(books: List<Book>, mode: BookSort, read: Set<String>, newIds: Set<String> = emptySet()): List<Book> = when (mode) {
            SHELF -> books.sortedBy { if (it.id in newIds) 0 else 1 }
            TITLE -> books.sortedBy { titleKey(it) }
            AUTHOR -> books.sortedWith(compareBy<Book> { authorKey(it) }.thenBy { titleKey(it) })
            // Started books first, then untouched ones, finished ones last.
            UNREAD -> books.sortedBy { b ->
                val done = b.cards.count { it.id in read }
                when { done == b.cards.size -> 2; done > 0 -> 0; else -> 1 }
            }
            SHORTEST -> books.sortedWith(compareBy<Book> { it.minutes }.thenBy { it.cards.size })
        }
    }
}

/** The reader's choices that are not progress: stored as short strings next to it. */
object ReadingChoices {
    /** Shelf keys, comma separated; only shelves that exist are kept, at most all of them. */
    fun decodePreferred(raw: String?): Set<String> {
        val known = ReadingCategories.shelves.mapTo(HashSet()) { it.key }
        return raw.orEmpty().splitToSequence(',').map { it.trim() }.filter { it in known }.take(known.size).toCollection(LinkedHashSet())
    }

    fun encodePreferred(keys: Set<String>): String = ReadingCategories.shelves.map { it.key }.filter { it in keys }.joinToString(",")
}
