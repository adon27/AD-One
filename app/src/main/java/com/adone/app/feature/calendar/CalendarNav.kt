package com.adone.app.feature.calendar

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.calendar.ui.CalendarScreen

/** Entry point of the Calendar module. Registers every route that starts with "calendar". */
fun NavGraphBuilder.calendarGraph(nav: NavHostController) {
    composable(Routes.CALENDAR) { CalendarScreen(onBack = { nav.popBackStack() }) }
}
