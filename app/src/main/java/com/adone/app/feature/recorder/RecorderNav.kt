package com.adone.app.feature.recorder

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.recorder.ui.RecorderScreen

/** Entry point of the Recorder tool. Registers every route that starts with "recorder". */
fun NavGraphBuilder.recorderGraph(nav: NavHostController) {
    composable(Routes.RECORDER) { RecorderScreen(onBack = { nav.popBackStack() }) }
}
