package com.adone.app.feature.smscapture

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.smscapture.ui.SmsCaptureScreen

/** Root route of the Bank SMS tool. `Routes.SMS_CAPTURE` in core should carry the same string. */
const val SMS_CAPTURE_ROUTE = "smscapture"

/** Entry point of the Bank SMS tool. Registers every route that starts with "smscapture". */
fun NavGraphBuilder.smsCaptureGraph(nav: NavHostController) {
    composable(SMS_CAPTURE_ROUTE) {
        SmsCaptureScreen(onBack = { nav.popBackStack() }, onOpenFinance = { nav.navigate(Routes.FINANCE) })
    }
}
