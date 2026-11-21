package com.adone.app.feature.weather

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Weather tool. Registers every route that starts with "weather". */
fun NavGraphBuilder.weatherGraph(nav: NavHostController) {
    composable(Routes.WEATHER) {
        ScreenScaffold(title = "Weather", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
