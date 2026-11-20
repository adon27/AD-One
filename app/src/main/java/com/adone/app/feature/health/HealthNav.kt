package com.adone.app.feature.health

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.health.ui.HealthScreen

/** Entry point of the Health module. Registers every route that starts with "health". */
fun NavGraphBuilder.healthGraph(nav: NavHostController) {
    composable(Routes.HEALTH) { HealthScreen(onBack = { nav.popBackStack() }) }
}
