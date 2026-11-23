package com.adone.app.feature.faith.ui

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.Dates
import com.adone.app.feature.faith.data.FaithContent
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.LectDay
import com.adone.app.feature.faith.domain.LectReading
import com.adone.app.feature.faith.domain.Lectionaries
import com.adone.app.feature.faith.domain.OnlineBible
import com.adone.app.feature.faith.domain.Passage
import com.adone.app.feature.faith.domain.Psalms
import com.adone.app.feature.faith.domain.RefParser
import com.adone.app.feature.faith.domain.RosaryLogic
import com.adone.app.feature.faith.domain.Saint
import com.adone.app.feature.faith.domain.Saints
import com.adone.app.feature.faith.domain.Translations
import com.adone.app.feature.faith.domain.VerseOfDay
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LONG_DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)

/** How far the day on the home screen can be moved from today, either way. */
private const val MAX_DAY_OFFSET = 400

/** "Today": the liturgical day, its readings, a verse, the day's Rosary, and the ways into the rest of Faith. */
@Composable
fun FaithHomeScreen(
    vm: FaithViewModel,
    onBack: () -> Unit,
    onBible: () -> Unit,
    onPrayers: () -> Unit,
    onRosary: () -> Unit,
    onPlans: () -> Unit,
    onSaints: () -> Unit,
    onSaint: (day: String, id: String) -> Unit,
    onSettings: () -> Unit,
    onRead: (code: String, chapter: Int, verse: Int) -> Unit,
) {
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    FaithMessages(vm, state.message, snackbar)
    LaunchedEffect(Unit) { vm.refreshDay() }

    var offset by rememberSaveable { mutableIntStateOf(0) }
    val shown = state.today + offset
    val lang = state.lang

    ScreenScaffold(
        title = "Faith", onBack = onBack, snackbar = snackbar,
        actions = {
            IconButton(onClick = onSettings, modifier = Modifier.testTag("faith_settings")) { Icon(Icons.Filled.Settings, contentDescription = "Faith settings") }
        },
    ) { pad ->
        if (state.loading) { Column(Modifier.padding(pad)) { CenterMessage("Opening…") }; return@ScreenScaffold }
        val lectionary = state.lectionary
        val day: LectDay? = lectionary?.day(Lectionaries.iso(shown))
        var open by rememberSaveable(shown) { mutableIntStateOf(-1) }

        LazyColumn(
            Modifier.fillMaxSize().padding(pad).testTag("faith_home"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "day") {
                AdCard(Modifier.enterStagger(0).testTag("faith_day")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (offset > -MAX_DAY_OFFSET) offset-- }, modifier = Modifier.testTag("faith_day_prev")) {
                            Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous day")
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (offset == 0) "Today" else Dates.relative(shown, state.today), style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                            Text(Dates.date(shown).format(LONG_DATE), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("faith_date"))
                        }
                        IconButton(onClick = { if (offset < MAX_DAY_OFFSET) offset++ }, modifier = Modifier.testTag("faith_day_next")) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Next day")
                        }
                    }
                    if (offset != 0) TextButton(onClick = { offset = 0 }, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("faith_day_today")) { Text("Back to today") }
                    if (day != null) {
                        Spacer(Modifier.height(8.dp))
                        val season = day.season.pick(lang)
                        if (season.isNotBlank()) Text(season, style = MaterialTheme.typography.labelLarge, color = AdColors.Blue, modifier = Modifier.testTag("faith_season"))
                        val title = day.title.pick(lang)
                        if (title.isNotBlank()) {
                            Text(
                                title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                                lineHeight = lineHeight(MaterialTheme.typography.titleLarge.fontSize, isMalayalam(title)),
                                modifier = Modifier.testTag("faith_day_title").semantics { heading() },
                            )
                        }
                        day.feast?.pick(lang)?.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft, modifier = Modifier.testTag("faith_feast"))
                        }
                    }
                }
            }

            item(key = "readings_head") { SectionHeader("Readings of the day") }
            when {
                lectionary == null -> item(key = "no_lectionary") { NotInstalled("Daily readings are", tag = "faith_readings_missing") }
                day == null || day.readings.isEmpty() -> item(key = "no_readings") {
                    AdCard(Modifier.testTag("faith_no_readings")) {
                        Text("Readings for this date are not in the app yet", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "No readings available for this date. The Syro-Malabar Church publishes its calendar of readings (the Panchangam) once a year; the app has the readings it was given, and a newer calendar can be added later.",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        )
                        if (lectionary.note.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(lectionary.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(
                            onClick = { if (!openUrl(context, FaithContent.OFFICIAL_READINGS_URL)) vm.say("No app on this phone can open a web page.") },
                            modifier = Modifier.testTag("faith_official_calendar"),
                        ) { Text("Open the official calendar") }
                    }
                }
                else -> itemsIndexed(day.readings, key = { i, _ -> "reading_$i" }) { i, reading ->
                    ReadingCard(vm, state, reading, i, expanded = open == i, onToggle = { open = if (open == i) -1 else i }, onRead = onRead)
                }
            }
            item(key = "official") {
                Column {
                    OutlinedButton(
                        onClick = { if (!openUrl(context, FaithContent.OFFICIAL_READINGS_URL)) vm.say("No app on this phone can open a web page.") },
                        modifier = Modifier.fillMaxWidth().testTag("faith_official_text"),
                    ) { Text("Open the official text") }
                    val credit = lectionary?.let { Lectionaries.credit(it.source) }.orEmpty()
                    if (credit.isNotBlank()) {
                        Text("Readings: $credit", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp).testTag("faith_readings_credit"))
                    }
                    Text(
                        "Opens the liturgical texts of the Syro-Malabar Commission for Liturgy in your browser. The readings above are a help for prayer; the Church's own books are the authority.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            item(key = "saint") {
                Column {
                    SectionHeader("Saint of the day", actionLabel = "All saints", onAction = onSaints)
                    val book = state.saints
                    val list = remember(book, shown) { book?.let { Saints.forDate(it, Dates.date(shown)) }.orEmpty() }
                    when {
                        book == null -> NotInstalled("The saints are", tag = "faith_saints_missing")
                        list.isEmpty() -> AdCard(Modifier.testTag("saint_today")) {
                            Text("No saint is listed for this day.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                        }
                        else -> SaintCard(list.first(), Saints.dayKey(Dates.date(shown)), list.size - 1, lang, onSaint)
                    }
                }
            }

            item(key = "verse") {
                val ref = VerseOfDay.forDay(shown)
                val passage by produceState<Passage?>(null, ref, state.translation, state.bibleInstalled) { value = if (state.bibleInstalled) vm.passage(ref) else Passage.EMPTY }
                val span = remember(ref) { RefParser.parse(ref).first }
                Column {
                    SectionHeader("Verse for today")
                    AdCard(
                        Modifier.testTag("faith_verse"),
                        onClick = if (state.bibleInstalled && span != null) ({ Psalms.openAt(span.code, span.startChapter, span.startVerse).let { onRead(it.first, it.second, it.third) } }) else null,
                    ) {
                        val p = passage
                        if (p != null && !p.isEmpty) {
                            val size = readingSize(state.user.textSize + 1)
                            Text(p.verses.joinToString(" ") { it.text.trim() }, fontSize = size, lineHeight = lineHeight(size, false))
                            Spacer(Modifier.height(8.dp))
                        }
                        Text(
                            RefParser.display(ref) { state.bookName(it) } + if (state.bibleInstalled) " · ${Translations.shortName(state.translation)}" else "",
                            style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft,
                        )
                        if (!state.bibleInstalled) {
                            Text("The Bible text is not installed yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        } else if (p != null && p.isEmpty) {
                            Text("This verse is not available in this translation.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                }
            }

            item(key = "rosary") {
                Column {
                    SectionHeader("Rosary")
                    val rosary = state.rosary
                    val set = rosary?.let { RosaryLogic.setForDay(it, Dates.date(shown).dayOfWeek.value) }
                    if (set == null) NotInstalled("The Rosary is", tag = "faith_rosary_missing") else {
                        AdCard(Modifier.testTag("faith_rosary_today"), onClick = onRosary) {
                            val name = set.name.pick(lang)
                            Text(name, style = MaterialTheme.typography.titleMedium, lineHeight = lineHeight(MaterialTheme.typography.titleMedium.fontSize, isMalayalam(name)))
                            Text(
                                set.mysteries.joinToString(" · ") { it.title.pick(if (lang == Lang.BOTH) Lang.EN else lang) },
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(if (state.user.rosary.setId == set.id && state.user.rosary.index > 0 && state.user.rosary.day == state.today) "Continue the Rosary" else "Pray the Rosary", color = AdColors.Blue, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            item(key = "shortcuts") {
                Column {
                    SectionHeader("More")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Shortcut("Bible", Icons.AutoMirrored.Filled.MenuBook, "faith_open_bible", Modifier.weight(1f), onBible)
                        Shortcut("Prayers", Icons.Filled.Favorite, "faith_open_prayers", Modifier.weight(1f), onPrayers)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Shortcut("Rosary", Icons.Filled.SelfImprovement, "faith_open_rosary", Modifier.weight(1f), onRosary)
                        Shortcut("Saints", Icons.Filled.Person, "faith_open_saints", Modifier.weight(1f), onSaints)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Shortcut("Reading plans", Icons.Filled.TaskAlt, "faith_open_plans", Modifier.weight(1f), onPlans)
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Shortcut(label: String, icon: ImageVector, tag: String, modifier: Modifier, onClick: () -> Unit) {
    AdCard(modifier.testTag(tag), onClick = onClick) {
        Icon(icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.titleSmall)
    }
}

/** One reading of the day: label and reference; tapping it opens the passage underneath. */
@Composable
private fun ReadingCard(
    vm: FaithViewModel, state: FaithUi, reading: LectReading, index: Int, expanded: Boolean,
    onToggle: () -> Unit, onRead: (String, Int, Int) -> Unit,
) {
    val parsed = remember(reading.ref) { RefParser.parse(reading.ref) }
    AdCard(Modifier.testTag("faith_reading_$index"), onClick = onToggle) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val label = reading.label.pick(state.lang)
                if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                Text(
                    if (parsed.ok) RefParser.display(parsed.spans) { state.bookName(it) } else reading.ref,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.ExpandMore, contentDescription = if (expanded) "Hide the passage" else "Show the passage", tint = AdColors.TextDim)
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            if (parsed.spans.isEmpty()) {
                Text("This reference could not be read. Please use the official text.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
            } else {
                val passage by produceState<Passage?>(null, reading.ref, state.translation) { value = vm.passage(reading.ref) }
                PassageBlock(passage, state.user.textSize, Translations.fullName(state.translation), Modifier.testTag("faith_reading_text_$index"))
                val first = parsed.first
                val context = LocalContext.current
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state.bibleInstalled && first != null) {
                        TextButton(
                            onClick = { Psalms.openAt(first.code, first.startChapter, first.startVerse).let { onRead(it.first, it.second, it.third) } },
                            modifier = Modifier.testTag("faith_reading_open_$index"),
                        ) { Text("Open in the Bible") }
                    }
                    val esv = remember(reading.ref) { OnlineBible.esvUrl(reading.ref) }
                    if (esv != null) {
                        TextButton(
                            onClick = { if (!openUrl(context, esv)) vm.say("No app on this phone can open a web page.") },
                            modifier = Modifier.testTag("faith_reading_esv_$index"),
                        ) { Text("Read in ESV (online)") }
                    }
                }
            }
        }
    }
}

/** The saint of the day: name, title, years, the start of the life, and the saint's own words when known. */
@Composable
private fun SaintCard(saint: Saint, day: String, others: Int, lang: Lang, onSaint: (String, String) -> Unit) {
    val pick = if (lang == Lang.BOTH) Lang.EN else lang
    AdCard(Modifier.testTag("saint_today"), onClick = { onSaint(day, saint.id) }) {
        val name = saint.name.pick(lang)
        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, lineHeight = lineHeight(MaterialTheme.typography.titleMedium.fontSize, isMalayalam(name)))
        val sub = listOf(saint.title.pick(pick), saint.years).filter { it.isNotBlank() }.joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft)
        val bio = saint.bio.pick(pick)
        if (bio.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(bio, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = lineHeight(MaterialTheme.typography.bodyMedium.fontSize, isMalayalam(bio)))
        }
        saint.words?.let { w ->
            Spacer(Modifier.height(8.dp))
            val text = w.text.pick(pick)
            Text("“$text”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, lineHeight = lineHeight(MaterialTheme.typography.bodyMedium.fontSize, isMalayalam(text)))
            if (w.source.isNotBlank()) Text("— ${w.source}", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            saint.calendarLabel + if (others > 0) " · $others more today" else "",
            style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim,
        )
    }
}
