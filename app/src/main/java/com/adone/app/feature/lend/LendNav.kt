package com.adone.app.feature.lend

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.lend.ui.LendScreen

/** Root route of Split & Lend. Also the `sourceModule` of its reminders. */
const val LEND_ROUTE = "lend"

/** Entry point of the module. Registers every route that starts with "lend". */
fun NavGraphBuilder.lendGraph(nav: NavHostController) {
    composable(LEND_ROUTE) { LendScreen(onBack = { nav.popBackStack() }) }
}
