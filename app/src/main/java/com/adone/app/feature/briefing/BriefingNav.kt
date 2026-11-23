package com.adone.app.feature.briefing

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.openRoute
import com.adone.app.core.work.Briefing
import com.adone.app.feature.briefing.ui.BriefingScreen

/** Route of the "Today" screen. The morning notification opens this route; the value must stay "briefing". */
const val BRIEFING_ROUTE = Briefing.ROUTE

/** Entry point of the morning briefing. Registers the route "briefing". */
fun NavGraphBuilder.briefingGraph(nav: NavHostController) {
    composable(BRIEFING_ROUTE) {
        BriefingScreen(onBack = { nav.popBackStack() }, onOpen = { route -> nav.openRoute(route) })
    }
}
