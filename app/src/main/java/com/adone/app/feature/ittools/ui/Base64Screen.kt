package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.SnackbarHostState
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
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.userMessage
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.Codecs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class CodecViewModel(private val repo: ItRepository) : ViewModel() {
    var output by mutableStateOf("")
        private set
    /** The decoded bytes when they are not text (shown as a hex dump, saved as a file). */
    var binary by mutableStateOf<ByteArray?>(null)
        private set
    var status by mutableStateOf<Pair<String, Tone>?>(null)
        private set
    var fileName by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    private var fileBytes: ByteArray? = null
    private var job: Job? = null

    fun clear() { job?.cancel(); output = ""; binary = null; status = null; fileName = null; fileBytes = null; busy = false }

    fun dropFile() { fileName = null; fileBytes = null }

    private fun work(block: suspend () -> Unit) {
        job?.cancel()
        busy = true
        job = viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { output = ""; binary = null; status = e.userMessage("That could not be converted.") to Tone.BAD } finally { busy = false }
        }
    }

    fun pick(uri: Uri) = work {
        when (val r = repo.readBytes(uri, ItRepository.MAX_TEXT_BYTES)) {
            is Outcome.Failed -> notice = r.message
            is Outcome.Ok -> { fileBytes = r.value; fileName = repo.describe(uri).first; output = ""; binary = null; status = "${fileName} is ready (${sizeText(r.value.size.toLong())}). Press Encode." to Tone.INFO }
        }
    }

    fun encode(text: String, urlSafe: Boolean, padding: Boolean) = work {
        val bytes = fileBytes ?: text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) { status = "There is nothing to encode yet." to Tone.WARN; return@work }
        output = withContext(Dispatchers.Default) { Codecs.base64Encode(bytes, urlSafe, padding) }
        binary = null
        status = "Encoded ${sizeText(bytes.size.toLong())}${fileName?.let { " from $it" } ?: ""} to ${output.length} characters" to Tone.GOOD
    }

    fun decode(text: String) = work {
        val bytes = withContext(Dispatchers.Default) { Codecs.base64Decode(text) }
        if (bytes == null) { output = ""; binary = null; status = "That is not valid Base64. Check for missing characters or text that is not part of the code." to Tone.BAD; return@work }
        val shape = Codecs.base64Shape(text)
        val variant = (if (shape?.urlSafe == true) "URL-safe" else "standard") + (if (shape?.padded == true) "" else ", no padding")
        val asText = withContext(Dispatchers.Default) { Codecs.utf8OrNull(bytes)?.takeIf { s -> s.none { it < ' ' && it != '\n' && it != '\r' && it != '\t' } } }
        if (asText != null) { output = asText; binary = null; status = "Decoded $variant Base64 to ${bytes.size} bytes of text" to Tone.GOOD }
        else { output = withContext(Dispatchers.Default) { Codecs.hexDump(bytes) }; binary = bytes; status = "Decoded $variant Base64 to ${sizeText(bytes.size.toLong())} of binary data (not text). Shown as a hex dump; Save writes the bytes." to Tone.INFO }
    }

    fun show(text: String?, okMessage: String, failMessage: String) {
        binary = null
        if (text == null) { output = ""; status = failMessage to Tone.BAD } else { output = text; status = okMessage to Tone.GOOD }
    }

    fun save(uri: Uri) = work {
        val bytes = binary ?: output.toByteArray(Charsets.UTF_8)
        notice = if (repo.write(uri, bytes)) "Saved" else "The file could not be saved"
    }
}

