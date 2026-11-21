package com.adone.app.feature.receipts

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Receipts tool. Registers every route that starts with "receipts". */
fun NavGraphBuilder.receiptsGraph(nav: NavHostController) {
    composable(Routes.RECEIPTS) {
        ScreenScaffold(title = "Receipts", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
