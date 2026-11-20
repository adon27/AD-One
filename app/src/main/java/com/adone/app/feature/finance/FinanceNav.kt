package com.adone.app.feature.finance

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.finance.ui.FinanceScreen

/** Entry point of the Finance module. Registers every route that starts with "finance". */
fun NavGraphBuilder.financeGraph(nav: NavHostController) {
    composable(Routes.FINANCE) { FinanceScreen(onBack = { nav.popBackStack() }) }
}
