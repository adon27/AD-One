package com.adone.app.feature.assistant

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Assistant module. Registers every route that starts with "assistant". */
fun NavGraphBuilder.assistantGraph(nav: NavHostController) {
    composable(Routes.ASSISTANT) {
        ScreenScaffold(title = "Assistant", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
