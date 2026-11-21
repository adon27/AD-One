package com.adone.app.feature.weather

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.weather.ui.WeatherScreen

/** Entry point of the Weather tool. Registers every route that starts with "weather". */
fun NavGraphBuilder.weatherGraph(nav: NavHostController) {
    composable(Routes.WEATHER) { WeatherScreen(onBack = { nav.popBackStack() }) }
}
