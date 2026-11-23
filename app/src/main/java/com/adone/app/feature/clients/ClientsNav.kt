package com.adone.app.feature.clients

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.adone.app.feature.clients.ui.ClientDetailScreen
import com.adone.app.feature.clients.ui.ClientsScreen

/** Root route of Clients & servers. */
const val CLIENTS_ROUTE = "clients"

/** Route of one client. Ids are UUIDs (letters, digits, "-"), so they can be placed in a route as they are. */
fun clientRoute(id: String): String = "$CLIENTS_ROUTE/client/" + id.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "x" }

/** Entry point of Clients & servers. Registers every route that starts with "clients". */
fun NavGraphBuilder.clientsGraph(nav: NavHostController) {
    composable(CLIENTS_ROUTE) {
        ClientsScreen(onBack = { nav.popBackStack() }, onClient = { id -> nav.navigate(clientRoute(id)) { launchSingleTop = true } })
    }
    composable("$CLIENTS_ROUTE/client/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        ClientDetailScreen(clientId = entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
    }
}
