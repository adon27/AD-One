package com.adone.app.feature.reading.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AuroraBox
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.animatedInt
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.Dates
import com.adone.app.feature.reading.domain.DailyPicker
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.domain.ReadingCategory
import com.adone.app.feature.reading.domain.ReadingText
import com.adone.app.feature.reading.domain.Streaks
import com.adone.app.feature.reading.domain.UpdateChoice

/** Front page of Reading Corner: today's five ideas, the streak, a book in progress, saved ideas and the shelves. */
@Composable
fun ReadingHomeScreen(
    vm: ReadingViewModel,
    onBack: () -> Unit,
    onRead: (kind: String, arg: String, start: Int) -> Unit,
    onCategory: (String) -> Unit,
    onSearch: () -> Unit,
    onSaved: () -> Unit,
    onBook: (String) -> Unit,
    onLibrary: () -> Unit,
) {
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    ReadingMessages(vm, state.message, snackbar)
    // Coming back after midnight: yesterday's five and yesterday's count must not be shown as today's.
    LaunchedEffect(state.loading) { vm.refreshDay() }

    ScreenScaffold(
        title = "Reading Corner", onBack = onBack, snackbar = snackbar,
        actions = {
            IconButton(onClick = onSearch, enabled = !state.loading && state.error == null, modifier = Modifier.testTag("reading_search")) {
                Icon(Icons.Filled.Search, contentDescription = "Search books and ideas")
            }
        },
    ) { padding ->
        if (state.loading) { CenterMessage("Opening the library…"); return@ScreenScaffold }
        state.error?.let { CenterMessage(it); return@ScreenScaffold }
        val library = state.library
        val read = state.progress.read
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        ) {
            item(key = "hero") { Hero(state, Modifier.enterStagger(0)) }
            item(key = "today") {
                TodayCard(state, Modifier.padding(top = 12.dp).enterStagger(1)) { onRead(ReaderSets.TODAY, NO_ARG, -1) }
            }
            state.continueBook?.let { book ->
                item(key = "continue") {
                    AdCard(Modifier.padding(top = 12.dp).testTag("reading_continue").enterStagger(2), onClick = { onRead(ReaderSets.BOOK, book.id, -1) }) {
                        Text("Continue", style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                        Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${book.author} · ${ReaderSets.readIn(book, read)} of ${book.cards.size} read",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        )
                    }
                }
            }
            item(key = "saved") {
                val count = state.progress.saved.keys.count { library.card(it) != null }
                AdCard(Modifier.padding(top = 12.dp).testTag("reading_saved").enterStagger(3), onClick = onSaved) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Favorite, contentDescription = null, tint = AdColors.Blue)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Saved", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (count == 0) "Tap the heart on a card to keep it in your notes" else "${ReadingText.ideas(count)} kept in your Knowledge notes",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = AdColors.TextDim)
                    }
                }
            }
            if (state.updates == UpdateChoice.UNDECIDED) item(key = "updates") {
                UpdatesQuestion(Modifier.padding(top = 12.dp), onYes = { vm.setUpdates(true) }, onNo = { vm.setUpdates(false) })
            }
            if (state.problems.isNotEmpty()) item(key = "problems") {
                AdCard(Modifier.padding(top = 12.dp).testTag("reading_problems"), onClick = onLibrary) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = AdColors.Warn)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Some books could not be loaded", style = MaterialTheme.typography.titleSmall)
                            state.problems.take(3).forEach {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            val fresh = library.newBooks
            if (fresh.isNotEmpty()) {
                item(key = "newHeader") { SectionHeader("New in your library (${fresh.size})") }
                item(key = "newBooks") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("reading_new_books")) {
                        items(fresh.take(MAX_NEW_SHOWN), key = { "n:" + it.id }) { book ->
                            Column(
                                Modifier.width(96.dp).clickable(onClickLabel = "Open ${book.title}") { onBook(book.id) }
                                    .semantics(mergeDescendants = true) {},
                            ) {
                                BookCover(book, state.realCovers, Modifier.fillMaxWidth())
                                Text(book.title, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
            item(key = "shelves") { SectionHeader("Browse by category") }
            itemsIndexed(library.shelves.chunked(2), key = { _, pair -> "cat:" + pair.first().key }) { row, pair ->
                Row(Modifier.padding(vertical = 4.dp).enterStagger(4 + row), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { category ->
                        val books = library.inCategory(category.key)
                        CategoryTile(
                            category, books.size, books.sumOf { ReaderSets.readIn(it, read) }, books.sumOf { it.cards.size },
                            Modifier.weight(1f),
                        ) { onCategory(category.key) }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            item(key = "library") {
                AdCard(Modifier.padding(top = 12.dp).testTag("reading_library"), onClick = onLibrary) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null, tint = AdColors.Blue)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Library and updates", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${ReadingText.packs(state.packs.count { !it.superseded })} · add packs, covers, new books",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = AdColors.TextDim)
                    }
                }
            }
            item(key = "about") {
                Column {
                    IntroductionNote()
                    Text(
                        "${ReadingText.books(library.books.size)} · ${ReadingText.ideas(library.cards.size)} · everything here works offline.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
        }
    }
}

/** Streak and ideas read, with rings that sweep to their values: today's five outside, the whole library inside. */
@Composable
private fun Hero(state: ReadingUi, modifier: Modifier = Modifier) {
    val total = state.library.cards.size
    val readAll = state.progress.read.count { state.library.card(it) != null }
    val todayTotal = state.todayIds.size.coerceAtLeast(1)
    // The rings start empty and fill once the card is on screen; an animated value otherwise starts at its target.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val streak by animatedInt(state.streak)
    val atRisk = Streaks.atRisk(state.progress, state.today)
    val summary = "Reading streak ${ReadingText.days(state.streak)}. ${state.todayDone} of ${state.todayIds.size} of today's ideas read. " +
        "$readAll of $total ideas read in all." + if (atRisk) " Read one idea today to keep your streak." else ""
    AuroraBox(modifier.fillMaxWidth().semantics { contentDescription = summary }) {
        Row(Modifier.fillMaxWidth().padding(20.dp).clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
            ProgressRings(
                arcs = listOf(
                    RingArc(if (shown) state.todayDone / todayTotal.toFloat() else 0f, AdColors.Blue),
                    RingArc(if (shown && total > 0) readAll / total.toFloat() else 0f, AdColors.BlueSoft),
                ),
                diameter = 108.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${state.todayDone}/${state.todayIds.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = AdColors.Text)
                    Text("today", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
                }
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = if (state.streak > 0) AdColors.Warn else AdColors.TextDim, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("$streak", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = AdColors.Text)
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.streak == 1) "day in a row" else "days in a row", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                }
                Text(
                    when {
                        atRisk -> "Read one idea today to keep it"
                        state.streak == 0 -> "Read one idea to start a streak"
                        state.progress.bestStreak > state.streak -> "Best so far: ${ReadingText.days(state.progress.bestStreak)}"
                        else -> "Your best run yet"
                    },
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
                Spacer(Modifier.height(10.dp))
                Text("$readAll of $total ideas read", style = MaterialTheme.typography.titleSmall, color = AdColors.Text)
            }
        }
    }
}

@Composable
private fun TodayCard(state: ReadingUi, modifier: Modifier = Modifier, onStart: () -> Unit) {
    val cards = state.todayIds.mapNotNull { state.library.card(it) }
    val done = state.todayDone
    AdCard(modifier.testTag("reading_today"), onClick = onStart) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (cards.size == DailyPicker.PER_DAY) "Today's five" else "Today's ideas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("${Dates.formatDay(state.today)} · a few minutes", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Icon(Icons.Filled.AutoStories, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(8.dp))
        cards.forEach { card ->
            val isRead = card.id in state.progress.read
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (isRead) Icons.Filled.Check else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = if (isRead) "Read" else "Not read yet",
                    tint = if (isRead) AdColors.Good else AdColors.TextDim, modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(card.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.library.bookOf(card)?.title.orEmpty(), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    cards.isEmpty() -> "Nothing to read today"
                    done == 0 -> "Start reading"
                    done < cards.size -> "Continue · $done of ${cards.size} read"
                    else -> "All read today · read again"
                },
                style = MaterialTheme.typography.labelLarge, color = AdColors.Blue, modifier = Modifier.weight(1f),
            )
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun CategoryTile(category: ReadingCategory, books: Int, read: Int, cards: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AdCard(modifier.testTag("reading_category_${category.key}"), onClick = onClick) {
        Icon(categoryIcon(category.key), contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        // Two lines reserved for every name, so the tiles in a row are the same height.
        Text(category.name, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            "${ReadingText.books(books)} · $read of $cards read",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The first-run question about automatic updates. Nothing is fetched until the reader says yes. */
@Composable
private fun UpdatesQuestion(modifier: Modifier = Modifier, onYes: () -> Unit, onNo: () -> Unit) {
    AdCard(modifier.testTag("reading_updates_question")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudDownload, contentDescription = null, tint = AdColors.Blue)
            Spacer(Modifier.width(12.dp))
            Text("Get new books automatically?", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Once a week, on Wi-Fi, AD ONE can look for new book packs and add them. $UPDATES_PRIVACY",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onNo, modifier = Modifier.testTag("reading_updates_no")) { Text("Not now") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onYes, modifier = Modifier.testTag("reading_updates_yes")) { Text("Yes, weekly") }
        }
    }
}

/** What an update check sends, said wherever updates are offered. */
internal const val UPDATES_PRIVACY =
    "Only the list of packs and the packs themselves are downloaded, from the AD ONE library on GitHub. Nothing about you or your reading is sent. You can change this any time in Library and updates."

private const val MAX_NEW_SHOWN = 30

/** Route argument used where a reading session needs no argument (today's five, saved). */
internal const val NO_ARG = "-"
