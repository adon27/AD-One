package com.adone.app.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adone.app.core.util.Dates
import java.time.Instant
import java.time.ZoneOffset

/** Selected chips are filled Electric Blue with black text (6.6:1), so selection is obvious and not colour-on-colour. */
@Composable
fun selectedChipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = AdColors.Blue,
    selectedLabelColor = AdColors.Black,
    selectedLeadingIconColor = AdColors.Black,
)

private fun tagOf(label: String) = "field_" + label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

/**
 * Modal form used for every create / edit flow.
 * Put inputs in [content]; call your validation in [onSave] and keep the dialog open when it fails.
 */
@Composable
fun FormDialog(
    title: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String = "Save",
    content: @Composable ColumnScope.() -> Unit,
) {
    // decorFitsSystemWindows = false lets the dialog see the keyboard inset, so imePadding() can shrink it
    // and Save / Cancel stay visible above the keyboard (the form body scrolls).
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().systemBarsPadding().imePadding().padding(16.dp).tagsAsIds().testTag("form_dialog"),
            shape = MaterialTheme.shapes.large,
            color = AdColors.Surface1,
            border = androidx.compose.foundation.BorderStroke(1.dp, AdColors.Hairline),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.heightIn(min = 12.dp))
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
                Spacer(Modifier.heightIn(min = 16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("form_cancel")) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onSave, modifier = Modifier.testTag("form_save")) { Text(saveLabel) }
                }
            }
        }
    }
}

/** Text field with inline validation message. Test tag: "field_<label in snake_case>". */
@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    placeholder: String? = null,
    maxLength: Int = 5000,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onValueChange(it) },
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = error != null,
        // liveRegion: a validation error is announced as soon as it appears.
        supportingText = error?.let { { Text(it, color = AdColors.Bad, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = if (singleLine) 1 else 8,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isPassword) KeyboardType.Password else keyboardType,
            capitalization = if (keyboardType == KeyboardType.Text && !isPassword) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            autoCorrectEnabled = !isPassword,
        ),
        modifier = modifier.fillMaxWidth().testTag(tagOf(label)).semantics { if (error != null) error(error) },
    )
}

/** Amount entry (decimal keyboard). Parse with Money.parse and validate with Validate.amount. */
@Composable
fun MoneyInput(value: String, onValueChange: (String) -> Unit, label: String = "Amount", error: String? = null, modifier: Modifier = Modifier) {
    TextInput(
        value = value,
        onValueChange = { s -> if (s.all { it.isDigit() || it == '.' || it == ',' }) onValueChange(s) },
        label = "$label (${LocalCurrencySymbol.current})", error = error, keyboardType = KeyboardType.Decimal,
        modifier = modifier.testTag(tagOf(label)), maxLength = 18,
    )
}

@Composable
fun NumberInput(value: String, onValueChange: (String) -> Unit, label: String, error: String? = null, decimal: Boolean = false, modifier: Modifier = Modifier) {
    TextInput(
        value = value,
        onValueChange = { s -> if (s.all { it.isDigit() || (decimal && it == '.') }) onValueChange(s) },
        label = label, error = error,
        keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
        modifier = modifier, maxLength = 12,
    )
}

@Composable
private fun PickerField(label: String, text: String, error: String?, onClick: () -> Unit, onClear: (() -> Unit)?) {
    val interaction = remember { MutableInteractionSource() }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { if (it is PressInteraction.Release) onClick() }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {},
        readOnly = true,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = AdColors.Bad) } },
        trailingIcon = {
            if (onClear != null && text.isNotEmpty()) {
                IconButton(onClick = onClear) { Icon(Icons.Filled.Clear, contentDescription = "Clear $label") }
            } else {
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        },
        interactionSource = interaction,
        modifier = Modifier.fillMaxWidth().testTag(tagOf(label)).semantics {
            if (error != null) error(error)
            // The pointer-press handler above is invisible to TalkBack / Switch Access / keyboards:
            // expose an explicit click action so the picker can be opened without a touch gesture.
            role = Role.DropdownList
            onClick(label = "Choose") { onClick(); true }
        },
    )
}

/** Date picker field working in epoch days. When [allowClear] is true the value may be null. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateInput(label: String, epochDay: Long?, onChange: (Long?) -> Unit, error: String? = null, allowClear: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    PickerField(
        label = label,
        text = epochDay?.let { Dates.formatDate(it) } ?: "",
        error = error,
        onClick = { open = true },
        onClear = if (allowClear) ({ onChange(null) }) else null,
    )
    if (open) {
        // DatePicker works in UTC-midnight millis; epoch days convert without any time-zone drift.
        val state = rememberDatePickerState(initialSelectedDateMillis = (epochDay ?: Dates.today()) * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().toEpochDay()) }
                    open = false
                }, modifier = Modifier.testTag("picker_ok")) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
            modifier = Modifier.tagsAsIds(),
        ) { DatePicker(state = state) }
    }
}

/** Time picker field working in minutes of the day (0..1439). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeInput(label: String, minuteOfDay: Int?, onChange: (Int?) -> Unit, error: String? = null, allowClear: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    PickerField(
        label = label,
        text = minuteOfDay?.let { Dates.formatTime(it) } ?: "",
        error = error,
        onClick = { open = true },
        onClear = if (allowClear) ({ onChange(null) }) else null,
    )
    if (open) {
        val initial = minuteOfDay ?: 9 * 60
        val state = rememberTimePickerState(initialHour = initial / 60, initialMinute = initial % 60)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            modifier = Modifier.tagsAsIds(),
            containerColor = AdColors.Surface2,
            confirmButton = {
                TextButton(onClick = { onChange(state.hour * 60 + state.minute); open = false }, modifier = Modifier.testTag("picker_ok")) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
            text = { TimePicker(state = state) },
        )
    }
}

/** Single-choice dropdown. */
@Composable
fun <T> DropdownInput(
    label: String,
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    error: String? = null,
    optionLabel: (T) -> String = { it.toString() },
) {
    var open by remember { mutableStateOf(false) }
    Box {
        PickerField(label = label, text = selected?.let(optionLabel) ?: "", error = error, onClick = { open = true }, onClear = null)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(optionLabel(opt)) },
                    onClick = { onSelect(opt); open = false },
                    modifier = Modifier.testTag("option_${optionLabel(opt)}"),
                )
            }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, description: String? = null, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth()
            // toggleable (not clickable) so assistive tech announces "on" / "off".
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp).padding(vertical = 6.dp)
            .testTag(tagOf(label).replace("field_", "switch_")),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Monday-first weekday selector backed by a 7-bit mask (bit 0 = Monday). */
@Composable
fun DaysOfWeekPicker(mask: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        names.forEachIndexed { i, n ->
            val on = (mask shr i) and 1 == 1
            FilterChip(
                selected = on,
                onClick = { onChange(mask xor (1 shl i)) },
                label = { Text(n.take(2)) },
                colors = selectedChipColors(),
                modifier = Modifier.weight(1f).testTag("day_$n").semantics { contentDescription = n },
            )
        }
    }
}
