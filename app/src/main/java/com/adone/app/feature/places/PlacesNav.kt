package com.adone.app.feature.places

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Places tool. Registers every route that starts with "places". */
fun NavGraphBuilder.placesGraph(nav: NavHostController) {
    composable(Routes.PLACES) {
        ScreenScaffold(title = "Places", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
