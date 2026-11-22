package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.animatedInt
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.PassphraseOptions
import com.adone.app.feature.ittools.domain.PasswordGen
import com.adone.app.feature.ittools.domain.PasswordOptions
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.math.roundToInt

/**
 * Holds the generated value in memory only. It is never written to saved state, storage or a log, and it is gone
 * when the screen is left. The settings are kept the same way; they are not worth persisting.
 */
internal class PasswordViewModel(private val repo: ItRepository) : ViewModel() {
    private val random = SecureRandom()
    var mode by mutableStateOf("Random")
        private set
    var options by mutableStateOf(PasswordOptions())
        private set
    var phrase by mutableStateOf(PassphraseOptions())
        private set
    var pinLength by mutableStateOf(6)
        private set
    var value by mutableStateOf("")
        private set
    var bits by mutableStateOf(0.0)
        private set
    var words by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        generate()
        viewModelScope.launch { words = repo.wordList(); if (mode == "Passphrase") generate() }
    }

    fun generate() {
        when (mode) {
            "Random" -> { value = PasswordGen.random(options, random) ?: ""; bits = if (value.isEmpty()) 0.0 else PasswordGen.entropyRandom(options) }
            "Passphrase" -> { value = PasswordGen.passphrase(words, phrase, random) ?: ""; bits = if (value.isEmpty()) 0.0 else PasswordGen.entropyPassphrase(words.size, phrase) }
            else -> { value = PasswordGen.pin(pinLength, random); bits = PasswordGen.entropyPin(pinLength) }
        }
    }

    fun chooseMode(m: String) { mode = m; generate() }
    fun update(change: (PasswordOptions) -> PasswordOptions) { options = change(options); generate() }
    fun updatePhrase(change: (PassphraseOptions) -> PassphraseOptions) { phrase = change(phrase); generate() }
    fun choosePin(n: Int) { pinLength = n; generate() }
    fun clear() { value = ""; bits = 0.0 }
    override fun onCleared() { value = ""; super.onCleared() }
}

@Composable
fun PasswordScreen(onBack: () -> Unit) {
    // Nothing on this screen may end up in a screenshot, a screen recording or the recent-apps preview.
    SecureScreen()
    val vm = adViewModel { PasswordViewModel(ItRepository(it)) }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)

    ItScreen("Password generator", onBack, snackbar) {
        ChipRow(listOf("Random", "Passphrase", "PIN"), vm.mode, { vm.chooseMode(it) })

        AdCard(Modifier.testTag("it_password_output_card")) {
            if (vm.value.isEmpty()) {
                Text(
                    if (vm.mode == "Random") "Switch on at least one kind of character." else if (vm.mode == "Passphrase" && vm.words.isEmpty()) "Loading the word list…" else "Press Generate.",
                    color = AdColors.TextDim,
                )
            } else {
                // No test tag or content description carries the value: those are readable by other tools.
                SelectionContainer { Text(vm.value, fontFamily = Mono, fontSize = if (vm.value.length > 40) 16.sp else 20.sp, fontWeight = FontWeight.Medium, color = AdColors.Text) }
            }
            Spacer(Modifier.height(12.dp))
            StrengthMeter(vm.bits)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ItRun("Generate", "password", Icons.Filled.Refresh, { vm.generate() })
            Spacer(Modifier.width(10.dp))
            ItNote("From the phone's secure random source. Never saved.", Modifier.weight(1f))
        }
        ItActions("password", { vm.value }, notify, onClear = { vm.clear() }, sensitive = true)

        when (vm.mode) {
            "Random" -> {
                val o = vm.options
                LengthSlider("Length", o.length, PasswordGen.MIN_LENGTH, PasswordGen.MAX_LENGTH, "it_password_input") { n -> vm.update { it.copy(length = n) } }
                SwitchRow("Lower-case letters (a-z)", o.lower, { on -> vm.update { it.copy(lower = on) } })
                SwitchRow("Capital letters (A-Z)", o.upper, { on -> vm.update { it.copy(upper = on) } })
                SwitchRow("Digits (0-9)", o.digits, { on -> vm.update { it.copy(digits = on) } })
                SwitchRow("Symbols (!@#…)", o.symbols, { on -> vm.update { it.copy(symbols = on) } })
                SwitchRow("Leave out look-alikes", o.excludeLookAlikes, { on -> vm.update { it.copy(excludeLookAlikes = on) } }, description = "No I l 1 | O 0 o or quotes: easier to read aloud and type")
                SwitchRow("At least one of each kind", o.requireEach, { on -> vm.update { it.copy(requireEach = on) } }, description = "Most password rules ask for this")
            }
            "Passphrase" -> {
                val p = vm.phrase
                LengthSlider("Words", p.words, 3, 12, "it_password_input") { n -> vm.updatePhrase { it.copy(words = n) } }
                Text("Separator", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                ChipRow(listOf("-", ".", "_", " ", ""), p.separator, { s -> vm.updatePhrase { it.copy(separator = s) } }, label = { when (it) { "-" -> "Hyphen"; "." -> "Dot"; "_" -> "Underscore"; " " -> "Space"; else -> "None" } })
                SwitchRow("Capitalise each word", p.capitalise, { on -> vm.updatePhrase { it.copy(capitalise = on) } })
                SwitchRow("Add a digit", p.addNumber, { on -> vm.updatePhrase { it.copy(addNumber = on) } }, description = "For sites that insist on a number")
                ItNote("Words are picked independently from a list of ${vm.words.size} plain English words bundled with the app. Each word adds about ${if (vm.words.size > 1) "%.1f".format(kotlin.math.ln(vm.words.size.toDouble()) / kotlin.math.ln(2.0)) else "0"} bits.")
            }
            else -> {
                LengthSlider("Digits", vm.pinLength, 4, 12, "it_password_input") { vm.choosePin(it) }
                ItNote("A PIN is only safe where wrong guesses are limited (a phone, a bank card, a door code).")
            }
        }
    }
}

@Composable
private fun LengthSlider(label: String, value: Int, min: Int, max: Int, tag: String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label: $value", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(110.dp))
        Slider(
            value = value.toFloat(),
            onValueChange = { v -> v.roundToInt().coerceIn(min, max).let { if (it != value) onChange(it) } },
            valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(thumbColor = AdColors.Blue, activeTrackColor = AdColors.Blue, inactiveTrackColor = AdColors.Surface2),
            modifier = Modifier.weight(1f).testTag(tag).semantics { contentDescription = "$label, $value" },
        )
    }
}

/** Bar that grows to the entropy of the current settings, with the figure and a word so it does not rely on colour. */
@Composable
private fun StrengthMeter(bits: Double) {
    val s = PasswordGen.strength(bits)
    val fraction by animatedFraction(if (bits <= 0) 0f else s.fraction)
    val shownBits by animatedInt(bits.roundToInt())
    val color = when (s.level) { 0 -> AdColors.Bad; 1 -> AdColors.Warn; 2 -> AdColors.Blue; else -> AdColors.Good }
    val track = AdColors.Surface2
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        if (fraction > 0f) drawRoundRect(color, size = Size((size.width * fraction).coerceAtLeast(size.height), size.height), cornerRadius = r)
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.testTag("it_password_strength")) {
        Text(if (bits <= 0) "No strength yet" else s.label, color = color, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Text("$shownBits bits of entropy", color = AdColors.TextDim, style = MaterialTheme.typography.labelMedium)
    }
}
