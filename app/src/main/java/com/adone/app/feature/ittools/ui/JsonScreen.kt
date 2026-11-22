package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.userMessage
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.JNode
import com.adone.app.feature.ittools.domain.JsonError
import com.adone.app.feature.ittools.domain.JsonTool
import com.adone.app.feature.ittools.domain.JsonTree
import com.adone.app.feature.ittools.domain.JsonTreeRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class JsonViewModel(private val repo: ItRepository) : ViewModel() {
    companion object {
        /** A text field with more than this becomes sluggish; larger documents are kept beside it and worked on whole. */
        const val EDIT_MAX = 100_000
    }

    /** What is in the editor. Ignored while [loaded] holds a document too large to edit. */
    var input by mutableStateOf("")
    var loaded by mutableStateOf<String?>(null)
        private set
    var loadedName by mutableStateOf("")
        private set
    var output by mutableStateOf("")
        private set
    var error by mutableStateOf<JsonError?>(null)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var node by mutableStateOf<JNode?>(null)
        private set
    var expanded by mutableStateOf<Set<String>>(setOf("$"))
        private set
    var treeRows by mutableStateOf<List<JsonTreeRow>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    private var job: Job? = null

    private fun source(): String = loaded ?: input

    fun open(uri: Uri) {
        job?.cancel()
        busy = true
        job = viewModelScope.launch {
            try {
                when (val r = repo.readText(uri, ItRepository.MAX_TEXT_BYTES)) {
                    is Outcome.Failed -> notice = r.message
                    is Outcome.Ok -> {
                        val name = repo.describe(uri).first
                        reset()
                        if (r.value.length <= EDIT_MAX) input = r.value else { loaded = r.value; loadedName = name; input = "" }
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun dropLoaded() { loaded = null; loadedName = "" }

    private fun reset() { output = ""; error = null; status = null; node = null; treeRows = emptyList(); expanded = setOf("$") }

    fun clear() { job?.cancel(); input = ""; dropLoaded(); reset(); busy = false }

    /**
     * Parses the document off the main thread and applies [work] to it. A document that is not valid JSON ends in
     * [error] with its position; anything else that goes wrong (no memory for the result) ends in a notice.
     */
    private fun run(lenient: Boolean, label: String, work: (JNode) -> Pair<JNode, String>) {
        val text = source()
        if (text.isBlank()) { notice = "There is nothing to work on yet"; return }
        job?.cancel()
        busy = true
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    try {
                        val parsed = JsonTool.parse(text, lenient)
                        val (n, out) = work(parsed)
                        Triple(n, out, JsonTree.rows(n, setOf("$")))
                    } catch (e: JsonError) {
                        e
                    }
                }
                if (result is JsonError) { reset(); error = result }
                else if (result is Triple<*, *, *>) {
                    @Suppress("UNCHECKED_CAST")
                    val r = result as Triple<JNode, String, List<JsonTreeRow>>
                    error = null; node = r.first; output = r.second; expanded = setOf("$"); treeRows = r.third
                    status = "$label · ${text.length} characters in, ${r.second.length} out"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                reset()
                notice = e.userMessage("This document could not be processed.")
            } finally {
                busy = false
            }
        }
    }

    fun format(indent: String, sort: Boolean, lenient: Boolean) = run(lenient, "Formatted") { n -> val m = if (sort) JsonTool.sortKeys(n) else n; m to JsonTool.pretty(m, indent) }
    fun minify(sort: Boolean, lenient: Boolean) = run(lenient, "Minified") { n -> val m = if (sort) JsonTool.sortKeys(n) else n; m to JsonTool.minify(m) }
    fun validate() = run(false, "Valid JSON") { n -> n to "" }

    fun extract(path: String, indent: String, lenient: Boolean) {
        var missing = false
        run(lenient, "Extracted $path") { n ->
            val found = JsonTool.extract(n, path)
            if (found == null) { missing = true; n to "" } else found to (if (found is JNode.Str) found.value else JsonTool.pretty(found, indent))
        }
        // The lookup result is known only after the parse; report a missing path when the job is done.
        viewModelScope.launch { job?.join(); if (missing) { status = null; notice = "Nothing is at \"$path\". Check the spelling and the index." } }
    }

    /** The whole input as one JSON string literal, or the reverse. These do not need the input to be JSON. */
    fun escape() {
        val text = source()
        if (text.isEmpty()) { notice = "There is nothing to escape yet"; return }
        reset(); output = JsonTool.quote(text); status = "Escaped to a JSON string"
    }

    fun unescape() {
        val text = source()
        val plain = JsonTool.unquote(text)
        if (plain == null) { notice = "That is not a valid JSON string. It should look like \"line 1\\nline 2\"." } else { reset(); output = plain; status = "Unescaped from a JSON string" }
    }

    fun toggle(path: String) {
        val n = node ?: return
        expanded = if (path in expanded) expanded - path else expanded + path
        treeRows = JsonTree.rows(n, expanded)
    }

    fun expandTo(depth: Int) {
        val n = node ?: return
        expanded = if (depth <= 0) setOf("$") else JsonTree.pathsTo(n, depth)
        treeRows = JsonTree.rows(n, expanded)
    }
}

@Composable
fun JsonScreen(onBack: () -> Unit) {
    val vm = adViewModel { JsonViewModel(ItRepository(it)) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var indentName by rememberSaveable { mutableStateOf("2 spaces") }
    var sort by rememberSaveable { mutableStateOf(false) }
    var lenient by rememberSaveable { mutableStateOf(false) }
    var view by rememberSaveable { mutableStateOf("Text") }
    var path by rememberSaveable { mutableStateOf("") }
    val indent = when (indentName) { "4 spaces" -> "    "; "Tab" -> "\t"; else -> "  " }

    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.open(uri) }
    val container = com.adone.app.core.ui.LocalAppContainer.current
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch { notify(if (ItRepository(container).write(uri, vm.output.toByteArray(Charsets.UTF_8))) "Saved" else "The file could not be saved") }
    }

    ItScreen("JSON formatter", onBack, snackbar) {
        val loaded = vm.loaded
        if (loaded != null) {
            ItStatus("${vm.loadedName} is loaded (${sizeText(loaded.length.toLong())}). It is too large to edit here; the buttons below work on the whole file.", Tone.INFO, tag = "it_json_loaded")
            ItChip("Close the file", Icons.Filled.UnfoldLess, { vm.dropLoaded() })
        } else {
            ItInput(vm.input, { vm.input = it }, "JSON", tag = "it_json_input", lines = 6, maxLength = JsonViewModel.EDIT_MAX, placeholder = "{\"paste\": \"or type here\"}")
        }
        ChipRow(listOf("2 spaces", "4 spaces", "Tab"), indentName, { indentName = it })
        SwitchRow("Sort keys", sort, { sort = it }, description = "Alphabetical inside every object; arrays keep their order")
        SwitchRow("Tolerant reading", lenient, { lenient = it }, description = "Accepts comments, trailing commas, single quotes and bare keys, and writes strict JSON")
        ItActions("json", { vm.output.ifEmpty { vm.loaded ?: vm.input } }, notify, onPaste = { vm.dropLoaded(); vm.input = it }, onClear = { vm.clear(); path = "" }, pasteMax = JsonViewModel.EDIT_MAX) {
            ItChip("Open file", Icons.Filled.FolderOpen, { try { opener.launch(arrayOf("application/json", "text/*", "application/octet-stream")) } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") } }, Modifier.testTag("it_json_open"))
            ItChip("Save result", Icons.Filled.Save, { if (vm.output.isEmpty()) notify("There is no result to save yet") else try { saver.launch("result.json") } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") } }, Modifier.testTag("it_json_save"))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            ItRun("Format", "json", Icons.Filled.AutoFixHigh, { vm.format(indent, sort, lenient) }, busy = vm.busy)
            Spacer(Modifier.width(8.dp))
            ItChip("Minify", Icons.Filled.Compress, { vm.minify(sort, lenient) }, Modifier.testTag("it_json_minify"))
            Spacer(Modifier.width(8.dp))
            ItChip("Validate", Icons.Filled.FactCheck, { vm.validate() }, Modifier.testTag("it_json_validate"))
            Spacer(Modifier.width(8.dp))
            ItChip("To string", Icons.Filled.UnfoldLess, { vm.escape() }, Modifier.testTag("it_json_escape"))
            Spacer(Modifier.width(8.dp))
            ItChip("From string", Icons.Filled.UnfoldMore, { vm.unescape() }, Modifier.testTag("it_json_unescape"))
        }

        vm.error?.let { e ->
            ItStatus("Not valid JSON. Line ${e.line}, column ${e.column}: ${e.reason}", Tone.BAD, tag = "it_json_error")
            // The offending line with a marker under the exact character.
            val text = vm.loaded ?: vm.input
            val lineText = remember(e, text) { text.lineSequence().drop(e.line - 1).firstOrNull().orEmpty() }
            val from = (e.column - 41).coerceAtLeast(0)
            ItOutput(lineText.drop(from).take(80) + "\n" + " ".repeat((e.column - 1 - from).coerceIn(0, 80)) + "^")
        }
        vm.status?.let { ItStatus(it, Tone.GOOD, tag = "it_json_status") }

        SectionHeader("Extract a value")
        ItInput(path, { path = it }, "Path", tag = "it_json_path", maxLength = 300, placeholder = "data.items[0].name")
        ItChip("Extract", Icons.Filled.ChevronRight, { if (path.isBlank()) notify("Type a path such as data.items[0].name") else vm.extract(path, indent, lenient) }, Modifier.testTag("it_json_extract"))

        if (vm.node != null || vm.output.isNotEmpty()) {
            SectionHeader("Result")
            if (vm.node != null) ChipRow(listOf("Text", "Tree"), view, { view = it })
            if (view == "Tree" && vm.node != null) {
                Row {
                    ItChip("Collapse", Icons.Filled.UnfoldLess, { vm.expandTo(0) })
                    Spacer(Modifier.width(8.dp))
                    ItChip("Open 3 levels", Icons.Filled.UnfoldMore, { vm.expandTo(3) })
                }
                // Lazy and height-bounded: only the rows on screen are composed, however large the document is.
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).clip(RoundedCornerShape(12.dp)).background(AdColors.Surface2).border(1.dp, AdColors.Hairline, RoundedCornerShape(12.dp)).testTag("it_json_tree"),
                ) {
                    // No item keys: a document may repeat a key inside one object, and duplicate list keys are fatal.
                    items(vm.treeRows) { row -> TreeRow(row, { vm.toggle(row.path) }, { notify(context.itCopy(row.path.removePrefix("$").removePrefix("."))) }) }
                    if (vm.treeRows.size >= JsonTree.MAX_ROWS) item(key = "more") { ItNote("Only the first ${JsonTree.MAX_ROWS} rows are listed. Collapse a branch or use Extract to reach the rest.", Modifier.padding(12.dp)) }
                }
                ItNote("Tap a row with an arrow to open it. Tap a value to copy its path.")
            } else if (vm.output.isNotEmpty()) {
                ItOutput(vm.output, tag = "it_json_output")
            }
        }
    }
}

@Composable
private fun TreeRow(row: JsonTreeRow, onToggle: () -> Unit, onCopyPath: () -> Unit) {
    val turn by animateFloatAsState(if (row.expanded) 90f else 0f, label = "treeArrow")
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = if (row.expandable) (if (row.expanded) "Collapse" else "Expand") else "Copy path", onClick = if (row.expandable) onToggle else onCopyPath)
            .heightIn(min = 40.dp).padding(start = (8 + row.depth.coerceAtMost(12) * 14).dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.expandable) Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(18.dp).rotate(turn))
        else Spacer(Modifier.width(18.dp))
        Text(row.label, fontFamily = Mono, fontSize = 13.sp, color = AdColors.BlueSoft, maxLines = 1)
        Text(if (row.expandable && row.expanded) "" else "  " + row.preview, fontFamily = Mono, fontSize = 13.sp, maxLines = 1, softWrap = false,
            color = when (row.kind) { "string" -> AdColors.Good; "number", "boolean" -> AdColors.Warn; "null" -> AdColors.TextDim; else -> AdColors.Text })
    }
}
