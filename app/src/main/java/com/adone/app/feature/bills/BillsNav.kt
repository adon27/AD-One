package com.adone.app.feature.bills

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.bills.ui.BillsScreen

/** Root route of Bills & Subscriptions. Also the `sourceModule` of its reminders. */
const val BILLS_ROUTE = "bills"

/** Entry point of the module. Registers every route that starts with "bills". */
fun NavGraphBuilder.billsGraph(nav: NavHostController) {
    composable(BILLS_ROUTE) { BillsScreen(onBack = { nav.popBackStack() }) }
}
