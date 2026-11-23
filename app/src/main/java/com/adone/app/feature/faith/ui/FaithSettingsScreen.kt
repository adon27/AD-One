package com.adone.app.feature.faith.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.collectState
import com.adone.app.feature.faith.domain.Translations

/** Language, Bible translation, reading size and the daily reading reminder. */
@Composable
fun FaithSettingsScreen(vm: FaithViewModel, onBack: () -> Unit) {
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    FaithMessages(vm, state.message, snackbar)
    ScreenScaffold(title = "Faith settings", onBack = onBack, snackbar = snackbar) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).testTag("faith_settings_screen")) {
            SectionHeader("Language of Faith")
            LangChips(state.lang, vm::setLang, both = true, tag = "settings_lang")
            Text("Days, saints and book names. The Bible text itself is in English.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)

            SectionHeader("Language of prayers")
            LangChips(state.user.prayerLang, vm::setPrayerLang, tag = "settings_prayer_lang")

            SectionHeader("Bible translation")
            if (state.indexes.isEmpty()) {
                Text("The Bible text is not installed yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            } else {
                ChipRow(state.indexes.keys.toList(), state.translation, vm::setTranslation) { Translations.fullName(it) }
            }

            SectionHeader("Reading size")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextSizeButtons(state.user.textSize, vm::changeTextSize)
                Text("In the beginning was the Word.", fontSize = readingSize(state.user.textSize))
            }

            SectionHeader("Daily reading reminder")
            val minute = state.user.reminderMinute
            SwitchRow(
                "Remind me every day", minute >= 0, { on -> vm.setReminder(if (on) 6 * 60 + 30 else -1) },
                description = "A notification for the day's readings and verse.",
            )
            if (minute >= 0) TimeInput("Time", minute, { it?.let(vm::setReminder) })
            Text(
                "The notification opens the app; it uses the app's reminder system.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
            )
        }
    }
}
