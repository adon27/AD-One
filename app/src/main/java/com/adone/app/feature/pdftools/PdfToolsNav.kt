package com.adone.app.feature.pdftools

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the PdfTools tool. Registers every route that starts with "pdftools". */
fun NavGraphBuilder.pdftoolsGraph(nav: NavHostController) {
    composable(Routes.PDF_TOOLS) {
        ScreenScaffold(title = "PdfTools", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
