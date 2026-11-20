package com.adone.app.feature.vehicle

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Vehicle module. Registers every route that starts with "vehicle". */
fun NavGraphBuilder.vehicleGraph(nav: NavHostController) {
    composable(Routes.VEHICLE) {
        ScreenScaffold(title = "Vehicle", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
