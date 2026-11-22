package com.adone.app.feature.news

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.news.ui.NewsScreen

/** Route of the Daily News tool. Kept here until `Routes.NEWS` exists in core; the value must stay "news". */
const val NEWS_ROUTE = "news"

/** Entry point of the Daily News tool. Registers every route that starts with "news". */
fun NavGraphBuilder.newsGraph(nav: NavHostController) {
    composable(NEWS_ROUTE) { NewsScreen(onBack = { nav.popBackStack() }) }
}
