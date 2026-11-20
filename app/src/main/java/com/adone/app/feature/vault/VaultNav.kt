package com.adone.app.feature.vault

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Vault module. Registers every route that starts with "vault". */
fun NavGraphBuilder.vaultGraph(nav: NavHostController) {
    composable(Routes.VAULT) {
        ScreenScaffold(title = "Vault", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
