package com.adone.app.feature.webadmin

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.ui.WebHubScreen
import com.adone.app.feature.webadmin.ui.WebSiteScreen
import com.adone.app.feature.webadmin.ui.WebToolScreen

/** Root route of the Website Admin & Security Centre. Notifications from the monitor open this route. */
const val WEBADMIN_ROUTE = "webadmin"

// Site ids are UUIDs (letters, digits, "-"), so they can be placed in a route as they are.
private fun toolRoute(tool: WebTool, siteId: String?) = "$WEBADMIN_ROUTE/tool/${tool.key}" + (if (siteId != null) "?site=$siteId" else "")

/** Entry point of the hub. Registers every route that starts with "webadmin". */
fun NavGraphBuilder.webAdminGraph(nav: NavHostController) {
    composable(WEBADMIN_ROUTE) {
        WebHubScreen(
            onBack = { nav.popBackStack() },
            onSite = { id -> nav.navigate("$WEBADMIN_ROUTE/site/$id") { launchSingleTop = true } },
            onTool = { tool -> nav.navigate(toolRoute(tool, null)) { launchSingleTop = true } },
        )
    }
    composable("$WEBADMIN_ROUTE/site/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        val id = entry.arguments?.getString("id").orEmpty()
        WebSiteScreen(
            siteId = id,
            onBack = { nav.popBackStack() },
            onTool = { tool -> nav.navigate(toolRoute(tool, id)) { launchSingleTop = true } },
        )
    }
    composable(
        "$WEBADMIN_ROUTE/tool/{key}?site={site}",
        arguments = listOf(
            navArgument("key") { type = NavType.StringType },
            navArgument("site") { type = NavType.StringType; nullable = true; defaultValue = null },
        ),
    ) { entry ->
        val tool = WebTool.of(entry.arguments?.getString("key"))
        val siteId = entry.arguments?.getString("site")?.takeIf { it.isNotEmpty() }
        // An unknown key can only come from a hand-made link: go back rather than show an empty screen.
        if (tool == null) androidx.compose.runtime.LaunchedEffect(Unit) { nav.popBackStack() }
        else WebToolScreen(tool, siteId, onBack = { nav.popBackStack() })
    }
}