@Composable
fun Base64Screen(onBack: () -> Unit) {
    val vm = adViewModel { CodecViewModel(ItRepository(it)) }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var tab by rememberSaveable { mutableStateOf("Base64") }
    var input by rememberSaveable { mutableStateOf("") }
    var urlSafe by rememberSaveable { mutableStateOf(false) }
    var padding by rememberSaveable { mutableStateOf(true) }
    var form by rememberSaveable { mutableStateOf(false) }

    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.pick(uri) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> if (uri != null) vm.save(uri) }

    ItScreen("Base64, URL & hex", onBack, snackbar) {
        ChipRow(listOf("Base64", "URL", "Hex"), tab, { tab = it; vm.clear() })
        // An input over the editor limit (a Base64 picture pasted from elsewhere) is still accepted up to this size.
        ItInput(input, { input = it }, when (tab) { "Base64" -> "Text or Base64"; "URL" -> "Text or URL-encoded text"; else -> "Text or hex" }, tag = "it_base64_input", lines = 5, maxLength = 150_000)

        when (tab) {
            "Base64" -> {
                val shape = remember(input) { if (input.length in 8..150_000) Codecs.base64Shape(input) else null }
                if (shape != null) ItNote("This looks like ${if (shape.urlSafe) "URL-safe" else "standard"} Base64${if (shape.padded) "" else " without padding"}: Decode will read it.")
                vm.fileName?.let { name -> ItChip("Using file: $name (tap to remove)", Icons.Filled.FolderOpen, { vm.dropFile() }) }
                SwitchRow("URL-safe alphabet", urlSafe, { urlSafe = it }, description = "- and _ instead of + and / (used in tokens and web addresses)")
                SwitchRow("Padding", padding, { padding = it }, description = "Trailing = signs; decoding accepts both")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ItRun("Encode", "base64", Icons.Filled.Lock, { vm.encode(input, urlSafe, padding) }, busy = vm.busy)
                    Spacer(Modifier.width(8.dp))
                    ItRun("Decode", "base64", Icons.Filled.LockOpen, { vm.dropFile(); vm.decode(input) }, busy = vm.busy, tagSuffix = "decode")
                }
                ItNote("Decoding detects the alphabet and padding by itself. Base64 is an encoding, not encryption: anyone can decode it.")
            }
            "URL" -> {
                SwitchRow("Form style", form, { form = it }, description = "A space is written as + (as in query strings from web forms)")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ItRun("Encode", "base64", Icons.Filled.Lock, { vm.show(input.takeIf { it.isNotEmpty() }?.let { Codecs.urlEncode(it, form) }, "URL-encoded", "There is nothing to encode yet.") }, tagSuffix = "url_encode")
                    Spacer(Modifier.width(8.dp))
                    ItRun("Decode", "base64", Icons.Filled.LockOpen, { vm.show(Codecs.urlDecode(input, form), "URL-decoded", "That is not valid: a % must be followed by two hex digits, and the bytes must be UTF-8 text.") }, tagSuffix = "url_decode")
                }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ItRun("Text to hex", "base64", Icons.Filled.Lock, { vm.show(input.takeIf { it.isNotEmpty() }?.let { Codecs.hexEncode(it.toByteArray(Charsets.UTF_8), " ") }, "Text as hex bytes (UTF-8)", "There is nothing to convert yet.") }, tagSuffix = "hex_encode")
                    Spacer(Modifier.width(8.dp))
                    ItRun("Hex to text", "base64", Icons.Filled.LockOpen, {
                        val bytes = Codecs.hexDecode(input)
                        val text = bytes?.let(Codecs::utf8OrNull)
                        if (bytes != null && text == null) vm.show(Codecs.hexDump(bytes), "These bytes are not UTF-8 text; shown as a dump", "")
                        else vm.show(text, "Hex decoded to text", "That is not valid hex: use pairs of 0-9 and a-f, with optional spaces, colons or 0x.")
                    }, tagSuffix = "hex_decode")
                }
            }
        }

        vm.status?.let { (text, tone) -> ItStatus(text, tone, tag = "it_base64_status") }
        if (vm.output.isNotEmpty()) {
            SectionHeader("Result")
            ItOutput(vm.output, tag = "it_base64_output")
        }
        ItActions("base64", { vm.output }, notify, onPaste = { input = it; vm.dropFile() }, onClear = { input = ""; vm.clear() }, pasteMax = 150_000) {
            if (tab == "Base64") ItChip("Encode a file", Icons.Filled.FolderOpen, { try { picker.launch(arrayOf("*/*")) } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") } }, Modifier.testTag("it_base64_open"))
            ItChip("Save result", Icons.Filled.Save, {
                if (vm.output.isEmpty()) notify("There is no result to save yet")
                else try { saver.launch(if (vm.binary != null) "decoded.bin" else "result.txt") } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") }
            }, Modifier.testTag("it_base64_save"))
        }
    }
}
