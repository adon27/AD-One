package com.adone.app.feature.travel

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.travel.ui.TravelScreen
import com.adone.app.feature.travel.ui.TripDetailScreen

private const val ARG_ID = "id"

/** Entry point of the Travel module. Registers every route that starts with "travel". */
fun NavGraphBuilder.travelGraph(nav: NavHostController) {
    composable(Routes.TRAVEL) {
        TravelScreen(onBack = { nav.popBackStack() }, onOpenTrip = { id -> nav.navigate("${Routes.TRAVEL}/$id") })
    }
    composable("${Routes.TRAVEL}/{$ARG_ID}") { entry ->
        TripDetailScreen(tripId = entry.arguments?.getString(ARG_ID).orEmpty(), onBack = { nav.popBackStack() })
    }
}
