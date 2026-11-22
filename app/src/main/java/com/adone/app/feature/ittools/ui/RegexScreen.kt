package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedInt
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.FindResult
import com.adone.app.feature.ittools.domain.RegexFlags
import com.adone.app.feature.ittools.domain.RegexOutcome
import com.adone.app.feature.ittools.domain.RegexSnippet
import com.adone.app.feature.ittools.domain.RegexTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

internal class RegexViewModel(private val repo: ItRepository) : ViewModel() {
    // Kept here rather than in saved state: the test text may be a megabyte, far more than saved state can carry.
    var pattern by mutableStateOf("")
        private set
    var flags by mutableStateOf(RegexFlags())
        private set
    var text by mutableStateOf("")
        private set
    var replacement by mutableStateOf("")
        private set
    var found by mutableStateOf<RegexOutcome<FindResult>?>(null)
        private set
    var replaced by mutableStateOf<RegexOutcome<String>?>(null)
        private set
    var parts by mutableStateOf<RegexOutcome<List<String>>?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var snippets by mutableStateOf<List<RegexSnippet>>(emptyList())
        private set
    private var job: Job? = null

    init { viewModelScope.launch { snippets = repo.loadSnippets() } }

    fun edit(pattern: String = this.pattern, flags: RegexFlags = this.flags, text: String = this.text, replacement: String = this.replacement) {
        this.pattern = pattern; this.flags = flags; this.text = text; this.replacement = replacement
        rerun()
    }

    /**
     * Matching starts 300 ms after the last change and never on the main thread. Each run has a two-second
     * allowance; a pattern that needs longer (catastrophic backtracking) is reported, not waited for.
     */
    private fun rerun() {
        job?.cancel()
        if (pattern.isEmpty()) { found = null; replaced = null; parts = null; running = false; return }
        val p = pattern; val f = flags; val t = text; val r = replacement
        running = true
        job = viewModelScope.launch {
            delay(300)
            try {
                // runInterruptible: leaving the screen or typing again interrupts the wait for the matcher.
                val a = runInterruptible(Dispatchers.Default) { RegexTool.find(p, f, t) }
                found = a
                if (a is RegexOutcome.Ok) {
                    replaced = runInterruptible(Dispatchers.Default) { RegexTool.replace(p, f, t, r) }
                    parts = runInterruptible(Dispatchers.Default) { RegexTool.split(p, f, t) }
                } else { replaced = null; parts = null }
            } finally {
                running = false
            }
        }
    }

    fun clear() { job?.cancel(); pattern = ""; text = ""; replacement = ""; found = null; replaced = null; parts = null; running = false }

    fun saveSnippet(name: String): String? {
        val n = name.trim()
        if (n.isEmpty()) return "Give it a name"
        if (n.length > 60) return "At most 60 characters"
        if (pattern.isEmpty()) return "There is no pattern to save"
        val next = (listOf(RegexSnippet(n, pattern, flags.letters, text.take(2000))) + snippets.filter { it.name != n }).take(RegexTool.MAX_SNIPPETS)
        snippets = next
        viewModelScope.launch { repo.saveSnippets(next) }
        return null
    }

    fun deleteSnippet(name: String) {
        val next = snippets.filter { it.name != name }
        snippets = next
        viewModelScope.launch { repo.saveSnippets(next) }
    }

    fun load(s: RegexSnippet) = edit(pattern = s.pattern, flags = RegexFlags.of(s.flags), text = if (s.sample.isNotEmpty()) s.sample else text)
}

