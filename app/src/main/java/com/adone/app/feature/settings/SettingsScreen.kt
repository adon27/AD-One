package com.adone.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ScreenScaffold

@Composable
fun SettingsScreen(nav: NavHostController) {
    ScreenScaffold(title = "Settings") { CenterMessage("STUB") }
}
