package com.adone.app.feature.calendar

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the Calendar module. Registers every route that starts with "calendar". */
fun NavGraphBuilder.calendarGraph(nav: NavHostController) {
    composable(Routes.CALENDAR) {
        ScreenScaffold(title = "Calendar", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
