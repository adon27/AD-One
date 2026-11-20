package com.adone.app.feature.travel

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Travel module. Registers every route that starts with "travel". */
fun NavGraphBuilder.travelGraph(nav: NavHostController) {
    composable(Routes.TRAVEL) {
        ScreenScaffold(title = "Travel", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
