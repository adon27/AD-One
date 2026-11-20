package com.adone.app.feature.finance

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Finance module. Registers every route that starts with "finance". */
fun NavGraphBuilder.financeGraph(nav: NavHostController) {
    composable(Routes.FINANCE) {
        ScreenScaffold(title = "Finance", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
