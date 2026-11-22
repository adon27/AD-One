package com.adone.app.core.shortcuts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TOOLS

const val SHORTCUTS_ROUTE = "shortcuts"

/** Settings > Home screen shortcuts: put any module or tool, or the shortcuts widget, on the home screen. */
@Composable
fun ShortcutsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }
    val canPin = remember { Shortcuts.canPin(context) }
    val unsupported = "This home screen does not let apps add shortcuts. Long-press the AD ONE icon, or add the widget from the home screen's widget list."

    @Composable
    fun Row1(route: String, title: String) {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = AdColors.Text, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { if (!Shortcuts.pin(context, route)) message = unsupported },
                modifier = Modifier.testTag("pin_$route"),
            ) { Text("Add") }
        }
    }

    ScreenScaffold(title = "Home screen shortcuts", onBack = onBack, snackbar = snackbar) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                AdCard {
                    Text("Three ways to jump straight in", color = AdColors.Text, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "1. Long-press the AD ONE icon for Scan & Pay, Tasks, Notes and 2FA codes.\n" +
                            "2. Add the shortcuts widget: eight buttons on your home screen.\n" +
                            "3. Add an icon for any single module or tool from the lists below, or by long-pressing its tile in Modules or Tools.",
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { if (!Shortcuts.pinWidget(context)) message = unsupported }, modifier = Modifier.testTag("pin_widget")) { Text("Add the widget") }
                    if (!canPin) Text(unsupported, color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    Text("With the app lock on, a shortcut asks you to unlock first, then opens its screen.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { SectionHeader("Tools") }
            item { AdCard { Column { TOOLS.forEach { Row1(it.route, it.title) } } } }
            item { SectionHeader("Modules") }
            item { AdCard { Column { MODULES.forEach { Row1(it.route, it.title) } } } }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
