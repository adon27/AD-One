package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.animatedInt
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.rememberReducedMotion
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.safelyOrNull
import com.adone.app.core.util.userMessage
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.Histogram
import com.adone.app.feature.ittools.domain.LogFilter
import com.adone.app.feature.ittools.domain.LogFormat
import com.adone.app.feature.ittools.domain.LogLevel
import com.adone.app.feature.ittools.domain.LogLine
import com.adone.app.feature.ittools.domain.LogParser
import com.adone.app.feature.ittools.domain.LogSummary
import com.adone.app.feature.ittools.domain.RegexFlags
import com.adone.app.feature.ittools.domain.RegexTool
import com.adone.app.feature.ittools.domain.TimeTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

internal class LogViewModel(private val repo: ItRepository) : ViewModel() {
    companion object {
        /** Lines kept in memory at once. Each costs its text plus a small object; this stays well inside the app's heap. */
        const val MAX_LINES = 300_000
        const val MAX_LOADED_BYTES = 32L * 1024 * 1024
        const val MAX_PASTE = 1_000_000
    }

    private val zone: ZoneId = safelyOrNull { ZoneId.systemDefault() } ?: ZoneId.of("UTC")
    private val year: Int = LocalDate.now(zone).year

    var name by mutableStateOf<String?>(null)
        private set
    var totalBytes by mutableStateOf<Long?>(null)
        private set
    var loadedBytes by mutableStateOf(0L)
        private set
    var atEnd by mutableStateOf(true)
        private set
    var format by mutableStateOf(LogFormat.PLAIN)
        private set
    var summary by mutableStateOf<LogSummary?>(null)
        private set
    var shown by mutableStateOf<List<LogLine>>(emptyList())
        private set
    /** Positions in [shown] of the error lines, for the jump buttons. */
    var errorAt by mutableStateOf(IntArray(0))
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)

    var levels by mutableStateOf(LogLevel.entries.toSet())
        private set
    var textFilter by mutableStateOf("")
        private set
    var regexFilter by mutableStateOf("")
        private set
    var fromText by mutableStateOf("")
        private set
    var toText by mutableStateOf("")
        private set
    var filterError by mutableStateOf<String?>(null)
        private set

    private var all: List<LogLine> = emptyList()
    private var uri: Uri? = null
    private var job: Job? = null
    private var filterJob: Job? = null

    val zoneId: ZoneId get() = zone
    val lineCount: Int get() = all.size
    val canLoadMore: Boolean get() = uri != null && !atEnd && all.size < MAX_LINES && loadedBytes < MAX_LOADED_BYTES

    fun clear() {
        job?.cancel(); filterJob?.cancel()
        all = emptyList(); uri = null; name = null; totalBytes = null; loadedBytes = 0; atEnd = true
        summary = null; shown = emptyList(); errorAt = IntArray(0); busy = null; format = LogFormat.PLAIN
        levels = LogLevel.entries.toSet(); textFilter = ""; regexFilter = ""; fromText = ""; toText = ""; filterError = null
    }

    fun open(picked: Uri) {
        val (n, size) = repo.describe(picked)
        if (size != null && size > ItRepository.MAX_LOG_BYTES) { notice = "This file is ${sizeText(size)}. The analyser takes files up to 200 MB."; return }
        clear()
        uri = picked; name = n; totalBytes = size; atEnd = false
        loadMore()
    }

    fun paste(text: String) {
        clear()
        name = "Pasted text"
        totalBytes = text.length.toLong()
        work("Reading") {
            val lines = ArrayList<String>()
            val carry = StringBuilder()
            LogParser.splitLines(text, carry, lines)
            if (carry.isNotEmpty()) lines.add(carry.toString())
            append(lines, text.length.toLong(), end = true)
        }
    }

    fun loadMore() {
        val u = uri ?: return
        if (busy != null) return
        work("Reading the file") {
            when (val r = repo.readLogChunk(u, loadedBytes)) {
                is Outcome.Failed -> { notice = r.message; if (all.isEmpty()) clear() }
                is Outcome.Ok -> append(r.value.lines, r.value.nextByte - loadedBytes, r.value.end)
            }
        }
    }

    private fun work(label: String, block: suspend () -> Unit) {
        job?.cancel()
        busy = label
        job = viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                // Out of memory on a huge file, a damaged stream: this file fails, the screen stays.
                notice = e.userMessage("This log could not be analysed.")
            } finally { busy = null }
        }
    }

    private suspend fun append(raw: List<String>, bytes: Long, end: Boolean) {
        val first = all.isEmpty()
        val before = all
        val result = withContext(Dispatchers.Default) {
            val f = if (first) LogParser.detect(raw) else format
            val room = MAX_LINES - before.size
            val parsed = ArrayList<LogLine>(minOf(raw.size, room))
            var n = before.size
            for (line in raw) {
                if (parsed.size >= room) break
                if (line.isEmpty()) continue
                parsed.add(LogParser.parseLine(f, ++n, line, year, zone))
            }
            val merged = if (before.isEmpty()) parsed else before + parsed
            Triple(f, merged, LogParser.summarise(merged))
        }
        format = result.first
        all = result.second
        summary = result.third
        loadedBytes += bytes
        atEnd = end
        if (all.size >= MAX_LINES) notice = "The first $MAX_LINES lines are loaded; that is the most held at once."
        refilter(0)
    }

    fun chooseLevels(set: Set<LogLevel>) { levels = set; refilter(0) }
    fun changeFilters(text: String = textFilter, regex: String = regexFilter, from: String = fromText, to: String = toText) {
        textFilter = text; regexFilter = regex; fromText = from; toText = to
        refilter(300)
    }

    private fun refilter(delayMs: Long) {
        filterJob?.cancel()
        val lines = all
        val pattern = if (regexFilter.isEmpty()) null else RegexTool.matcherFor(regexFilter, RegexFlags(ignoreCase = true))
        val from = if (fromText.isBlank()) null else TimeTool.parse(fromText, zone)?.instant?.toEpochMilli()
        val to = if (toText.isBlank()) null else TimeTool.parse(toText, zone)?.instant?.toEpochMilli()
        filterError = when {
            regexFilter.isNotEmpty() && pattern == null -> "The pattern is not a valid regular expression"
            fromText.isNotBlank() && from == null -> "\"From\" is not a date and time, e.g. 2024-03-01 10:00"
            toText.isNotBlank() && to == null -> "\"To\" is not a date and time, e.g. 2024-03-01 10:30"
            else -> null
        }
        val filter = LogFilter(levels, textFilter, pattern, from, to)
        filterJob = viewModelScope.launch {
            delay(delayMs)
            try {
                val (list, errors) = runInterruptible(Dispatchers.Default) {
                    val out = LogParser.filter(lines, filter)
                    val e = ArrayList<Int>()
                    for (i in out.indices) if (out[i].level == LogLevel.ERROR) e.add(i)
                    out to e.toIntArray()
                }
                shown = list
                errorAt = errors
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The deadline inside the filter fired (a slow pattern over many lines) or memory ran short.
                filterError = "That filter took too long. Make the pattern simpler."
            }
        }
    }

    fun export(target: Uri) {
        val lines = shown.map { it.text }
        viewModelScope.launch { notice = if (repo.writeLines(target, lines)) "Exported ${lines.size} lines" else "The file could not be written" }
    }

    fun shownText(maxChars: Int): String {
        val sb = StringBuilder()
        for (l in shown) { if (sb.length + l.text.length > maxChars) break; sb.append(l.text).append('\n') }
        return sb.toString()
    }
}

