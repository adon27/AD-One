package com.adone.app.feature.relationships

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Relationships module. Registers every route that starts with "relationships". */
fun NavGraphBuilder.relationshipsGraph(nav: NavHostController) {
    composable(Routes.RELATIONSHIPS) {
        ScreenScaffold(title = "Relationships", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
