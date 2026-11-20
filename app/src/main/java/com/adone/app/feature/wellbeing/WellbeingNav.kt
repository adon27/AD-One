package com.adone.app.feature.wellbeing

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Wellbeing module. Registers every route that starts with "wellbeing". */
fun NavGraphBuilder.wellbeingGraph(nav: NavHostController) {
    composable(Routes.WELLBEING) {
        ScreenScaffold(title = "Wellbeing", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
