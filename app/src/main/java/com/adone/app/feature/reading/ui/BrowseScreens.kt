package com.adone.app.feature.reading.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.BookSort
import com.adone.app.feature.reading.domain.CardText
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.domain.ReadingCategories
import com.adone.app.feature.reading.domain.ReadingSearch
import com.adone.app.feature.reading.domain.ReadingText

private fun listPadding(padding: PaddingValues) =
    PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp)

/** The books on one shelf, in the order the reader chose. */
@Composable
fun ReadingCategoryScreen(vm: ReadingViewModel, categoryKey: String, onBack: () -> Unit, onBook: (String) -> Unit) {
    val state by vm.state.collectState()
    ScreenScaffold(title = ReadingCategories.shelf(categoryKey).name, onBack = onBack) { padding ->
        if (state.loading) { CenterMessage("Opening the library…"); return@ScreenScaffold }
        state.error?.let { CenterMessage(it); return@ScreenScaffold }
        val library = state.library
        val shelf = library.inCategory(categoryKey)
        if (shelf.isEmpty()) {
            Box(Modifier.padding(padding)) { EmptyState(Icons.Filled.AutoStories, "No books here", "This shelf is empty in the library on this phone.") }
            return@ScreenScaffold
        }
        val books = remember(shelf, state.sort, state.progress.read, library) { BookSort.sort(shelf, state.sort, state.progress.read, library.newIds) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding)) {
            item(key = "count") {
                val fresh = shelf.count { library.isNew(it) }
                Text(
                    "${ReadingText.books(shelf.size)} · ${ReadingText.ideas(shelf.sumOf { it.cards.size })}" + if (fresh > 0) " · $fresh new" else "",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
            if (shelf.size > 1) item(key = "sort") {
                ChipRow(BookSort.entries, state.sort, { vm.setSort(it) }, Modifier.padding(vertical = 4.dp).testTag("reading_sort")) { it.label }
            }
            itemsIndexed(books, key = { _, book -> book.id }) { index, book ->
                BookCard(
                    book, ReaderSets.readIn(book, state.progress.read), library.isNew(book), state.realCovers,
                    if (index < 12) Modifier.enterStagger(index) else Modifier,
                ) { onBook(book.id) }
            }
        }
    }
}

@Composable
private fun BookCard(book: Book, read: Int, isNew: Boolean, realCovers: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AdCard(modifier.padding(vertical = 4.dp).testTag("reading_book_${book.id}"), onClick = onClick) {
        Row {
            BookCover(book, realCovers, Modifier.width(64.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (isNew) NewBadge(Modifier.padding(bottom = 4.dp))
                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(ReadingText.bookLine(book), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text(book.why, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        LabeledProgress(ReadingText.bookMeta(book), if (book.cards.isEmpty()) 0f else read / book.cards.size.toFloat(), "$read of ${book.cards.size} read")
    }
}

/** One book: why it is worth reading, its ideas, and the reminder that the cards do not replace it. */
@Composable
fun ReadingBookScreen(vm: ReadingViewModel, bookId: String, onBack: () -> Unit, onRead: (start: Int) -> Unit) {
    val state by vm.state.collectState()
    val book = state.library.book(bookId)
    ScreenScaffold(title = book?.title ?: "Book", onBack = onBack) { padding ->
        if (state.loading) { CenterMessage("Opening the library…"); return@ScreenScaffold }
        state.error?.let { CenterMessage(it); return@ScreenScaffold }
        if (book == null) { CenterMessage("This book is not in the library on this phone."); return@ScreenScaffold }
        val read = state.progress.read
        val done = ReaderSets.readIn(book, read)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding)) {
            item(key = "about") {
                AdCard(Modifier.enterStagger(0)) {
                    Row {
                        BookCover(book, state.realCovers, Modifier.width(112.dp))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            if (state.library.isNew(book)) NewBadge(Modifier.padding(bottom = 4.dp))
                            Text(book.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                            Text(ReadingText.bookLine(book), style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                            Text(
                                "${ReadingCategories.name(book.category)} · ${ReadingText.bookMeta(book)}",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Why read it", style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                    Text(book.why, style = MaterialTheme.typography.bodyLarge)
                    LabeledProgress("Your progress", done / book.cards.size.coerceAtLeast(1).toFloat(), "$done of ${book.cards.size} read")
                    Spacer(Modifier.height(4.dp))
                    // -1: the reader opens on the first idea not read yet.
                    Button(onClick = { onRead(-1) }, modifier = Modifier.fillMaxWidth().testTag("reading_read_all")) { Text("Read all") }
                }
            }
            item(key = "note") { IntroductionNote() }
            item(key = "ideas") { SectionHeader("Ideas from this book") }
            itemsIndexed(book.cards, key = { _, card -> card.id }) { index, card ->
                val isRead = card.id in read
                ListRow(
                    title = card.title,
                    subtitle = if (isRead) "Read" else "Not read yet",
                    modifier = Modifier.testTag("reading_idea_${card.id}").enterStagger(index + 1),
                    leading = {
                        Icon(
                            if (isRead) Icons.Filled.Check else Icons.Filled.RadioButtonUnchecked, contentDescription = null,
                            tint = if (isRead) AdColors.Good else AdColors.TextDim,
                        )
                    },
                    trailing = if (state.isSaved(card.id)) ({ Icon(Icons.Filled.Favorite, contentDescription = "Saved", tint = AdColors.Blue) }) else null,
                    onClick = { onRead(index) },
                )
            }
        }
    }
}

/** Search across book titles, authors and the text of every idea. */
@Composable
fun ReadingSearchScreen(vm: ReadingViewModel, onBack: () -> Unit, onBook: (String) -> Unit, onIdea: (bookId: String, index: Int) -> Unit) {
    val state by vm.state.collectState()
    var query by rememberSaveable { mutableStateOf("") }
    val library = state.library
    val hits = remember(query, library) { ReadingSearch.search(library, query) }
    val focus = remember { FocusRequester() }
    // The keyboard opens straight away; requesting focus can fail while the field is still being attached, which is harmless.
    LaunchedEffect(state.loading) { if (!state.loading) safelyOrNull { focus.requestFocus() } }

    ScreenScaffold(title = "Search the library", onBack = onBack) { padding ->
        if (state.loading) { CenterMessage("Opening the library…"); return@ScreenScaffold }
        state.error?.let { CenterMessage(it); return@ScreenScaffold }
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding() + 8.dp)) {
            TextInput(
                query, { query = it }, "Search books, authors and ideas",
                modifier = Modifier.padding(horizontal = 16.dp).focusRequester(focus),
                placeholder = "For example: sleep, Seneca, habits", maxLength = 60,
            )
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            ) {
                when {
                    !ReadingSearch.isSearchable(query) -> item(key = "hint") {
                        Text(
                            "Type a word or two. The search looks in titles, authors and the text of all ${ReadingText.ideas(library.cards.size)}.",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    hits.isEmpty -> item(key = "none") {
                        EmptyState(Icons.Filled.Search, "Nothing found", "Try a shorter word, an author's name or a topic such as money or memory.")
                    }
                    else -> {
                        if (hits.books.isNotEmpty()) {
                            item(key = "books") { SectionHeader("Books (${hits.books.size}${if (hits.moreBooks) "+" else ""})") }
                            items(hits.books, key = { "b:" + it.id }) { book ->
                                ListRow(
                                    title = book.title, subtitle = ReadingText.bookLine(book), modifier = Modifier.testTag("reading_book_${book.id}"),
                                    leading = { BookCover(book, state.realCovers, Modifier.width(36.dp)) },
                                    trailing = if (library.isNew(book)) ({ NewBadge() }) else null,
                                    onClick = { onBook(book.id) },
                                )
                            }
                            if (hits.moreBooks) item(key = "moreBooks") {
                                Text(
                                    "Showing the first ${ReadingSearch.MAX_BOOKS} books. Add a word to narrow the search.",
                                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                        if (hits.cards.isNotEmpty()) {
                            item(key = "ideas") { SectionHeader("Ideas (${hits.cards.size}${if (hits.moreCards) "+" else ""})") }
                            items(hits.cards, key = { "c:" + it.id }) { card ->
                                val book = library.bookOf(card)
                                ListRow(
                                    title = card.title,
                                    subtitle = listOfNotNull(book?.title, book?.author).joinToString(" · "),
                                    onClick = { if (book != null) onIdea(book.id, book.cards.indexOfFirst { it.id == card.id }) },
                                )
                            }
                            if (hits.moreCards) item(key = "more") {
                                Text(
                                    "Showing the first ${ReadingSearch.MAX_CARDS} ideas. Add a word to narrow the search.",
                                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Ideas the reader kept. Each is also an ordinary note in Knowledge, which is what backups carry. */
@Composable
fun ReadingSavedScreen(vm: ReadingViewModel, onBack: () -> Unit, onOpen: (index: Int) -> Unit) {
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    ReadingMessages(vm, state.message, snackbar)
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    val library = state.library
    // Same order and same filter as ReaderSets.resolve(SAVED), so a row's position is its page in the reader.
    val saved = state.progress.saved.keys.mapNotNull { library.card(it) }

    ScreenScaffold(title = "Saved ideas", onBack = onBack, snackbar = snackbar) { padding ->
        if (state.loading) { CenterMessage("Opening the library…"); return@ScreenScaffold }
        state.error?.let { CenterMessage(it); return@ScreenScaffold }
        if (saved.isEmpty()) {
            Box(Modifier.padding(padding)) {
                EmptyState(Icons.Filled.FavoriteBorder, "Nothing saved yet", "Tap the heart on any idea. It is kept here and as a note in Knowledge.")
            }
            return@ScreenScaffold
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding)) {
            item(key = "about") {
                Text(
                    "Each saved idea is also a note in Knowledge, tagged \"${CardText.NOTE_TAG}\", so it appears in search and in your backups.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            itemsIndexed(saved, key = { _, card -> card.id }) { index, card ->
                ListRow(
                    title = card.title,
                    subtitle = CardText.attribution(library.bookOf(card)),
                    modifier = Modifier.testTag("reading_saved_${card.id}").enterStagger(index),
                    leading = { Icon(Icons.Filled.Favorite, contentDescription = null, tint = AdColors.Blue) },
                    onClick = { onOpen(index) },
                    onDelete = { removingId = card.id },
                )
            }
        }
    }

    saved.firstOrNull { it.id == removingId }?.let { card ->
        ConfirmDialog(
            title = "Remove from Saved?",
            text = "\"${card.title}\" will be removed from Saved, and the note AD ONE made for it will be deleted from Knowledge. If you have edited that note, it is kept.",
            confirmLabel = "Remove",
            onConfirm = { vm.toggleSaved(card.id); removingId = null },
            onDismiss = { removingId = null },
        )
    }
}