/** The test text with every match on a tinted background; alternating shades keep adjacent matches apart. */
private fun highlight(text: String, result: FindResult, a: SpanStyle, b: SpanStyle, limit: Int): AnnotatedString = buildAnnotatedString {
    val shown = if (text.length > limit) text.substring(0, limit) else text
    append(shown)
    result.matches.forEachIndexed { i, m ->
        if (m.start >= shown.length) return@forEachIndexed
        if (m.end > m.start) addStyle(if (i % 2 == 0) a else b, m.start, minOf(m.end, shown.length))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RegexScreen(onBack: () -> Unit) {
    val vm = adViewModel { RegexViewModel(ItRepository(it)) }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var tab by rememberSaveable { mutableStateOf("Matches") }
    var naming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    ItScreen("Regex tester", onBack, snackbar) {
        val found = vm.found
        ItInput(
            vm.pattern, { vm.edit(pattern = it) }, "Pattern", tag = "it_regex_input", maxLength = RegexTool.MAX_PATTERN, placeholder = "(\\d{4})-(\\d{2})",
            error = (found as? RegexOutcome.BadPattern)?.let { it.message + if (it.index >= 0) " (near position ${it.index + 1})" else "" },
        )
        FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            val f = vm.flags
            FlagChip("i", "ignore case", f.ignoreCase) { vm.edit(flags = f.copy(ignoreCase = it)) }
            FlagChip("m", "multi-line ^ $", f.multiline) { vm.edit(flags = f.copy(multiline = it)) }
            FlagChip("s", "dot matches line breaks", f.dotAll) { vm.edit(flags = f.copy(dotAll = it)) }
            FlagChip("x", "spaces and # comments", f.comments) { vm.edit(flags = f.copy(comments = it)) }
            FlagChip("u", "Unicode case", f.unicode) { vm.edit(flags = f.copy(unicode = it)) }
        }
        ItInput(vm.text, { vm.edit(text = it) }, "Test text", tag = "it_regex_text", lines = 5, maxLength = RegexTool.MAX_TEXT, mono = true)

        when (found) {
            null -> ItNote(if (vm.pattern.isEmpty()) "Type a pattern; matches appear as you type. Java / Android syntax." else "Working…")
            is RegexOutcome.Timeout -> ItStatus("Stopped after 2 seconds. This pattern backtracks catastrophically on this text: look for nested repeats such as (a+)+ or (.*)* and make them specific.", Tone.BAD, tag = "it_regex_status")
            is RegexOutcome.Busy -> ItStatus("Earlier patterns that had to be stopped are still winding down. Close and reopen AD ONE to test again right away.", Tone.WARN, tag = "it_regex_status")
            is RegexOutcome.Failed -> ItStatus(found.message, Tone.BAD, tag = "it_regex_status")
            is RegexOutcome.BadPattern -> Unit // shown under the pattern field
            is RegexOutcome.Ok -> {
                val r = found.value
                val count by animatedInt(r.matches.size)
                ItStatus(
                    if (r.matches.isEmpty()) "No match" else "$count ${if (r.matches.size == 1) "match" else "matches"}${if (r.truncated) " (only the first ${RegexTool.MAX_MATCHES} are collected)" else ""}, ${r.groupCount} ${if (r.groupCount == 1) "group" else "groups"}${if (vm.running) " · updating…" else ""}",
                    if (r.matches.isEmpty()) Tone.WARN else Tone.GOOD, tag = "it_regex_status",
                )
            }
        }

        ChipRow(listOf("Matches", "Replace", "Split", "Cheat sheet", "Saved"), tab, { tab = it })
        when (tab) {
            "Matches" -> if (found is RegexOutcome.Ok) {
                val r = found.value
                val a = SpanStyle(background = AdColors.Blue.copy(alpha = 0.35f), fontWeight = FontWeight.SemiBold)
                val b = SpanStyle(background = AdColors.Good.copy(alpha = 0.30f), fontWeight = FontWeight.SemiBold)
                val marked = remember(r, a, b) { highlight(vm.text, r, a, b, 20_000) }
                if (vm.text.isNotEmpty()) Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AdColors.Surface2).border(1.dp, AdColors.Hairline, RoundedCornerShape(12.dp)).padding(12.dp).testTag("it_regex_highlight")
                        .semantics { contentDescription = "Test text with ${r.matches.size} matches highlighted" },
                ) {
                    SelectionContainer { Text(marked, fontFamily = Mono, fontSize = 13.sp, color = AdColors.Text) }
                    if (vm.text.length > 20_000) ItNote("Showing the first 20000 characters; matching covers all ${vm.text.length}.")
                }
                r.matches.take(25).forEachIndexed { i, m ->
                    AdCard(Modifier.testTag("it_regex_match_$i")) {
                        Text("Match ${i + 1}  ·  ${m.start}–${m.end}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                        Text(m.value.ifEmpty { "(empty)" }, fontFamily = Mono, fontSize = 14.sp, color = AdColors.Text)
                        m.groups.forEach { g ->
                            Row(Modifier.padding(top = 4.dp)) {
                                Text((g.name?.let { "${g.index} $it" } ?: g.index.toString()), fontFamily = Mono, fontSize = 13.sp, color = AdColors.BlueSoft, modifier = Modifier.width(96.dp), maxLines = 1)
                                Text(g.value ?: "(did not take part)", fontFamily = Mono, fontSize = 13.sp, color = if (g.value == null) AdColors.TextDim else AdColors.Text)
                            }
                        }
                    }
                }
                if (r.matches.size > 25) ItNote("${r.matches.size - 25} more matches are highlighted above but not listed.")
            }
            "Replace" -> {
                ItInput(vm.replacement, { vm.edit(replacement = it) }, "Replace with", tag = "it_regex_replacement", maxLength = 2000, placeholder = "$1 or \${name}")
                ItNote("Use $1 for group 1 and \${name} for a named group. Write \\$ for a real dollar sign.")
                when (val rep = vm.replaced) {
                    is RegexOutcome.Ok -> ItOutput(rep.value, tag = "it_regex_replaced")
                    is RegexOutcome.Failed -> ItStatus(rep.message, Tone.BAD)
                    is RegexOutcome.Timeout -> ItStatus("Replacing took longer than 2 seconds and was stopped.", Tone.BAD)
                    else -> Unit
                }
            }
            "Split" -> when (val sp = vm.parts) {
                is RegexOutcome.Ok -> {
                    ItNote("${sp.value.size} ${if (sp.value.size == 1) "part" else "parts"}")
                    ItOutput(sp.value.take(500).mapIndexed { i, s -> "${(i + 1).toString().padStart(3)}  $s" }.joinToString("\n"), tag = "it_regex_split")
                }
                is RegexOutcome.Failed -> ItStatus(sp.message, Tone.BAD)
                is RegexOutcome.Timeout -> ItStatus("Splitting took longer than 2 seconds and was stopped.", Tone.BAD)
                else -> Unit
            }
            "Cheat sheet" -> AdCard(Modifier.testTag("it_regex_cheats")) {
                RegexTool.CHEAT_SHEET.forEach { (code, meaning) ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(code, fontFamily = Mono, fontSize = 13.sp, color = AdColors.BlueSoft, modifier = Modifier.width(132.dp))
                        Text(meaning, style = MaterialTheme.typography.bodySmall, color = AdColors.Text)
                    }
                }
            }
            else -> {
                ItChip("Save the current pattern", Icons.Filled.BookmarkAdd, { if (vm.pattern.isEmpty()) notify("Type a pattern first") else naming = true }, Modifier.testTag("it_regex_save"))
                if (vm.snippets.isNotEmpty()) SectionHeader("Saved")
                vm.snippets.forEach { s ->
                    ListRow(s.name, subtitle = "/${s.pattern.take(60)}/${s.flags}", onClick = { vm.load(s); tab = "Matches" }, onDelete = { deleting = s.name })
                }
                SectionHeader("Examples")
                RegexTool.EXAMPLES.forEach { s -> ListRow(s.name, subtitle = "/${s.pattern.take(60)}/${s.flags}", onClick = { vm.load(s); tab = "Matches" }) }
            }
        }

        ItActions(
            "regex",
            { when (tab) { "Replace" -> (vm.replaced as? RegexOutcome.Ok)?.value ?: ""; "Split" -> (vm.parts as? RegexOutcome.Ok)?.value?.joinToString("\n") ?: ""; else -> (found as? RegexOutcome.Ok)?.value?.matches?.joinToString("\n") { it.value } ?: vm.pattern } },
            notify, onPaste = { vm.edit(text = it) }, onClear = { vm.clear() }, pasteMax = RegexTool.MAX_TEXT,
        )
        ItNote("Paste puts the clipboard into the test text. Copy takes the matches, the replaced text or the parts, depending on the tab.")
    }

    if (naming) {
        var name by rememberSaveable { mutableStateOf("") }
        var error by rememberSaveable { mutableStateOf<String?>(null) }
        FormDialog("Save pattern", onDismiss = { naming = false }, onSave = { error = vm.saveSnippet(name); if (error == null) { naming = false; notify("Saved") } }) {
            TextInput(name, { name = it; error = null }, "Name", error = error, maxLength = 60)
        }
    }
    deleting?.let { name ->
        ConfirmDialog("Delete saved pattern?", "\"$name\" will be removed from the saved patterns.", onConfirm = { vm.deleteSnippet(name); deleting = null }, onDismiss = { deleting = null })
    }
}

@Composable
private fun FlagChip(letter: String, meaning: String, on: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = on,
        onClick = { onChange(!on) },
        label = { Text("$letter  $meaning") },
        leadingIcon = if (on) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
        colors = selectedChipColors(),
        modifier = Modifier.testTag("it_regex_flag_$letter"),
    )
}
