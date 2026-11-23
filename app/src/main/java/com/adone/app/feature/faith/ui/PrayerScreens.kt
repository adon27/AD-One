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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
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
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.faith.domain.Bi
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.Passage
import com.adone.app.feature.faith.domain.Prayer
import com.adone.app.feature.faith.domain.RefParser
import com.adone.app.feature.faith.domain.RosaryLogic
import com.adone.app.feature.faith.domain.Translations

/** A text in the chosen prayer language, with a note when it had to fall back to the other one. */
@Composable
private fun PrayerText(text: Bi, lang: Lang, sizeStep: Int, modifier: Modifier = Modifier, tag: String? = null) {
    val shown = text.pick(lang)
    val size = readingSize(sizeStep)
    Column(modifier) {
        Text(
            shown, fontSize = size, lineHeight = lineHeight(size, isMalayalam(shown)), color = AdColors.Text,
            modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
        )
        if (text.missing(lang)) OtherLanguageNote(lang)
    }
}

// ───────────── Prayers ─────────────

@Composable
fun PrayersScreen(vm: FaithViewModel, onBack: () -> Unit, onPrayer: (String) -> Unit, onRosary: () -> Unit) {
    val state by vm.state.collectState()
    val book = state.prayers
    val lang = state.user.prayerLang
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("") } // "" = all, "*" = favourites
    ScreenScaffold(title = "Prayers", onBack = onBack) { pad ->
        if (state.loading) { Box(Modifier.padding(pad)) { CenterMessage("Opening…") }; return@ScreenScaffold }
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).testTag("faith_prayers"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "lang") { LangChips(lang, vm::setPrayerLang, tag = "prayer_lang") }
            item(key = "rosary") {
                OutlinedButton(onClick = onRosary, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("prayers_open_rosary")) { Text("Pray the Rosary") }
            }
            if (book == null) { item(key = "missing") { NotInstalled("Prayers are", tag = "prayers_missing") }; return@LazyColumn }
            item(key = "search") {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(60) }, singleLine = true, label = { Text("Search prayers") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) }, modifier = Modifier.fillMaxWidth().testTag("prayer_search"),
                )
            }
            val groups = listOf("" to "All", "*" to "Favourites") + book.groups.map { it.id to it.name.pick(lang) } +
                (if (book.ungrouped.isNotEmpty()) listOf("?" to "Other") else emptyList())
            if (query.isBlank()) item(key = "groups") {
                ChipRow(groups.map { it.first }, group, { group = it }) { id -> groups.firstOrNull { it.first == id }?.second ?: id }
            }
            val list: List<Prayer> = when {
                query.isNotBlank() -> book.search(query)
                group == "*" -> book.prayers.filter { it.id in state.user.favourites }
                group == "?" -> book.ungrouped
                group.isNotEmpty() -> book.inGroup(group)
                else -> book.prayers
            }
            if (list.isEmpty()) item(key = "empty") {
                EmptyState(
                    if (group == "*") Icons.Filled.FavoriteBorder else Icons.Filled.Search,
                    if (group == "*" && query.isBlank()) "No favourites yet" else "No prayers found",
                    if (group == "*" && query.isBlank()) "Tap the heart on a prayer to keep it here." else "Try another word.",
                )
            }
            items(list, key = { "p_${it.id}" }) { p ->
                val fav = p.id in state.user.favourites
                ListRow(
                    title = p.title.pick(lang),
                    subtitle = book.groups.firstOrNull { it.id == p.group }?.name?.pick(lang),
                    onClick = { onPrayer(p.id) },
                    trailing = {
                        IconButton(onClick = { vm.toggleFavourite(p.id) }, modifier = Modifier.testTag("prayer_fav_${p.id}")) {
                            Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = if (fav) "Remove from favourites" else "Add to favourites", tint = if (fav) AdColors.Bad else AdColors.TextDim)
                        }
                    },
                    modifier = Modifier.testTag("prayer_row_${p.id}"),
                )
            }
        }
    }
}

