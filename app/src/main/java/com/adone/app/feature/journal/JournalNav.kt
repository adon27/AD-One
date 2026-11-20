package com.adone.app.feature.journal

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.journal.ui.JournalScreen

/** Entry point of the Journal module. Registers every route that starts with "journal". */
fun NavGraphBuilder.journalGraph(nav: NavHostController) {
    composable(Routes.JOURNAL) { JournalScreen(onBack = { nav.popBackStack() }) }
}
