package com.adone.app.feature.snippets

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubSource
import com.adone.app.feature.snippets.data.SnippetStore
import com.adone.app.feature.snippets.domain.SnippetRules
import com.adone.app.feature.snippets.ui.SnippetsScreen

/** Route of the Snippets tool. */
const val SNIPPETS_ROUTE = "snippets"

/** Entry point of the Snippets tool. Registers every route that starts with "snippets". */
fun NavGraphBuilder.snippetsGraph(nav: NavHostController) {
    composable(SNIPPETS_ROUTE) { SnippetsScreen(onBack = { nav.popBackStack() }) }
}

/**
 * Snippets in the app-wide search. A sensitive snippet is found by its title or tag only, and no result
 * ever carries the text of any snippet: a hit is the title plus "Snippet".
 */
object SnippetsHub : HubSource {
    override val name: String = SNIPPETS_ROUTE

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> =
        SnippetRules.search(SnippetStore.get(c.appContext).all(), query, limit).map {
            HubHit(source = name, id = it.id, title = it.title, detail = SnippetRules.hitDetail(it), route = SNIPPETS_ROUTE, updatedAt = it.updatedAt)
        }
}
