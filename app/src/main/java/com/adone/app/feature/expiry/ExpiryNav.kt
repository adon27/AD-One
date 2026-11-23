package com.adone.app.feature.expiry

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.expiry.ui.ExpiryScreen

/** Root route of Expiring soon. Also the `sourceModule` of its reminders and its name in the hub. */
const val EXPIRY_ROUTE = "expiry"

/** Entry point of the module. Registers every route that starts with "expiry". */
fun NavGraphBuilder.expiryGraph(nav: NavHostController) {
    composable(EXPIRY_ROUTE) {
        ExpiryScreen(
            onBack = { nav.popBackStack() },
            // Rows that belong to another feature open that feature. A route the graph does not know
            // (a feature that was removed) is reported by the screen instead of ending the app.
            onOpen = { route ->
                try {
                    nav.navigate(route) { launchSingleTop = true }
                    true
                } catch (e: IllegalArgumentException) {
                    false
                } catch (e: IllegalStateException) {
                    false
                }
            },
        )
    }
}
