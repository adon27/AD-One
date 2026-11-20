package com.adone.app.feature.health

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Health module. Registers every route that starts with "health". */
fun NavGraphBuilder.healthGraph(nav: NavHostController) {
    composable(Routes.HEALTH) {
        ScreenScaffold(title = "Health", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