@Composable
private fun levelColor(level: LogLevel): Color = when (level) {
    LogLevel.ERROR -> AdColors.Bad; LogLevel.WARN -> AdColors.Warn; LogLevel.INFO -> AdColors.Blue; LogLevel.DEBUG -> AdColors.Good; LogLevel.OTHER -> AdColors.Outline
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogScreen(onBack: () -> Unit) {
    val vm = adViewModel { LogViewModel(ItRepository(it)) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    val share = rememberShare(notify)
    val listState = rememberLazyListState()
    var tab by rememberSaveable { mutableStateOf("Summary") }

    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.open(uri) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> if (uri != null) vm.export(uri) }

    // Items before the log lines in the list; the jump buttons add it to a line's position.
    val headerItems = 3

    ScreenScaffold(title = "Log analyser", onBack = onBack, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().imePadding().testTag("it_log_list"),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 4.dp, bottom = 40.dp),
        ) {
            item(key = "source") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ItRun("Open a log file", "log", Icons.Filled.FolderOpen, {
                            try { opener.launch(arrayOf("text/*", "application/octet-stream", "application/json", "*/*")) } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") }
                        }, busy = vm.busy != null)
                        ItChip("Paste", Icons.Filled.ContentPaste, { context.itPaste(LogViewModel.MAX_PASTE)?.let { vm.paste(it) } ?: notify("The clipboard has no text") }, Modifier.testTag("it_log_input"))
                        if (vm.name != null) ItChip("Clear", Icons.Filled.DeleteSweep, { vm.clear() }, Modifier.testTag("it_log_clear"))
                    }
                    val name = vm.name
                    if (name == null) {
                        ItNote("Open a text or log file (up to 200 MB; it is read in pieces) or paste lines. Syslog, Apache and nginx access and error logs, Android logcat, JSON lines and plain timestamped logs are recognised. Nothing leaves the phone.")
                    } else {
                        AdCard(Modifier.testTag("it_log_source")) {
                            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val total = vm.totalBytes
                            Text(
                                vm.format.label + " · " + vm.lineCount + " lines" + if (vm.atEnd) "" else " · " + sizeText(vm.loadedBytes) + (total?.let { " of " + sizeText(it) } ?: "") + " loaded",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                            if (vm.busy != null) { Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = AdColors.Blue, trackColor = AdColors.Surface2) }
                            if (vm.canLoadMore && vm.busy == null) { Spacer(Modifier.height(6.dp)); ItChip("Load the next 4 MB", Icons.Filled.ExpandMore, { vm.loadMore() }, Modifier.testTag("it_log_more")) }
                            if (!vm.atEnd && !vm.canLoadMore && vm.busy == null) ItNote("The analyser holds at most 32 MB or ${LogViewModel.MAX_LINES} lines at once; the rest of the file is not loaded.")
                        }
                    }
                }
            }
            item(key = "tabs") {
                if (vm.summary != null) ChipRow(listOf("Summary", "Lines"), tab, { tab = it }, Modifier.padding(top = 10.dp))
            }
            val summary = vm.summary
            if (summary != null && tab == "Summary") {
                item(key = "summary") { SummaryBlock(summary, vm.zoneId, notify) }
            } else if (summary != null) {
                item(key = "filters") {
                    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LogLevel.entries.forEach { level ->
                                val on = level in vm.levels
                                FilterChip(
                                    selected = on, onClick = { vm.chooseLevels(if (on) vm.levels - level else vm.levels + level) },
                                    label = { Text("${level.label} ${summary.levels[level] ?: 0}") },
                                    leadingIcon = if (on) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                                    colors = selectedChipColors(), modifier = Modifier.testTag("it_log_level_${level.name}"),
                                )
                            }
                        }
                        ItInput(vm.textFilter, { vm.changeFilters(text = it) }, "Contains text", tag = "it_log_filter_text", maxLength = 200, mono = false)
                        ItInput(vm.regexFilter, { vm.changeFilters(regex = it) }, "Matches pattern (regex)", tag = "it_log_filter_regex", maxLength = 500)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ItInput(vm.fromText, { vm.changeFilters(from = it) }, "From", Modifier.weight(1f), tag = "it_log_filter_from", maxLength = 40, placeholder = "2024-03-01 10:00", paste = false)
                            ItInput(vm.toText, { vm.changeFilters(to = it) }, "To", Modifier.weight(1f), tag = "it_log_filter_to", maxLength = 40, placeholder = "2024-03-01 10:30", paste = false)
                        }
                        vm.filterError?.let { ItStatus(it, Tone.BAD) }
                        val count by animatedInt(vm.shown.size)
                        Text("$count of ${vm.lineCount} lines · ${vm.errorAt.size} errors", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim, modifier = Modifier.testTag("it_log_count"))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ItChip("Previous error", Icons.Filled.KeyboardArrowUp, {
                                val here = listState.firstVisibleItemIndex - headerItems
                                val target = vm.errorAt.lastOrNull { it < here }
                                if (target == null) notify("No error above this point") else scope.launch { listState.animateScrollToItem(target + headerItems) }
                            }, Modifier.testTag("it_log_prev_error"), enabled = vm.errorAt.isNotEmpty())
                            ItChip("Next error", Icons.Filled.KeyboardArrowDown, {
                                val here = listState.firstVisibleItemIndex - headerItems
                                val target = vm.errorAt.firstOrNull { it > here }
                                if (target == null) notify("No error below this point") else scope.launch { listState.animateScrollToItem(target + headerItems) }
                            }, Modifier.testTag("it_log_run"), enabled = vm.errorAt.isNotEmpty())
                            ItChip("Export these lines", Icons.Filled.Save, {
                                if (vm.shown.isEmpty()) notify("No lines to export") else try { exporter.launch("filtered.log") } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") }
                            }, Modifier.testTag("it_log_export"))
                            ItChip("Copy", Icons.Filled.ContentCopy, { notify(context.itCopy(vm.shownText(CLIP_MAX))) }, Modifier.testTag("it_log_copy"))
                            ItChip("Share", Icons.Filled.Share, { share(vm.shownText(2_000_000), "filtered.log") }, Modifier.testTag("it_log_share"))
                        }
                    }
                }
                // Positions as keys: line numbers repeat after "load more" would be a bug, positions never do.
                itemsIndexed(vm.shown) { _, line -> LineRow(line, vm.zoneId) { notify(context.itCopy(line.text)) } }
            }
        }
    }
}

