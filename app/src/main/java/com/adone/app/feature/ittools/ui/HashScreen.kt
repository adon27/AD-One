package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.HashAlgo
import com.adone.app.feature.ittools.domain.HashTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class HashViewModel(private val repo: ItRepository) : ViewModel() {
    var fileName by mutableStateOf<String?>(null)
        private set
    var fileSize by mutableStateOf<Long?>(null)
        private set
    var read by mutableStateOf(0L)
        private set
    var working by mutableStateOf(false)
        private set
    var results by mutableStateOf<Map<HashAlgo, String>?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
    var hmac by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null
    private var textJob: Job? = null
    private var lastShown = 0L

    fun hashFile(uri: Uri) {
        job?.cancel()
        val (name, size) = repo.describe(uri)
        fileName = name; fileSize = size; read = 0; lastShown = 0; results = null; hmac = null; working = true
        job = viewModelScope.launch {
            try {
                // Progress arrives from the reading thread for every 256 KB; the screen only needs it every megabyte.
                when (val r = repo.hashFile(uri) { n -> if (n - lastShown >= 1_048_576) { lastShown = n; read = n } }) {
                    is Outcome.Ok -> { results = r.value; fileSize?.let { read = it } }
                    is Outcome.Failed -> { notice = r.message; fileName = null }
                }
            } finally {
                working = false
            }
        }
    }

    fun cancel() {
        if (!working) return
        job?.cancel()
        fileName = null; results = null
        notice = "Stopped"
    }

    /** Text is hashed a moment after the last keystroke, off the main thread. */
    fun hashText(text: String, key: String) {
        textJob?.cancel()
        job?.cancel()
        fileName = null
        if (text.isEmpty()) { results = null; hmac = null; return }
        textJob = viewModelScope.launch {
            delay(200)
            val out = withContext(Dispatchers.Default) {
                safelyOrNull {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    HashTools.hashBytes(bytes) to if (key.isEmpty()) null else HashTools.hmacSha256(key.toByteArray(Charsets.UTF_8), bytes)
                }
            }
            results = out?.first
            hmac = out?.second
        }
    }

    fun clear() { job?.cancel(); textJob?.cancel(); fileName = null; fileSize = null; results = null; hmac = null; working = false; read = 0 }
}

internal fun sizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes bytes"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    else -> "%.2f GB".format(bytes / 1073741824.0)
}

@Composable
fun HashScreen(onBack: () -> Unit) {
    val vm = adViewModel { HashViewModel(ItRepository(it)) }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var mode by rememberSaveable { mutableStateOf("File") }
    var text by rememberSaveable { mutableStateOf("") }
    var key by remember { mutableStateOf("") } // a secret: kept out of saved state
    var expected by rememberSaveable { mutableStateOf("") }

    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.hashFile(uri) }

    ItScreen("File hash", onBack, snackbar) {
        ChipRow(listOf("File", "Text"), mode, { mode = it; vm.clear(); if (it == "Text") vm.hashText(text, key) })
        if (mode == "File") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ItRun("Choose a file", "hash", Icons.Filled.FolderOpen, {
                    try { picker.launch(arrayOf("*/*")) } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") }
                }, enabled = !vm.working)
                if (vm.working) { Spacer(Modifier.width(10.dp)); ItChip("Stop", Icons.Filled.Stop, { vm.cancel() }, Modifier.testTag("it_hash_cancel")) }
            }
            ItNote("The file is read in pieces, so any size works and nothing is copied or uploaded.")
            vm.fileName?.let { name ->
                AdCard(Modifier.testTag("it_hash_file")) {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    val size = vm.fileSize
                    Text(if (size != null) (if (vm.working) "${sizeText(vm.read)} of ${sizeText(size)}" else sizeText(size)) else if (vm.working) "${sizeText(vm.read)} read" else "", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    if (vm.working) {
                        Spacer(Modifier.height(8.dp))
                        if (size != null && size > 0) {
                            val p by animatedFraction(vm.read.toFloat() / size.toFloat())
                            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(6.dp).testTag("it_hash_progress"), color = AdColors.Blue, trackColor = AdColors.Surface2)
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp), color = AdColors.Blue, trackColor = AdColors.Surface2)
                        }
                    }
                }
            }
        } else {
            ItInput(text, { text = it; vm.hashText(it, key) }, "Text to hash (UTF-8)", tag = "it_hash_input", lines = 4, maxLength = 200_000, mono = false)
            ItInput(key, { key = it; vm.hashText(text, it) }, "HMAC key (optional)", tag = "it_hash_key", password = true, maxLength = 1000, paste = false)
            ItNote("With a key, HMAC-SHA256 of the text is shown as well. The key stays on this screen and is not saved.")
        }

        val results = vm.results
        ItReveal(results != null) {
            val rows = (results ?: emptyMap()).map { it.key.label to it.value } + listOfNotNull(vm.hmac?.let { "HMAC-SHA256" to it })
            ItRows(rows, notify, Modifier.enterStagger(0, key = rows.firstOrNull()?.second), tag = "it_hash_result")
            SectionHeader("Compare with an expected hash")
            ItInput(expected, { expected = it }, "Expected hash", tag = "it_hash_expected", maxLength = 400, placeholder = "Paste the hash from the download page")
            when (val v = HashTools.compare(expected, results ?: emptyMap())) {
                is HashTools.Verdict.Match -> ItStatus("Match: this is the ${v.algo.label} of the ${if (mode == "File") "file" else "text"}.", Tone.GOOD, tag = "it_hash_verdict")
                is HashTools.Verdict.Mismatch -> {
                    val hmacMatch = vm.hmac != null && HashTools.normalise(expected) == vm.hmac
                    if (hmacMatch) ItStatus("Match: this is the HMAC-SHA256.", Tone.GOOD, tag = "it_hash_verdict")
                    else ItStatus(
                        if (v.algo != null) "Mismatch: it has the length of ${v.algo.label} but differs. The ${if (mode == "File") "file is not the one that hash belongs to (damaged, incomplete or altered)" else "text is different"}."
                        else "Mismatch: this is not the length of any hash calculated here.",
                        Tone.BAD, tag = "it_hash_verdict",
                    )
                }
                HashTools.Verdict.Empty -> Unit
            }
        }
        ItActions(
            "hash",
            { (results ?: emptyMap()).entries.joinToString("\n") { "${it.key.label}: ${it.value}" } + (vm.hmac?.let { "\nHMAC-SHA256: $it" } ?: "") + (vm.fileName?.let { "\nFile: $it" } ?: "") },
            notify,
            onPaste = if (mode == "Text") ({ t: String -> text = t; vm.hashText(t, key) }) else ({ t: String -> expected = t.take(400) }),
            onClear = { vm.clear(); text = ""; key = ""; expected = "" },
            pasteMax = if (mode == "Text") 200_000 else 400,
        )
    }
}
