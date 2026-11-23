package com.adone.app.feature.faith.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.faith.data.FaithContent
import com.adone.app.feature.faith.domain.BibleBook
import com.adone.app.feature.faith.domain.Chapters
import com.adone.app.feature.faith.domain.FaithMarks
import com.adone.app.feature.faith.domain.FaithState
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.Mark
import com.adone.app.feature.faith.domain.Passages
import com.adone.app.feature.faith.domain.Plans
import com.adone.app.feature.faith.domain.Psalms
import com.adone.app.feature.faith.domain.Translations
import com.adone.app.feature.faith.domain.VerseLine

/** The title of a chapter in the reader: "Genesis 1", "Psalm 22 (23)". */
internal fun chapterTitle(state: FaithUi, code: String, chapter: Int): String =
    if (code == Psalms.CODE) Psalms.readerTitle(if (state.lang == Lang.EN) "Psalm" else state.bookName(code), chapter) else "${state.bookName(code)} $chapter"

/** For copying: always English, with the Psalm in both numberings. */
private fun shareReference(state: FaithUi, code: String, chapter: Int, verses: IntRange): String {
    val v = if (verses.first == verses.last) "${verses.first}" else "${verses.first}-${verses.last}"
    return if (code == Psalms.CODE) Psalms.readerTitle("Psalm", chapter) + ":$v" else "${state.bookNameEn(code)} $chapter:$v"
}

@Composable
private fun TranslationChips(state: FaithUi, onSelect: (String) -> Unit) {
    if (state.indexes.size < 2) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (key in state.indexes.keys) {
            FilterChip(
                selected = key == state.translation, onClick = { onSelect(key) },
                label = { Text(Translations.shortName(key)) }, colors = selectedChipColors(),
                modifier = Modifier.testTag("bible_translation_$key"),
            )
        }
    }
}

/** The Malayalam Bible cannot be bundled; this says so plainly and opens it online. */
@Composable
internal fun PocBibleCard(vm: FaithViewModel) {
    val context = LocalContext.current
    AdCard(Modifier.testTag("bible_poc")) {
        Text("മലയാളം ബൈബിൾ (POC)", style = MaterialTheme.typography.titleSmall, lineHeight = lineHeight(MaterialTheme.typography.titleSmall.fontSize, true))
        Spacer(Modifier.height(4.dp))
        Text(
            "The Malayalam Catholic Bible (POC) cannot be included in the app because of copyright. You can read it online; book names here are shown in Malayalam.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        TextButton(onClick = { if (!openUrl(context, FaithContent.POC_BIBLE_URL)) vm.say("No app on this phone can open a web page.") }, modifier = Modifier.testTag("bible_poc_open")) {
            Text("Open the POC Bible online")
        }
    }
}

// ───────────── Books ─────────────

