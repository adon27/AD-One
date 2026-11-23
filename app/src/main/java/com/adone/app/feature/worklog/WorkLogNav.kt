package com.adone.app.feature.worklog

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.worklog.ui.WorkLogScreen

/** Root route of the work log and time tracker. */
const val WORKLOG_ROUTE = "worklog"

/** Entry point of the work log. Registers every route that starts with "worklog". */
fun NavGraphBuilder.worklogGraph(nav: NavHostController) {
    composable(WORKLOG_ROUTE) { WorkLogScreen(onBack = { nav.popBackStack() }) }
}
