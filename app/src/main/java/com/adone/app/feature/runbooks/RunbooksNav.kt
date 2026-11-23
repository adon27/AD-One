package com.adone.app.feature.runbooks

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.adone.app.feature.runbooks.ui.RunScreen
import com.adone.app.feature.runbooks.ui.RunbookScreen
import com.adone.app.feature.runbooks.ui.RunbooksScreen

/** Root route of Runbooks. */
const val RUNBOOKS_ROUTE = "runbooks"

// Ids are UUIDs (letters, digits, "-"), so they can be placed in a route as they are.
private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "x" }

/** Route of one runbook. */
fun runbookRoute(id: String): String = "$RUNBOOKS_ROUTE/book/" + safe(id)

/** Route of one run of a runbook. */
fun runRoute(id: String): String = "$RUNBOOKS_ROUTE/run/" + safe(id)

/** Entry point of Runbooks. Registers every route that starts with "runbooks". */
fun NavGraphBuilder.runbooksGraph(nav: NavHostController) {
    composable(RUNBOOKS_ROUTE) {
        RunbooksScreen(
            onBack = { nav.popBackStack() },
            onBook = { id -> nav.navigate(runbookRoute(id)) { launchSingleTop = true } },
            onRun = { id -> nav.navigate(runRoute(id)) { launchSingleTop = true } },
        )
    }
    composable("$RUNBOOKS_ROUTE/book/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        RunbookScreen(
            bookId = entry.arguments?.getString("id").orEmpty(),
            onBack = { nav.popBackStack() },
            onBook = { id -> nav.navigate(runbookRoute(id)) { launchSingleTop = true } },
            onRun = { id -> nav.navigate(runRoute(id)) { launchSingleTop = true } },
        )
    }
    composable("$RUNBOOKS_ROUTE/run/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        RunScreen(runId = entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
    }
}
