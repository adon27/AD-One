package com.adone.app.feature.pdftools

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.pdftools.ui.PdfToolsScreen

/** Entry point of the PdfTools tool. Registers every route that starts with "pdftools". */
fun NavGraphBuilder.pdftoolsGraph(nav: NavHostController) {
    composable(Routes.PDF_TOOLS) { PdfToolsScreen(onBack = { nav.popBackStack() }) }
}
