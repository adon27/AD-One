package com.adone.app.feature.reading.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.rememberReducedMotion
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.CardText
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.domain.ReadingCategories
import com.adone.app.feature.reading.domain.ReadingText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

/** A card counts as read once it has been in front of the reader this long. */
private const val READ_AFTER_MS = 2_000L

/** Above this many cards the progress strip becomes one bar; separate segments would be too thin to see. */
private const val MAX_SEGMENTS = 12

private class ReaderType(val title: TextUnit, val body: TextUnit, val small: TextUnit, val label: String)

private fun readerType(step: Int): ReaderType = when (step) {
    0 -> ReaderType(22.sp, 16.sp, 14.sp, "small")
    2 -> ReaderType(30.sp, 23.sp, 18.sp, "large")
    else -> ReaderType(26.sp, 19.sp, 16.sp, "medium")
}

/**
 * Full-screen reader: one idea per page, swiped or stepped through, with a completion page at the end.
 * [kind] and [arg] say which cards (see [ReaderSets]); [start] is the page to open on, or -1 for the first unread.
 */
@Composable
fun ReaderScreen(vm: ReadingViewModel, kind: String, arg: String, start: Int, onClose: () -> Unit) {
    val state by vm.state.collectState()
    val error = state.error
    // Surface, not a bare Box: it also sets the content colour that icons and text fall back to.
    Surface(Modifier.fillMaxSize(), color = AdColors.Black, contentColor = AdColors.Text) {
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
            when {
                state.loading -> CenterMessage("Opening…")
                error != null -> ReaderNotice(error, onClose)
                else -> ReaderContent(vm, state, kind, arg, start, onClose)
            }
        }
    }
}

@Composable
private fun ReaderNotice(text: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(text, color = AdColors.TextDim, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onClose) { Text("Go back") }
    }
}

@Composable
private fun ReaderContent(vm: ReadingViewModel, state: ReadingUi, kind: String, arg: String, start: Int, onClose: () -> Unit) {
    val library = state.library
    // Fixed when the session opens: marking a card read or un-saving one must not reshuffle the pages under the reader's thumb.
    val ids = rememberSaveable(kind, arg) { ArrayList(ReaderSets.resolve(library, state.progress, kind, arg)) }
    val cards = remember(ids, library) { ids.mapNotNull { library.card(it) } }
    if (cards.isEmpty()) {
        ReaderNotice(if (kind == ReaderSets.SAVED) "You have no saved ideas yet." else "There is nothing to read here.", onClose)
        return
    }
    val first = rememberSaveable(kind, arg) { ReaderSets.startIndex(cards.map { it.id }, state.progress.read, start) }
    // One page per card, plus the completion page.
    val pager = rememberPagerState(initialPage = first.coerceIn(0, cards.size), pageCount = { cards.size + 1 })
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    ReadingMessages(vm, state.message, snackbar)

    val settled = pager.settledPage
    LaunchedEffect(settled) {
        val card = cards.getOrNull(settled) ?: return@LaunchedEffect
        // Leaving the page before the time is up cancels this, so flicking past a card does not mark it read.
        delay(READ_AFTER_MS)
        vm.markRead(card.id, inBook = kind == ReaderSets.BOOK)
    }

    fun go(page: Int) {
        val target = page.coerceIn(0, cards.size)
        scope.launch { if (reduced) pager.scrollToPage(target) else pager.animateScrollToPage(target) }
    }

    val page = pager.currentPage
    val current = cards.getOrNull(page)
    val type = readerType(state.progress.textSize)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, modifier = Modifier.testTag("reading_close")) {
                    Icon(Icons.Filled.Close, contentDescription = "Close reader")
                }
                ReaderProgress(page, cards.size, Modifier.weight(1f).padding(horizontal = 4.dp))
                IconButton(onClick = { vm.cycleTextSize() }, modifier = Modifier.testTag("reading_text_size")) {
                    Icon(Icons.Filled.FormatSize, contentDescription = "Text size: ${type.label}. Tap to change.")
                }
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                beyondViewportPageCount = 1,
                key = { index -> cards.getOrNull(index)?.id ?: "done" },
            ) { index ->
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        // The page being left shrinks and fades a little, so the incoming idea takes the eye.
                        if (!reduced) {
                            val distance = ((pager.currentPage - index) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                            val scale = 1f - 0.08f * distance
                            scaleX = scale; scaleY = scale
                            alpha = 1f - 0.55f * distance
                        }
                    },
                ) {
                    val card = cards.getOrNull(index)
                    if (card != null) {
                        CardPage(card, library.bookOf(card), type, onPrev = { go(pager.currentPage - 1) }, onNext = { go(pager.currentPage + 1) })
                    } else {
                        DonePage(
                            state, kind, library.book(arg), cards.size, active = settled == cards.size, reduced = reduced,
                            onClose = onClose, onAgain = { go(0) },
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { go(pager.currentPage - 1) }, enabled = page > 0, modifier = Modifier.testTag("reading_prev")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Previous idea")
                }
                Spacer(Modifier.weight(1f))
                val saved = current != null && state.isSaved(current.id)
                IconButton(onClick = { current?.let { vm.toggleSaved(it.id) } }, enabled = current != null, modifier = Modifier.testTag("reading_card_save")) {
                    // Outline against filled heart, as well as the colour, shows the state.
                    Icon(
                        if (saved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (saved) "Saved to notes. Tap to remove." else "Save this idea to your notes",
                        tint = if (saved) AdColors.Blue else LocalContentColor.current,
                    )
                }
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = { current?.let { if (!shareCard(context, it, library.bookOf(it))) vm.say("No app on this phone can share text.") } },
                    enabled = current != null, modifier = Modifier.testTag("reading_card_share"),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = "Share this idea as text")
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { go(pager.currentPage + 1) }, enabled = current != null, modifier = Modifier.testTag("reading_next")) {
                    Text(if (page >= cards.lastIndex) "Finish" else "Next")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp))
    }
}

