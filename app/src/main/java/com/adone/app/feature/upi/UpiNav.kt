package com.adone.app.feature.upi

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.upi.ui.UpiScreen

/** Entry point of the Scan & Pay (UPI) tool. Registers every route that starts with "upi". */
fun NavGraphBuilder.upiGraph(nav: NavHostController) {
    composable(Routes.UPI) { UpiScreen(onBack = { nav.popBackStack() }) }
}
