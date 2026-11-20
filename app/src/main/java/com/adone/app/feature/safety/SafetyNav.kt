package com.adone.app.feature.safety

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.safety.ui.SafetyScreen

/** Entry point of the Safety module. Registers every route that starts with "safety". */
fun NavGraphBuilder.safetyGraph(nav: NavHostController) {
    composable(Routes.SAFETY) { SafetyScreen(onBack = { nav.popBackStack() }) }
}
