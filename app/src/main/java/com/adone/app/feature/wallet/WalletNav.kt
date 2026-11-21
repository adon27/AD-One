package com.adone.app.feature.wallet

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Wallet tool. Registers every route that starts with "wallet". */
fun NavGraphBuilder.walletGraph(nav: NavHostController) {
    composable(Routes.WALLET) {
        ScreenScaffold(title = "Wallet", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
