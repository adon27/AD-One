package com.adone.app.feature.search

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ScreenScaffold

@Composable
fun SearchScreen(nav: NavHostController) {
    ScreenScaffold(title = "Search") { CenterMessage("STUB") }
}
