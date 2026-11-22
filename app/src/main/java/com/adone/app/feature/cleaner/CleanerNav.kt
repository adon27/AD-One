package com.adone.app.feature.cleaner

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.cleaner.ui.CleanerScreen

/** Root route of the Storage Cleaner. Its pages (analyser, duplicates, review...) live inside this one route. */
const val CLEANER_ROUTE = "cleaner"

/** Entry point of the Storage Cleaner tool. Registers every route that starts with "cleaner". */
fun NavGraphBuilder.cleanerGraph(nav: NavHostController) {
    composable(CLEANER_ROUTE) { CleanerScreen(onBack = { nav.popBackStack() }) }
}
