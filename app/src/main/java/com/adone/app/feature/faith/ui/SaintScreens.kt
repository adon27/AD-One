package com.adone.app.feature.faith.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.faith.domain.Bi
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.SaintOnDay
import com.adone.app.feature.faith.domain.Saints

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

private enum class SaintTab(val label: String) { TODAY("Today"), CALENDAR("Calendar"), FAVOURITES("Favourites") }

@Composable
fun SaintsScreen(vm: FaithViewModel, onBack: () -> Unit, onSaint: (String, String) -> Unit) {
    val state by vm.state.collectState()
    val book = state.saints
    val lang = state.lang
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf(SaintTab.TODAY) }
    var month by rememberSaveable { mutableIntStateOf(Dates.date(state.today).monthValue) }
    ScreenScaffold(title = "Saints", onBack = onBack) { pad ->
        if (state.loading) { Box(Modifier.padding(pad)) { CenterMessage("Opening…") }; return@ScreenScaffold }
        if (book == null) { Column(Modifier.padding(pad).padding(16.dp)) { NotInstalled("The saints are", tag = "saints_missing") }; return@ScreenScaffold }
        val today = Dates.date(state.today)
        val list: List<SaintOnDay> = remember(book, query, tab, month, state.today, state.user.saintFavourites) {
            when {
                query.isNotBlank() -> Saints.search(book, query)
                tab == SaintTab.TODAY -> Saints.forDate(book, today).map { SaintOnDay(Saints.dayKey(today), it) }
                tab == SaintTab.CALENDAR -> Saints.month(book, month)
                else -> book.all.filter { it.saint.id in state.user.saintFavourites }.distinctBy { it.saint.id }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).testTag("faith_saints"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "lang") { LangChips(lang, vm::setLang, both = true, tag = "saints_lang") }
            item(key = "search") {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(60) }, singleLine = true, label = { Text("Search by name") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) }, modifier = Modifier.fillMaxWidth().testTag("saint_search"),
                )
            }
            if (query.isBlank()) item(key = "tabs") { ChipRow(SaintTab.entries, tab, { tab = it }) { it.label } }
            if (query.isBlank() && tab == SaintTab.CALENDAR) item(key = "month") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { month = if (month == 1) 12 else month - 1 }, modifier = Modifier.testTag("saints_month_prev")) { Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous month") }
                    Text(MONTHS[month - 1], style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).testTag("saints_month"))
                    IconButton(onClick = { month = if (month == 12) 1 else month + 1 }, modifier = Modifier.testTag("saints_month_next")) { Icon(Icons.Filled.ChevronRight, contentDescription = "Next month") }
                }
            }
            if (list.isEmpty()) item(key = "empty") {
                EmptyState(
                    if (tab == SaintTab.FAVOURITES) Icons.Filled.FavoriteBorder else Icons.Filled.Search,
                    when { query.isNotBlank() -> "No saint found"; tab == SaintTab.FAVOURITES -> "No favourite saints yet"; else -> "No saints listed" },
                    if (tab == SaintTab.FAVOURITES && query.isBlank()) "Open a saint and tap the heart." else "Try another name.",
                )
            }
            var lastDay = ""
            for (entry in list) {
                if (query.isBlank() && tab == SaintTab.CALENDAR && entry.day != lastDay) {
                    val d = entry.day
                    item(key = "h_$d") { SectionHeader(Saints.dayLabel(d)) }
                    lastDay = d
                }
                item(key = "s_${entry.day}_${entry.saint.id}") {
                    val s = entry.saint
                    val fav = s.id in state.user.saintFavourites
                    ListRow(
                        title = s.name.pick(lang),
                        subtitle = listOf(Saints.dayLabel(entry.day), s.title.pick(if (lang == Lang.BOTH) Lang.EN else lang)).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { onSaint(entry.day, s.id) },
                        trailing = { if (fav) Icon(Icons.Filled.Favorite, contentDescription = "Favourite", tint = AdColors.Bad) },
                        modifier = Modifier.testTag("saint_row_${s.id}"),
                    )
                }
            }
            if (book.note.isNotBlank()) item(key = "note") {
                Text(book.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 16.dp))
            }
        }
    }
}

@Composable
private fun BiBlock(text: Bi, lang: Lang, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, italic: Boolean = false) {
    val pick = if (lang == Lang.BOTH) Lang.EN else lang
    val shown = text.pick(pick)
    if (shown.isBlank()) return
    Column(modifier) {
        Text(shown, style = style, fontStyle = if (italic) FontStyle.Italic else null, lineHeight = lineHeight(style.fontSize, isMalayalam(shown)))
        if (text.missing(pick)) OtherLanguageNote(pick)
    }
}

@Composable
fun SaintScreen(vm: FaithViewModel, day: String, id: String, onBack: () -> Unit, onSaint: (String, String) -> Unit) {
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    FaithMessages(vm, state.message, snackbar)
    val book = state.saints
    val saint = book?.find(day, id)
    val lang = state.lang
    ScreenScaffold(
        title = saint?.name?.pick(if (lang == Lang.BOTH) Lang.EN else lang) ?: "Saint", onBack = onBack, snackbar = snackbar,
        actions = {
            if (saint != null) {
                val fav = saint.id in state.user.saintFavourites
                IconButton(onClick = { vm.toggleSaintFavourite(saint.id) }, modifier = Modifier.testTag("saint_fav")) {
                    Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = if (fav) "Remove from favourites" else "Add to favourites")
                }
                IconButton(onClick = {
                    if (!shareText(context, saint.name.pick(Lang.EN), Saints.shareText(saint, lang))) vm.say("No app on this phone can share text.")
                }, modifier = Modifier.testTag("saint_share")) { Icon(Icons.Filled.Share, contentDescription = "Share") }
            }
        },
    ) { pad ->
        when {
            state.loading -> Box(Modifier.padding(pad)) { CenterMessage("Opening…") }
            book == null || saint == null -> Column(Modifier.padding(pad).padding(16.dp)) { NotInstalled("This saint is", tag = "saint_missing") }
            else -> Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp).testTag("saint_detail")) {
                LangChips(lang, vm::setLang, both = true, tag = "saint_lang")
                Spacer(Modifier.height(12.dp))
                Text(Saints.dayLabel(day) + " · " + saint.calendarLabel, style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                val name = saint.name.pick(lang)
                Text(name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, lineHeight = lineHeight(MaterialTheme.typography.headlineSmall.fontSize, isMalayalam(name)))
                BiBlock(saint.title, lang, MaterialTheme.typography.titleSmall)
                if (saint.years.isNotBlank()) Text(saint.years, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                saint.words?.let { w ->
                    Spacer(Modifier.height(16.dp))
                    AdCard(Modifier.testTag("saint_words")) {
                        BiBlock(w.text, lang, MaterialTheme.typography.bodyLarge, italic = true)
                        if (w.source.isNotBlank()) Text("— ${w.source}", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
                BiBlock(saint.bio, lang, MaterialTheme.typography.bodyLarge)
                saint.patron?.let { p ->
                    Spacer(Modifier.height(12.dp))
                    Text("Patron of", style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                    BiBlock(p, lang, MaterialTheme.typography.bodyMedium)
                }
                val others = book.on(day).filter { it.id != saint.id }
                if (others.isNotEmpty()) {
                    SectionHeader("Also on ${Saints.dayLabel(day)}")
                    for (o in others) {
                        ListRow(title = o.name.pick(lang), subtitle = o.title.pick(if (lang == Lang.BOTH) Lang.EN else lang), onClick = { onSaint(day, o.id) }, modifier = Modifier.testTag("saint_row_${o.id}"))
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}
