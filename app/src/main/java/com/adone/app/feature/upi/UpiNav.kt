package com.adone.app.feature.upi

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Upi tool. Registers every route that starts with "upi". */
fun NavGraphBuilder.upiGraph(nav: NavHostController) {
    composable(Routes.UPI) {
        ScreenScaffold(title = "Upi", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
