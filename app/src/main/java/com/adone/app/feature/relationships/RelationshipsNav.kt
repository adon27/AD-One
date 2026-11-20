package com.adone.app.feature.relationships

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.relationships.ui.PersonDetailScreen
import com.adone.app.feature.relationships.ui.RelationshipsScreen

private const val PERSON_ROUTE = "relationships/{id}"

/** Entry point of the Relationships module. Registers every route that starts with "relationships". */
fun NavGraphBuilder.relationshipsGraph(nav: NavHostController) {
    composable(Routes.RELATIONSHIPS) {
        RelationshipsScreen(
            onBack = { nav.popBackStack() },
            onOpenPerson = { id -> nav.navigate("relationships/$id") { launchSingleTop = true } },
        )
    }
    composable(PERSON_ROUTE) { entry ->
        val id = entry.arguments?.getString("id").orEmpty()
        PersonDetailScreen(personId = id, onBack = { nav.popBackStack(PERSON_ROUTE, inclusive = true) })
    }
}
