package com.adone.app.feature.shopping

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Shopping module. Registers every route that starts with "shopping". */
fun NavGraphBuilder.shoppingGraph(nav: NavHostController) {
    composable(Routes.SHOPPING) {
        ScreenScaffold(title = "Shopping", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
