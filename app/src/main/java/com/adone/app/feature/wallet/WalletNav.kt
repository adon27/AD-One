package com.adone.app.feature.wallet

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.wallet.ui.WalletScreen

/** Entry point of the Wallet tool. Registers every route that starts with "wallet". */
fun NavGraphBuilder.walletGraph(nav: NavHostController) {
    composable(Routes.WALLET) { WalletScreen(onBack = { nav.popBackStack() }) }
}