@Composable
private fun LineRow(line: LogLine, zone: ZoneId, onCopy: () -> Unit) {
    val color = levelColor(line.level)
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Copy line", onClick = onCopy).heightIn(min = 36.dp).padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 3.dp).width(4.dp).height(28.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                // The level as a word too, so it does not depend on the colour of the bar.
                "${line.number}  ${line.level.label.uppercase()}" + (line.timeMs?.let { "  " + LogParser.shortTime(it, zone) } ?: ""),
                style = MaterialTheme.typography.labelSmall, color = if (line.level == LogLevel.OTHER) AdColors.TextDim else color,
            )
            Text(line.text, fontFamily = Mono, fontSize = 12.sp, lineHeight = 16.sp, color = AdColors.Text, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SummaryBlock(s: LogSummary, zone: ZoneId, notify: (String) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AdCard(Modifier.enterStagger(0, key = s.total).testTag("it_log_levels")) {
            Text("Levels", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            LogLevel.entries.forEach { level ->
                val n = s.levels[level] ?: 0
                val fraction by animatedFraction(if (s.total == 0) 0f else n.toFloat() / s.total)
                val shown by animatedInt(n)
                val color = levelColor(level)
                val track = AdColors.Surface2
                Row(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) { contentDescription = "${level.label}: $n lines" }, verticalAlignment = Alignment.CenterVertically) {
                    Text(level.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(64.dp))
                    Canvas(Modifier.weight(1f).height(10.dp)) {
                        val r = CornerRadius(size.height / 2f)
                        drawRoundRect(track, cornerRadius = r)
                        if (n > 0) drawRoundRect(color, size = Size((size.width * fraction).coerceAtLeast(size.height), size.height), cornerRadius = r)
                    }
                    Text(shown.toString(), fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.width(72.dp).padding(start = 8.dp), color = AdColors.Text)
                }
            }
        }
        s.histogram?.let { h ->
            AdCard(Modifier.enterStagger(1, key = s.total).testTag("it_log_timeline")) {
                Text("Timeline", style = MaterialTheme.typography.titleSmall)
                Text("${LogParser.shortTime(s.firstMs ?: h.startMs, zone)}  to  ${LogParser.shortTime(s.lastMs ?: h.startMs, zone)} · ${TimeTool.spell(java.time.Duration.ofMillis(h.bucketMs))} per bar · errors in red", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Spacer(Modifier.height(8.dp))
                TimelineChart(h)
            }
        }
        if (s.topMessages.isNotEmpty()) TopCard("Most repeated messages", "Numbers, addresses and ids are treated as the same", 2, s.total) {
            s.topMessages.forEach { (pattern, count, example) -> TopRow(pattern, count, s.topMessages.first().second) { notify(context.itCopy(example)) } }
        }
        if (s.topIps.isNotEmpty()) TopCard("Top client addresses", null, 3, s.total) { s.topIps.forEach { (k, n) -> TopRow(k, n, s.topIps.first().second) { notify(context.itCopy(k)) } } }
        if (s.topStatus.isNotEmpty()) TopCard("Status codes", null, 4, s.total) { s.topStatus.forEach { (k, n) -> TopRow(k, n, s.topStatus.first().second) { notify(context.itCopy(k)) } } }
        if (s.topPaths.isNotEmpty()) TopCard("Top paths", null, 5, s.total) { s.topPaths.forEach { (k, n) -> TopRow(k, n, s.topPaths.first().second) { notify(context.itCopy(k)) } } }
        if (s.histogram == null) ItNote("No timestamps were recognised in these lines, so there is no timeline.")
    }
}

@Composable
private fun TopCard(title: String, hint: String?, index: Int, key: Int, content: @Composable () -> Unit) {
    AdCard(Modifier.enterStagger(index, key = key)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun TopRow(label: String, count: Int, max: Int, onCopy: () -> Unit) {
    val fraction by animatedFraction(if (max <= 0) 0f else count.toFloat() / max)
    val bar = AdColors.Blue.copy(alpha = 0.18f)
    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Copy", onClick = onCopy)) {
        // The bar behind the text shows the share at a glance; the number says it exactly.
        Canvas(Modifier.matchParentSize()) { drawRect(bar, size = Size(size.width * fraction, size.height)) }
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontFamily = Mono, fontSize = 12.sp, lineHeight = 16.sp, color = AdColors.Text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(count.toString(), fontFamily = Mono, fontSize = 13.sp, color = AdColors.BlueSoft, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Lines per time slice; the part of each bar that is errors is drawn over it in the error colour. Bars rise once per data set. */
@Composable
private fun TimelineChart(h: Histogram) {
    val reduced = rememberReducedMotion()
    val rise = remember(h) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(h) { if (!reduced) rise.animateTo(1f, tween(600)) }
    val normal = AdColors.Blue
    val bad = AdColors.Bad
    val empty = AdColors.Surface2
    val max = (h.counts.maxOrNull() ?: 0).coerceAtLeast(1)
    Canvas(
        Modifier.fillMaxWidth().height(110.dp).testTag("it_log_histogram")
            .semantics { contentDescription = "Timeline: ${h.counts.sum()} lines in ${h.counts.size} time slices, busiest slice ${h.counts.maxOrNull() ?: 0} lines, ${h.errors.sum()} errors" },
    ) {
        val slot = size.width / h.counts.size
        val w = slot * 0.72f
        for (i in h.counts.indices) {
            val x = i * slot + (slot - w) / 2f
            val full = size.height * (h.counts[i].toFloat() / max) * rise.value
            if (h.counts[i] == 0) { drawRect(empty, Offset(x, size.height - 2f), Size(w, 2f)); continue }
            val barH = full.coerceAtLeast(3f)
            drawRoundRect(normal, Offset(x, size.height - barH), Size(w, barH), CornerRadius(3f, 3f))
            if (h.errors[i] > 0) {
                val errH = (barH * h.errors[i] / h.counts[i]).coerceAtLeast(3f)
                drawRoundRect(bad, Offset(x, size.height - errH), Size(w, errH), CornerRadius(3f, 3f))
            }
        }
    }
}
