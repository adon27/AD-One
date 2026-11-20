package com.adone.app.feature.shopping

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.ui.Routes
import com.adone.app.feature.shopping.ui.ShoppingListScreen
import com.adone.app.feature.shopping.ui.ShoppingScreen

private const val ARG_ID = "id"
private const val LIST_ROUTE = "shopping/{$ARG_ID}"

/** Entry point of the Shopping & Home module. Registers every route that starts with "shopping". */
fun NavGraphBuilder.shoppingGraph(nav: NavHostController) {
    composable(Routes.SHOPPING) {
        ShoppingScreen(onBack = { nav.popBackStack() }, onOpenList = { id -> nav.navigate("shopping/$id") })
    }
    composable(LIST_ROUTE) { entry ->
        ShoppingListScreen(listId = entry.arguments?.getString(ARG_ID).orEmpty(), onBack = { nav.popBackStack() })
    }
}
