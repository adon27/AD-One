package com.adone.app.feature.knowledge

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.knowledge.ui.KnowledgeScreen

/** Entry point of the Knowledge module. Registers every route that starts with "knowledge". */
fun NavGraphBuilder.knowledgeGraph(nav: NavHostController) {
    composable(Routes.KNOWLEDGE) { KnowledgeScreen(onBack = { nav.popBackStack() }) }
}
