package com.adone.app.feature.scanner

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.scanner.ui.ScannerScreen

/** Entry point of the Scanner tool. Registers every route that starts with "scanner". */
fun NavGraphBuilder.scannerGraph(nav: NavHostController) {
    composable(Routes.SCANNER) { ScannerScreen(onBack = { nav.popBackStack() }) }
}
