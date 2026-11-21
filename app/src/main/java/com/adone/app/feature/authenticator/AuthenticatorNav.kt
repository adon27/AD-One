package com.adone.app.feature.authenticator

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Authenticator tool. Registers every route that starts with "authenticator". */
fun NavGraphBuilder.authenticatorGraph(nav: NavHostController) {
    composable(Routes.AUTHENTICATOR) {
        ScreenScaffold(title = "Authenticator", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
