package com.adone.app.feature.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.adone.app.core.database.dao.SearchHit
import com.adone.app.core.di.AppContainer
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.stateInVm
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest

object SearchQuery {
    const val MIN_LENGTH = 2

    /** Builds a LIKE pattern that treats the user's text literally (%, _ and \ are escaped). */
    fun likePattern(raw: String): String? {
        val q = raw.trim()
        if (q.length < MIN_LENGTH) return null
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return "%$escaped%"
    }
}

data class SearchState(val query: String = "", val searched: Boolean = false, val hits: List<SearchHit> = emptyList(), val journalHidden: Boolean = false)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(private val c: AppContainer) : ViewModel() {
    private val query = MutableStateFlow("")
    fun setQuery(q: String) { query.value = q }
    val queryText: StateFlow<String> = query

    val state: StateFlow<SearchState> = query.debounce(250).mapLatest { q ->
        val pattern = SearchQuery.likePattern(q) ?: return@mapLatest SearchState(query = q)
        val journalLocked = c.settings.current().journalLockEnabled
        val hits = c.db.summaryDao().search(pattern) +
            (if (journalLocked) emptyList() else c.db.summaryDao().searchJournal(pattern))
        SearchState(q, searched = true, hits = hits.sortedByDescending { it.updatedAt }, journalHidden = journalLocked)
    }.stateInVm(viewModelScope, SearchState())
}

/** Global search across every module except the vault (encrypted) and, while locked, the journal. */
@Composable
fun SearchScreen(nav: NavHostController) {
    val vm = adViewModel { SearchViewModel(it) }
    val state by vm.state.collectState()
    val text by vm.queryText.collectState()
    val titles = MODULES.associate { it.route to it.title }

    ScreenScaffold(title = "Search") { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 24.dp),
        ) {
            item {
                TextInput(text, vm::setQuery, "Search everything", maxLength = 100, modifier = Modifier.testTag("search_box"))
                Text(
                    "Vault items are encrypted and never searched." + if (state.journalHidden) " Journal is locked and excluded." else "",
                    color = AdColors.TextDim, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            when {
                !state.searched -> item {
                    EmptyState(Icons.Filled.Search, "Search across AD ONE", "Type at least ${SearchQuery.MIN_LENGTH} characters to find tasks, notes, people, transactions and more.")
                }
                state.hits.isEmpty() -> item {
                    EmptyState(Icons.Filled.SearchOff, "No results", "Nothing matches \"${state.query.trim()}\".")
                }
                else -> items(state.hits, key = { it.module + it.subtitle + it.id }) { hit ->
                    ListRow(
                        title = hit.title.ifBlank { "(untitled)" },
                        subtitle = "${titles[hit.module] ?: hit.module} · ${hit.subtitle}",
                        leading = { Icon(MODULES.firstOrNull { it.route == hit.module }?.icon ?: Icons.Filled.Search, contentDescription = null, tint = AdColors.Blue) },
                        onClick = { nav.navigate(hit.module) { launchSingleTop = true } },
                    )
                }
            }
        }
    }
}
