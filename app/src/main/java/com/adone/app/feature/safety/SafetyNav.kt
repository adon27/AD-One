package com.adone.app.feature.safety

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Safety module. Registers every route that starts with "safety". */
fun NavGraphBuilder.safetyGraph(nav: NavHostController) {
    composable(Routes.SAFETY) {
        ScreenScaffold(title = "Safety", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
