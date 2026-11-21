package com.adone.app.feature.authenticator

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.authenticator.ui.AuthenticatorScreen

/** Entry point of the Authenticator tool. Registers every route that starts with "authenticator". */
fun NavGraphBuilder.authenticatorGraph(nav: NavHostController) {
    composable(Routes.AUTHENTICATOR) {
        AuthenticatorScreen(
            onBack = { nav.popBackStack() },
            // The encryption key is shared with the vault, and only the vault can reset it.
            onOpenVault = { nav.navigate(Routes.VAULT) { launchSingleTop = true } },
        )
    }
}