@Composable
fun PrayerScreen(vm: FaithViewModel, id: String, onBack: () -> Unit) {
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    FaithMessages(vm, state.message, snackbar)
    val prayer = state.prayers?.prayer(id)
    val lang = state.user.prayerLang
    ScreenScaffold(
        title = prayer?.title?.pick(lang) ?: "Prayer", onBack = onBack, snackbar = snackbar,
        actions = {
            if (prayer != null) {
                TextSizeButtons(state.user.textSize, vm::changeTextSize)
                val fav = prayer.id in state.user.favourites
                IconButton(onClick = { vm.toggleFavourite(prayer.id) }, modifier = Modifier.testTag("prayer_fav")) {
                    Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = if (fav) "Remove from favourites" else "Add to favourites")
                }
                IconButton(onClick = {
                    val title = prayer.title.pick(lang)
                    if (!shareText(context, title, "$title\n\n${prayer.text.pick(lang)}")) vm.say("No app on this phone can share text.")
                }, modifier = Modifier.testTag("prayer_share")) { Icon(Icons.Filled.Share, contentDescription = "Share") }
            }
        },
    ) { pad ->
        when {
            state.loading -> Box(Modifier.padding(pad)) { CenterMessage("Opening…") }
            prayer == null -> Column(Modifier.padding(pad).padding(16.dp)) { NotInstalled("This prayer is", tag = "prayer_missing") }
            else -> Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp).testTag("prayer_detail")) {
                LangChips(lang, vm::setPrayerLang, tag = "prayer_lang")
                Spacer(Modifier.height(12.dp))
                val title = prayer.title.pick(lang)
                Text(title, style = MaterialTheme.typography.headlineSmall, lineHeight = lineHeight(MaterialTheme.typography.headlineSmall.fontSize, isMalayalam(title)))
                Spacer(Modifier.height(12.dp))
                PrayerText(prayer.text, lang, state.user.textSize + 1, tag = "prayer_text")
                prayer.note?.let { note ->
                    Spacer(Modifier.height(16.dp))
                    val n = note.pick(lang)
                    Text(n, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, fontStyle = FontStyle.Italic, lineHeight = lineHeight(MaterialTheme.typography.bodySmall.fontSize, isMalayalam(n)))
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

// ───────────── Rosary ─────────────

@Composable
fun RosaryScreen(vm: FaithViewModel, onBack: () -> Unit) {
    val state by vm.state.collectState()
    val data = state.rosary
    val lang = state.user.prayerLang
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    val todaySet = data?.let { RosaryLogic.setForDay(it, Dates.date(state.today).dayOfWeek.value) }
    var setId by rememberSaveable { mutableStateOf("") }
    val set = data?.sets?.firstOrNull { it.id == setId } ?: todaySet
    val beads = remember(data, set) { if (data != null && set != null) RosaryLogic.beads(data, set) else emptyList() }
    var index by rememberSaveable(set?.id) { mutableIntStateOf(-1) }
    LaunchedEffect(set?.id, beads.size, state.loading) {
        if (index < 0 && set != null && beads.isNotEmpty() && !state.loading) {
            val saved = state.user.rosary
            // Resume only the same day's Rosary; a new day starts at the beginning.
            index = if (saved.day == state.today) RosaryLogic.resume(saved, set.id, beads.size) else 0
        }
    }

    ScreenScaffold(title = "Rosary", onBack = onBack) { pad ->
        when {
            state.loading -> Box(Modifier.padding(pad)) { CenterMessage("Opening…") }
            data == null || set == null -> Column(Modifier.padding(pad).padding(16.dp)) { NotInstalled("The Rosary is", tag = "rosary_missing") }
            beads.isEmpty() || index < 0 -> Box(Modifier.padding(pad)) { CenterMessage("Opening…") }
            else -> {
                val i = index.coerceIn(0, beads.lastIndex)
                val bead = beads[i]
                fun move(to: Int) {
                    val next = to.coerceIn(0, beads.lastIndex)
                    if (next == i) return
                    index = next
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    vm.setRosaryPlace(set.id, next)
                }
                Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp).testTag("faith_rosary")) {
                    LangChips(lang, vm::setPrayerLang, tag = "rosary_lang")
                    ChipRow(data.sets, set, { setId = it.id; index = 0 }) { it.name.pick(if (lang == Lang.ML) Lang.ML else Lang.EN) }
                    if (set.id == todaySet?.id) Text("Prayed on ${Dates.date(state.today).dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { (i + 1f) / beads.size }, modifier = Modifier.fillMaxWidth().height(6.dp), color = AdColors.Blue, trackColor = AdColors.Surface2)
                    Text(
                        (if (bead.decade > 0) "Decade ${bead.decade} of ${set.mysteries.size} · " else "") + "${i + 1} of ${beads.size}",
                        style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp).testTag("rosary_position"),
                    )
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                        if (bead.mystery) {
                            MysteryCard(vm, state, set.mysteries[bead.n - 1], bead.n, lang)
                        } else {
                            val label = bead.label.pick(lang)
                            Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, lineHeight = lineHeight(MaterialTheme.typography.titleLarge.fontSize, isMalayalam(label)))
                            if (bead.of > 1) Text("${bead.n} of ${bead.of}", style = MaterialTheme.typography.headlineMedium, color = AdColors.Blue, modifier = Modifier.testTag("rosary_count"))
                            Spacer(Modifier.height(10.dp))
                            val prayer = state.prayers?.prayer(bead.prayer)
                            if (prayer != null) PrayerText(prayer.text, lang, state.user.textSize, tag = "rosary_prayer_text")
                            else Text("The words of this prayer are not installed yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                            // During a decade, keep the mystery in view.
                            if (bead.decade > 0) {
                                Spacer(Modifier.height(12.dp))
                                Text(set.mysteries.getOrNull(bead.decade - 1)?.title?.pick(lang).orEmpty(), style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { move(i - 1) }, enabled = i > 0, modifier = Modifier.testTag("rosary_back")) { Text("Back") }
                        if (i < beads.lastIndex) {
                            Button(onClick = { move(i + 1) }, modifier = Modifier.weight(1f).height(56.dp).testTag("rosary_next")) { Text("Next", style = MaterialTheme.typography.titleMedium) }
                        } else {
                            Button(onClick = { index = 0; vm.setRosaryPlace(set.id, 0); onBack() }, modifier = Modifier.weight(1f).height(56.dp).testTag("rosary_next")) { Text("Amen") }
                        }
                    }
                    if (i > 0) TextButton(onClick = { move(0) }, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("rosary_restart")) { Text("Start again") }
                }
            }
        }
    }
}

@Composable
private fun MysteryCard(vm: FaithViewModel, state: FaithUi, mystery: com.adone.app.feature.faith.domain.Mystery, n: Int, lang: Lang) {
    val ordinal = listOf("First", "Second", "Third", "Fourth", "Fifth").getOrNull(n - 1) ?: "Mystery $n"
    Text("$ordinal mystery", style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
    val title = mystery.title.pick(lang)
    Text(title, style = MaterialTheme.typography.headlineSmall, lineHeight = lineHeight(MaterialTheme.typography.headlineSmall.fontSize, isMalayalam(title)), modifier = Modifier.testTag("rosary_mystery"))
    if (mystery.title.missing(lang)) OtherLanguageNote(lang)
    val fruit = mystery.fruit.pick(lang)
    if (fruit.isNotBlank()) Text("Fruit: $fruit", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp))
    if (mystery.ref.isNotBlank()) {
        Spacer(Modifier.height(12.dp))
        AdCard {
            Text(RefParser.display(mystery.ref) { state.bookName(it) }, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
            Spacer(Modifier.height(6.dp))
            if (!state.bibleInstalled) {
                Text("The Bible text is not installed yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            } else {
                val passage by produceState<Passage?>(null, mystery.ref, state.translation) { value = vm.passage(mystery.ref) }
                PassageBlock(passage, state.user.textSize, Translations.fullName(state.translation))
            }
        }
    }
}
