package com.adone.app.feature.habits

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.habits.ui.HabitsScreen

/** Entry point of the Habits module. Registers every route that starts with "habits". */
fun NavGraphBuilder.habitsGraph(nav: NavHostController) {
    composable(Routes.HABITS) { HabitsScreen(onBack = { nav.popBackStack() }) }
}
