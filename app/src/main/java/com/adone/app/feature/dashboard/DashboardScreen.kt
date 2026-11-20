package com.adone.app.feature.dashboard

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ScreenScaffold

@Composable
fun DashboardScreen(nav: NavHostController) {
    ScreenScaffold(title = "AD ONE") { CenterMessage("STUB") }
}