@Composable
fun BibleHomeScreen(
    vm: FaithViewModel, onBack: () -> Unit, onBook: (String) -> Unit, onRead: (String, Int, Int) -> Unit,
    onSearch: () -> Unit, onMarks: () -> Unit, onPlans: () -> Unit,
) {
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    FaithMessages(vm, state.message, snackbar)
    ScreenScaffold(
        title = "Bible", onBack = onBack, snackbar = snackbar,
        actions = {
            IconButton(onClick = onSearch, modifier = Modifier.testTag("bible_search")) { Icon(Icons.Filled.Search, contentDescription = "Search the Bible") }
            IconButton(onClick = onMarks, modifier = Modifier.testTag("bible_marks")) { Icon(Icons.Filled.Bookmark, contentDescription = "Bookmarks and notes") }
        },
    ) { pad ->
        if (state.loading) { Box(Modifier.padding(pad)) { CenterMessage("Opening…") }; return@ScreenScaffold }
        val index = state.index
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).testTag("bible_books"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "lang") { LangChips(state.lang, vm::setLang, both = true, tag = "bible_lang") }
            if (state.lang != Lang.EN) item(key = "poc") { PocBibleCard(vm) }
            if (index == null) {
                item(key = "missing") { NotInstalled("The Bible text is", tag = "bible_missing") }
                return@LazyColumn
            }
            item(key = "translation") {
                Column {
                    TranslationChips(state, vm::setTranslation)
                    Text(index.name.ifBlank { Translations.fullName(state.translation) }, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                    if (index.note.isNotBlank()) Text(index.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            val last = state.user.lastBook
            if (last.isNotEmpty() && state.user.lastChapter > 0 && index.book(last) != null) item(key = "continue") {
                AdCard(Modifier.testTag("bible_continue"), onClick = { onRead(last, state.user.lastChapter, 0) }) {
                    Text("Continue reading", style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                    Text(chapterTitle(state, last, state.user.lastChapter), style = MaterialTheme.typography.titleMedium)
                }
            }
            item(key = "plans") {
                OutlinedButton(onClick = onPlans, modifier = Modifier.fillMaxWidth().testTag("bible_plans")) { Text("Reading plans") }
            }
            item(key = "ot") { SectionHeader("Old Testament") }
            items(index.oldTestament, key = { "b_${it.code}" }) { BookRow(it, state.lang) { onBook(it.code) } }
            item(key = "nt") { SectionHeader("New Testament") }
            items(index.newTestament, key = { "b_${it.code}" }) { BookRow(it, state.lang) { onBook(it.code) } }
        }
    }
}

@Composable
private fun BookRow(book: BibleBook, lang: Lang, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp).testTag("bible_book_${book.code}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val main = if (lang == Lang.ML) book.nameMl.ifBlank { book.name } else book.name
            Text(main, style = MaterialTheme.typography.bodyLarge, lineHeight = lineHeight(MaterialTheme.typography.bodyLarge.fontSize, isMalayalam(main)))
            val other = if (lang == Lang.ML) book.name else book.nameMl
            if (other.isNotBlank() && other != main) Text(other, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        Text("${book.chapters}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
    }
}

@Composable
fun BibleChaptersScreen(vm: FaithViewModel, code: String, onBack: () -> Unit, onChapter: (Int) -> Unit) {
    val state by vm.state.collectState()
    val book = state.index?.book(code)
    ScreenScaffold(title = book?.title(state.lang) ?: "Bible", onBack = onBack) { pad ->
        when {
            state.loading -> Box(Modifier.padding(pad)) { CenterMessage("Opening…") }
            book == null -> Box(Modifier.padding(pad).padding(16.dp)) { NotInstalled("This book is", tag = "bible_book_missing") }
            else -> LazyVerticalGrid(
                GridCells.Adaptive(64.dp), Modifier.fillMaxSize().padding(pad).testTag("bible_chapters"),
                contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items((1..book.chapters).toList(), key = { it }) { n ->
                    Surface(
                        onClick = { onChapter(n) }, shape = RoundedCornerShape(12.dp), color = AdColors.Surface1,
                        border = androidx.compose.foundation.BorderStroke(1.dp, AdColors.Hairline),
                        modifier = Modifier.height(56.dp).testTag("bible_chapter_$n"),
                    ) {
                        Box(contentAlignment = Alignment.Center) { Text("$n", style = MaterialTheme.typography.titleMedium) }
                    }
                }
            }
        }
    }
}

// ───────────── Reader ─────────────

@Composable
fun BibleReaderScreen(vm: FaithViewModel, startCode: String, startChapter: Int, startVerse: Int, onBack: () -> Unit) {
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    FaithMessages(vm, state.message, snackbar)

    var code by rememberSaveable { mutableStateOf(startCode) }
    var chapterArg by rememberSaveable { mutableIntStateOf(startChapter.coerceAtLeast(1)) }
    var focus by rememberSaveable { mutableIntStateOf(startVerse) }
    val index = state.index
    val book = index?.book(code)
    // Esther has 16 chapters in one translation and 15 in the other: stay inside the book.
    val chapter = if (book != null) chapterArg.coerceIn(1, book.chapters) else chapterArg
    val translation = state.translation

    val loaded by produceState<Chapters?>(null, code, translation, state.loading) {
        value = null
        if (!state.loading) value = vm.chapters(code, translation) ?: emptyList()
    }
    LaunchedEffect(code, chapter, book != null) { if (book != null) vm.opened(code, chapter) }

    var selected by remember(code, chapter) { mutableStateOf(sortedSetOf<Int>()) }
    var highlightOpen by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val verses: List<String> = loaded?.getOrNull(chapter - 1).orEmpty()

    LaunchedEffect(code, chapter, verses.size, focus) {
        if (verses.isNotEmpty()) list.scrollToItem(if (focus in 1..verses.size) focus else 0)
    }

    fun go(by: Int) {
        val next = index?.step(code, chapter, by) ?: return
        code = next.code; chapterArg = next.chapter; focus = 0
    }

    val range: IntRange? = if (selected.isEmpty()) null else selected.first()..selected.last()

    ScreenScaffold(
        title = if (book == null) "Bible" else chapterTitle(state, code, chapter), onBack = onBack, snackbar = snackbar,
        actions = {
            TextSizeButtons(state.user.textSize, vm::changeTextSize)
            IconButton(onClick = { go(-1) }, enabled = index?.step(code, chapter, -1) != null, modifier = Modifier.testTag("bible_prev")) { Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous chapter") }
            IconButton(onClick = { go(1) }, enabled = index?.step(code, chapter, 1) != null, modifier = Modifier.testTag("bible_next")) { Icon(Icons.Filled.ChevronRight, contentDescription = "Next chapter") }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                state.loading || (book != null && loaded == null) -> Box(Modifier.weight(1f)) { CenterMessage("Opening…") }
                book == null || loaded.isNullOrEmpty() -> Column(Modifier.weight(1f).padding(16.dp)) { NotInstalled("This part of the Bible is", tag = "bible_reader_missing") }
                else -> {
                    val size = readingSize(state.user.textSize)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("bible_reader"), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                        item(key = "head") {
                            Column(Modifier.padding(bottom = 8.dp)) {
                                TranslationChips(state, vm::setTranslation)
                                if (code == Psalms.CODE) {
                                    Text(
                                        "Psalms are numbered as in the Latin Vulgate; the number in brackets is the one used in the readings and most modern Bibles.",
                                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                                    )
                                }
                                if (verses.isEmpty()) Text("This chapter is not in this translation.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                            }
                        }
                        itemsIndexed(verses, key = { i, _ -> "v_$i" }) { i, text ->
                            val n = i + 1
                            VerseRow(n, text, state.user.mark(code, chapter, n), n in selected, size) {
                                selected = sortedSetOf<Int>().apply { addAll(selected); if (n in this) remove(n) else add(n) }
                            }
                        }
                        item(key = "foot") {
                            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                val prev = index?.step(code, chapter, -1)
                                val next = index?.step(code, chapter, 1)
                                TextButton(onClick = { go(-1) }, enabled = prev != null, modifier = Modifier.testTag("bible_prev_bottom")) { Text(prev?.let { "‹ " + chapterTitle(state, it.code, it.chapter) } ?: "") }
                                TextButton(onClick = { go(1) }, enabled = next != null, modifier = Modifier.testTag("bible_next_bottom")) { Text(next?.let { chapterTitle(state, it.code, it.chapter) + " ›" } ?: "") }
                            }
                        }
                    }
                    if (range != null) {
                        val lines = range.mapNotNull { v -> verses.getOrNull(v - 1)?.takeIf { it.isNotBlank() }?.let { VerseLine(code, chapter, v, it) } }
                        val reference = shareReference(state, code, chapter, range)
                        val share = Passages.shareText(lines, reference, Translations.shortName(translation))
                        val allBookmarked = range.all { state.user.mark(code, chapter, it)?.bookmark == true }
                        SelectionBar(
                            label = reference,
                            bookmarked = allBookmarked,
                            onCopy = { if (copyText(context, reference, share)) selected = sortedSetOf() else vm.say("Copying is not available.") },
                            onShare = { if (!shareText(context, reference, share)) vm.say("No app on this phone can share text.") },
                            onBookmark = { vm.changeMarks(code, chapter, range) { it.copy(bookmark = !allBookmarked) } },
                            onHighlight = { highlightOpen = true },
                            onNote = { noteOpen = true },
                            onClear = { selected = sortedSetOf() },
                        )
                    }
                }
            }
        }
    }

    if (highlightOpen && range != null) {
        AlertDialog(
            onDismissRequest = { highlightOpen = false }, modifier = Modifier.tagsAsIds(), containerColor = AdColors.Surface2,
            title = { Text("Highlight") },
            text = {
                Column {
                    for (c in 0..FaithState.COLORS) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                vm.changeMarks(code, chapter, range) { it.copy(color = c) }
                                highlightOpen = false
                            }.padding(vertical = 10.dp).testTag("bible_highlight_$c"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(24.dp).background(if (c == 0) AdColors.Surface1 else highlightColor(c), RoundedCornerShape(6.dp)))
                            Spacer(Modifier.width(12.dp))
                            Text(HIGHLIGHT_NAMES[c])
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { highlightOpen = false }) { Text("Close") } },
        )
    }
    if (noteOpen && range != null) {
        var note by remember { mutableStateOf(state.user.mark(code, chapter, range.first)?.note.orEmpty()) }
        FormDialog(
            title = "Note on ${shareReference(state, code, chapter, range)}",
            onDismiss = { noteOpen = false },
            onSave = {
                val text = note.trim().take(FaithState.MAX_NOTE)
                // The note sits on the first verse of the selection; the others keep theirs.
                vm.changeMarks(code, chapter, range.first..range.first) { it.copy(note = text) }
                noteOpen = false
            },
        ) {
            TextInput(note, { note = it }, "Note", singleLine = false, minLines = 3, maxLength = FaithState.MAX_NOTE)
        }
    }
}

@Composable
private fun VerseRow(n: Int, text: String, mark: Mark?, selected: Boolean, size: androidx.compose.ui.unit.TextUnit, onClick: () -> Unit) {
    val bg = when {
        selected -> AdColors.Surface2
        mark != null && mark.color != 0 -> highlightColor(mark.color)
        else -> androidx.compose.ui.graphics.Color.Transparent
    }
    Column(
        Modifier.fillMaxWidth().background(bg, RoundedCornerShape(6.dp)).clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp).testTag("bible_verse_$n"),
    ) {
        if (text.isBlank()) {
            Text("$n  This verse is not in this translation.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        } else {
            val body = buildAnnotatedString {
                withStyle(SpanStyle(color = AdColors.BlueSoft, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)) { append("$n ") }
                append(text)
            }
            Row(verticalAlignment = Alignment.Top) {
                Text(body, fontSize = size, lineHeight = lineHeight(size, false), color = AdColors.Text, modifier = Modifier.weight(1f))
                if (mark?.bookmark == true) Icon(Icons.Filled.Bookmark, contentDescription = "Bookmarked", tint = AdColors.Blue, modifier = Modifier.size(18.dp))
            }
        }
        if (mark != null && mark.note.isNotBlank()) {
            Text(mark.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 2.dp, start = 12.dp))
        }
    }
}

@Composable
private fun SelectionBar(
    label: String, bookmarked: Boolean, onCopy: () -> Unit, onShare: () -> Unit, onBookmark: () -> Unit,
    onHighlight: () -> Unit, onNote: () -> Unit, onClear: () -> Unit,
) {
    Surface(color = AdColors.Surface2, modifier = Modifier.fillMaxWidth().testTag("bible_selection")) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = onCopy, modifier = Modifier.testTag("bible_copy")) { Icon(Icons.Filled.ContentCopy, contentDescription = "Copy") }
                IconButton(onClick = onShare, modifier = Modifier.testTag("bible_share")) { Icon(Icons.Filled.Share, contentDescription = "Share") }
                IconButton(onClick = onBookmark, modifier = Modifier.testTag("bible_bookmark")) {
                    Icon(if (bookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, contentDescription = if (bookmarked) "Remove bookmark" else "Bookmark")
                }
                IconButton(onClick = onHighlight, modifier = Modifier.testTag("bible_highlight")) { Icon(Icons.Filled.FormatColorFill, contentDescription = "Highlight") }
                IconButton(onClick = onNote, modifier = Modifier.testTag("bible_note")) { Icon(Icons.Filled.Edit, contentDescription = "Note") }
                IconButton(onClick = onClear, modifier = Modifier.testTag("bible_clear")) { Icon(Icons.Filled.Close, contentDescription = "Clear selection") }
            }
        }
    }
}

