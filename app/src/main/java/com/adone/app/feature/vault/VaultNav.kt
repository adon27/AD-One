package com.adone.app.feature.vault

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.vault.ui.VaultScreen

/** Entry point of the Vault module. Registers every route that starts with "vault". */
fun NavGraphBuilder.vaultGraph(nav: NavHostController) {
    composable(Routes.VAULT) { VaultScreen(onBack = { nav.popBackStack() }) }
}
