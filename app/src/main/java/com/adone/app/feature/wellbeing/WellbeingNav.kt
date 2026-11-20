package com.adone.app.feature.wellbeing

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.wellbeing.ui.WellbeingScreen

/** Entry point of the Digital Wellbeing module. Registers every route that starts with "wellbeing". */
fun NavGraphBuilder.wellbeingGraph(nav: NavHostController) {
    composable(Routes.WELLBEING) { WellbeingScreen(onBack = { nav.popBackStack() }) }
}