/** Where the reader is in the set: thin segments (or one bar for long sets) and the same thing in words. */
@Composable
private fun ReaderProgress(position: Int, total: Int, modifier: Modifier = Modifier) {
    val finished = position >= total
    val label = if (finished) "Finished" else "Idea ${position + 1} of $total"
    // The words under the strip are what a screen reader gets; the strip itself is decoration.
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        if (total <= MAX_SEGMENTS) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(total) { i ->
                    val color by animateColorAsState(if (finished || i <= position) AdColors.Blue else AdColors.Surface2, label = "segment")
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
                }
            }
        } else {
            LinearProgressIndicator(
                progress = { if (finished) 1f else (position + 1) / total.toFloat() },
                modifier = Modifier.fillMaxWidth().height(4.dp), color = AdColors.Blue, trackColor = AdColors.Surface2,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
    }
}

/** A column that scrolls when its content is taller than the space, and is centred in the space when shorter. */
@Composable
private fun CenteredScroll(modifier: Modifier = Modifier, inner: Modifier = Modifier, alignment: Alignment.Horizontal = Alignment.Start, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier) {
        val available = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = available).then(inner),
            verticalArrangement = Arrangement.Center, horizontalAlignment = alignment,
        ) { content() }
    }
}

@Composable
private fun CardPage(card: IdeaCard, book: Book?, type: ReaderType, onPrev: () -> Unit, onNext: () -> Unit) {
    val prev by rememberUpdatedState(onPrev)
    val next by rememberUpdatedState(onNext)
    val shape = RoundedCornerShape(28.dp)
    CenteredScroll(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(shape).background(AdColors.Surface1).border(1.dp, AdColors.Hairline, shape)
            // Tapping the left or right edge turns the page; the middle is left alone for scrolling and selection by touch.
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    when {
                        tap.x < size.width * 0.28f -> prev()
                        tap.x > size.width * 0.72f -> next()
                    }
                }
            },
        // One block for a screen reader: category, title, text, action and source are read together.
        inner = Modifier.padding(horizontal = 24.dp, vertical = 28.dp).semantics(mergeDescendants = true) {},
    ) {
        Text(ReadingCategories.name(book?.category.orEmpty()), style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
        Spacer(Modifier.height(12.dp))
        Text(
            card.title, fontSize = type.title, lineHeight = type.title * 1.25f, fontWeight = FontWeight.SemiBold, color = AdColors.Text,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(18.dp))
        Text(card.body, fontSize = type.body, lineHeight = type.body * 1.55f, color = AdColors.Text)
        if (card.tryThis.isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AdColors.Surface2).padding(16.dp)) {
                Text("Try this", style = MaterialTheme.typography.labelLarge, color = AdColors.Blue)
                Spacer(Modifier.height(4.dp))
                Text(card.tryThis, fontSize = type.small, lineHeight = type.small * 1.5f, color = AdColors.Text)
            }
        }
        if (book != null) {
            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = AdColors.Hairline)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoStories, contentDescription = null, tint = AdColors.BlueSoft, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(CardText.attribution(book), fontSize = type.small, lineHeight = type.small * 1.4f, color = AdColors.TextDim)
            }
        }
    }
}

/** The last page of every set. [active] turns true when the page has settled, which starts the ring. */
@Composable
private fun DonePage(state: ReadingUi, kind: String, book: Book?, count: Int, active: Boolean, reduced: Boolean, onClose: () -> Unit, onAgain: () -> Unit) {
    val pop by animateFloatAsState(
        if (active) 1f else 0.6f,
        if (reduced) tween(0) else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "pop",
    )
    CenteredScroll(Modifier.fillMaxSize(), inner = Modifier.padding(32.dp), alignment = Alignment.CenterHorizontally) {
        ProgressRings(arcs = listOf(RingArc(if (active) 1f else 0f, AdColors.Blue)), diameter = 148.dp, stroke = 12.dp) {
            Icon(
                Icons.Filled.Check, contentDescription = null, tint = AdColors.Good,
                modifier = Modifier.size(64.dp).graphicsLayer { scaleX = pop; scaleY = pop; alpha = pop },
            )
        }
        Spacer(Modifier.height(28.dp))
        Text(
            when (kind) {
                ReaderSets.TODAY -> "That is today's reading"
                ReaderSets.BOOK -> "You have read this set"
                else -> "End of your saved ideas"
            },
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            ReadingText.completion(state.readToday, state.streak),
            style = MaterialTheme.typography.titleMedium, color = AdColors.Blue, textAlign = TextAlign.Center,
            modifier = Modifier.testTag("reading_done_summary"),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            when {
                kind == ReaderSets.BOOK && book != null ->
                    "These ${ReadingText.ideas(count)} are an introduction to ${book.title}. ${book.author} goes much further in the book itself, and it is worth reading in full."
                kind == ReaderSets.TODAY -> "New ideas will be waiting tomorrow. Come back for a few minutes and keep the streak going."
                else -> "Everything you save is also in your Knowledge notes, tagged \"${CardText.NOTE_TAG}\"."
            },
            style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onClose, modifier = Modifier.testTag("reading_done")) { Text("Done") }
        TextButton(onClick = onAgain) { Text("Read again") }
    }
}
