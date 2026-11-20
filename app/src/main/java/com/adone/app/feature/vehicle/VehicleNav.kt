package com.adone.app.feature.vehicle

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.vehicle.ui.VehicleDetailScreen
import com.adone.app.feature.vehicle.ui.VehicleScreen

private const val ARG_ID = "id"

/** Entry point of the Vehicle module. Registers every route that starts with "vehicle". */
fun NavGraphBuilder.vehicleGraph(nav: NavHostController) {
    composable(Routes.VEHICLE) {
        VehicleScreen(onBack = { nav.popBackStack() }, onOpenVehicle = { id -> nav.navigate("${Routes.VEHICLE}/$id") })
    }
    composable("${Routes.VEHICLE}/{$ARG_ID}") { entry ->
        VehicleDetailScreen(vehicleId = entry.arguments?.getString(ARG_ID).orEmpty(), onBack = { nav.popBackStack() })
    }
}
