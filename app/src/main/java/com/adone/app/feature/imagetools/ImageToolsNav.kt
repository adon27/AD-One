package com.adone.app.feature.imagetools

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold

/** Entry point of the ImageTools tool. Registers every route that starts with "imagetools". */
fun NavGraphBuilder.imagetoolsGraph(nav: NavHostController) {
    composable(Routes.IMAGE_TOOLS) {
        ScreenScaffold(title = "ImageTools", onBack = { nav.popBackStack() }) { CenterMessage("STUB") }
    }
}