// ───────────── Search ─────────────

@Composable
fun BibleSearchScreen(vm: FaithViewModel, onBack: () -> Unit, onRead: (String, Int, Int) -> Unit) {
    val state by vm.state.collectState()
    val search by vm.search.collectState()
    ScreenScaffold(title = "Search the Bible", onBack = onBack) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).testTag("bible_search_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "field") {
                OutlinedTextField(
                    value = search.query, onValueChange = { vm.setSearch(it) }, singleLine = true,
                    label = { Text("Words to find") }, modifier = Modifier.fillMaxWidth().testTag("bible_search_field"),
                )
            }
            item(key = "scope") { ChipRow(SearchScope.entries, search.scope, { vm.setSearch(search.query, it) }) { it.label } }
            if (state.index == null) { item(key = "missing") { NotInstalled("The Bible text is") }; return@LazyColumn }
            val result = search.result
            when {
                search.running -> item(key = "running") { Text("Searching ${Translations.shortName(state.translation)}…", color = AdColors.TextDim) }
                result == null -> item(key = "hint") { Text("Type at least two letters. Every word must be in the verse.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
                result.hits.isEmpty() -> item(key = "none") { EmptyState(Icons.Filled.Search, "Nothing found", "Try fewer or different words.") }
                else -> {
                    item(key = "count") {
                        Text(
                            if (result.truncated) "The first ${result.hits.size} verses. Add a word to narrow the search." else "${result.hits.size} verses",
                            style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim,
                        )
                    }
                    items(result.hits, key = { "${it.code}.${it.chapter}.${it.verse}" }) { hit ->
                        AdCard(onClick = { onRead(hit.code, hit.chapter, hit.verse) }) {
                            Text(chapterTitle(state, hit.code, hit.chapter) + ":${hit.verse}", style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                            Text(hit.text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (result != null && result.missing > 0) item(key = "missing_books") {
                Text("${result.missing} books could not be read and were not searched.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
    }
}

// ───────────── Bookmarks, highlights and notes ─────────────

@Composable
fun BibleMarksScreen(vm: FaithViewModel, onBack: () -> Unit, onRead: (String, Int, Int) -> Unit) {
    val state by vm.state.collectState()
    val marks = remember(state.user.marks) { FaithMarks.list(state.user) }
    ScreenScaffold(title = "Bookmarks and notes", onBack = onBack) { pad ->
        if (marks.isEmpty()) {
            Box(Modifier.padding(pad)) { EmptyState(Icons.Filled.BookmarkBorder, "Nothing marked yet", "Tap verses in the Bible to bookmark, highlight or add a note.") }
            return@ScreenScaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(pad).testTag("bible_marks_list"), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            items(marks, key = { "${it.code}.${it.chapter}.${it.verse}" }) { m ->
                val kinds = listOfNotNull("Bookmark".takeIf { m.mark.bookmark }, HIGHLIGHT_NAMES.getOrNull(m.mark.color)?.takeIf { m.mark.color != 0 }?.let { "$it highlight" })
                ListRow(
                    title = chapterTitle(state, m.code, m.chapter) + ":${m.verse}",
                    subtitle = m.mark.note.ifBlank { kinds.joinToString(" · ") },
                    leading = { Box(Modifier.size(14.dp).background(if (m.mark.color != 0) highlightColor(m.mark.color) else AdColors.Surface2, RoundedCornerShape(4.dp))) },
                    onClick = { onRead(m.code, m.chapter, m.verse) },
                    onDelete = { vm.removeMark(m.code, m.chapter, m.verse) },
                    modifier = Modifier.testTag("bible_mark_${m.code}_${m.chapter}_${m.verse}"),
                )
            }
        }
    }
}

// ───────────── Reading plans ─────────────

@Composable
fun FaithPlansScreen(vm: FaithViewModel, onBack: () -> Unit, onRead: (String, Int, Int) -> Unit) {
    val state by vm.state.collectState()
    var planId by rememberSaveable { mutableStateOf(Plans.YEAR) }
    var confirmRestart by remember { mutableStateOf(false) }
    val plan = Plans.plan(planId) ?: Plans.all.first()
    ScreenScaffold(title = "Reading plans", onBack = onBack) { pad ->
        val index = state.index
        if (state.loading) { Box(Modifier.padding(pad)) { CenterMessage("Opening…") }; return@ScreenScaffold }
        if (index == null) { Column(Modifier.padding(pad).padding(16.dp)) { NotInstalled("The Bible text is") }; return@ScreenScaffold }
        val days = remember(index, plan.id) { Plans.days(index, plan) }
        val progress = state.user.plan(plan.id)
        val done = progress.doneOn.keys.count { it < days.size }
        val streak = Plans.streak(progress.doneOn.values, state.today)
        val next = Plans.next(progress, days.size)
        val list = rememberLazyListState()
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).testTag("faith_plans"), state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "choose") { ChipRow(Plans.all, plan, { planId = it.id }) { it.title } }
            item(key = "about") { Text(plan.about, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
            item(key = "stats") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Done", "$done / ${days.size}", Modifier.weight(1f))
                    StatTile("Streak", if (streak == 1) "1 day" else "$streak days", Modifier.weight(1f))
                }
            }
            item(key = "next") {
                if (next == null) {
                    AdCard { Text("Plan finished. Thanks be to God!", style = MaterialTheme.typography.titleSmall) }
                } else {
                    val first = days[next].first()
                    AdCard(Modifier.testTag("plan_next"), onClick = { onRead(first.code, first.chapter, 0) }) {
                        Text("Next: day ${next + 1}", style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                        Text(Plans.label(days[next]) { state.bookName(it) }, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            itemsIndexed(days, key = { i, _ -> "d_$i" }) { i, chapters ->
                Row(Modifier.fillMaxWidth().testTag("plan_day_$i"), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = i in progress.doneOn, onCheckedChange = { vm.togglePlanDay(plan.id, i) }, modifier = Modifier.testTag("plan_tick_$i"))
                    Column(Modifier.weight(1f).clickable { onRead(chapters.first().code, chapters.first().chapter, 0) }.padding(vertical = 6.dp)) {
                        Text("Day ${i + 1}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                        Text(Plans.label(chapters) { state.bookName(it) }, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (progress.doneOn.isNotEmpty()) item(key = "restart") {
                TextButton(onClick = { confirmRestart = true }, modifier = Modifier.testTag("plan_restart")) { Text("Start this plan again", color = AdColors.Bad) }
            }
        }
    }
    if (confirmRestart) {
        ConfirmDialog(
            title = "Start again?", text = "The ticks of \"${plan.title}\" are cleared. Bookmarks and notes stay.", confirmLabel = "Start again",
            onConfirm = { vm.restartPlan(plan.id); confirmRestart = false }, onDismiss = { confirmRestart = false },
        )
    }
}
