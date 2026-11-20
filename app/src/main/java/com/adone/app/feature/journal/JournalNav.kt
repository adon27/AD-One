package com.adone.app.feature.journal

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Journal module. Registers every route that starts with "journal". */
fun NavGraphBuilder.journalGraph(nav: NavHostController) {
    composable(Routes.JOURNAL) {
        ScreenScaffold(title = "Journal", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
