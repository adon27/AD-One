package com.adone.app.feature.search

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.Hub
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TOOLS
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.openRoute
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.safelyOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

data class SearchState(
    val query: String = "",
    val searched: Boolean = false,
    val groups: List<SearchGroup> = emptyList(),
    val total: Int = 0,
    val journalHidden: Boolean = false,
    /** The vault was unlocked when this search ran, so the titles of its items were looked at. */
    val vaultSearched: Boolean = false,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(private val c: AppContainer) : ViewModel() {
    private val query = MutableStateFlow("")
    fun setQuery(q: String) { query.value = q }
    val queryText: StateFlow<String> = query

    /** Module and tool names by route, for the line under a result. */
    private val titles: Map<String, String> = MODULES.associate { it.route to it.title } + TOOLS.associate { it.route to it.title }
    private val catalogue: List<AppEntry> =
        AppSearch.catalogue(MODULES.map { AppEntry(it.route, it.title, it.tagline) } + TOOLS.map { AppEntry(it.route, it.title, it.tagline) })

    // Searching again when the vault is locked or unlocked takes its titles out of (or into) the list at once.
    val state: StateFlow<SearchState> = combine(query.debounce(250), c.vaultSession.unlocked) { q, _ -> q }
        .mapLatest { q -> safelyOrNull { search(q) } ?: SearchState(query = q, searched = SearchQuery.likePattern(q) != null) }
        .stateInVm(viewModelScope, SearchState())

    private suspend fun search(q: String): SearchState {
        val vaultOpen = safelyOrNull { c.vaultSession.checkIdle() } ?: false
        val pattern = SearchQuery.likePattern(q) ?: return SearchState(query = q, vaultSearched = vaultOpen)
        val needle = q.trim()
        // If the setting cannot be read, the journal is treated as locked.
        val journalLocked = safelyOrNull { c.settings.current().journalLockEnabled } ?: true

        val rows = safelyOrNull { c.db.summaryDao().search(pattern) }.orEmpty() +
            (if (journalLocked) emptyList() else safelyOrNull { c.db.summaryDao().searchJournal(pattern) }.orEmpty())
        val found = ArrayList<SearchResult>()
        rows.mapTo(found) { hit ->
            SearchResult(hit.subtitle, tidy(hit.title).ifEmpty { "(untitled)" }, titles[hit.module] ?: hit.module, hit.module, hit.updatedAt)
        }
        safelyOrNull { Hub.search(c, needle, HUB_LIMIT) }.orEmpty().take(HUB_TOTAL).mapTo(found) { hit ->
            val owner = titles[hit.route.substringBefore('/')] ?: titles[hit.source].orEmpty()
            SearchResult(tidy(hit.detail, 40).ifEmpty { owner.ifEmpty { SearchGrouping.OTHER } }, tidy(hit.title).ifEmpty { "(untitled)" }, owner, hit.route, hit.updatedAt)
        }
        if (vaultOpen) found += vaultTitles(needle)

        val apps = AppSearch.match(needle, catalogue).map { SearchResult(AppSearch.KIND, it.title, it.tagline, it.route) }
        val groups = SearchGrouping.group(apps, found)
        return SearchState(q, searched = true, groups = groups, total = SearchGrouping.total(groups), journalHidden = journalLocked, vaultSearched = vaultOpen)
    }

    /**
     * Vault items whose title contains [needle]. Runs only while the vault is unlocked, reads nothing but
     * the title, and stops as soon as the vault locks. The vault key is used directly so that typing in
     * search does not count as activity in the vault and keep it open.
     */
    private suspend fun vaultTitles(needle: String): List<SearchResult> = withContext(Dispatchers.Default) {
        val out = ArrayList<SearchResult>()
        val items = safelyOrNull { c.db.vaultItemDao().getAll() }.orEmpty().take(VaultTitles.MAX_ITEMS)
        for (item in items) {
            ensureActive()
            if (!c.vaultSession.unlocked.value) return@withContext emptyList()
            val json = try {
                String(c.vaultCrypto.decrypt(item.cipher), Charsets.UTF_8)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                break // the key needs the user again: nothing more can be read
            } catch (e: KeyInvalidatedException) {
                break
            } catch (e: Throwable) {
                continue // one unreadable item does not hide the others
            }
            val title = VaultTitles.titleOf(json) ?: continue
            if (VaultTitles.matches(title, needle)) out += SearchResult(VaultTitles.KIND, title, VaultTitles.label(item.category), "vault", item.updatedAt)
        }
        out
    }

    private companion object {
        const val HUB_LIMIT = 30
        const val HUB_TOTAL = 300
    }
}

/**
 * Global search: everything stored in the database, what the tools registered with the hub, screens and
 * tools by name, and the titles of vault items while the vault is unlocked. The journal is left out while
 * it is locked.
 */
@Composable
fun SearchScreen(nav: NavHostController) {
    val vm = adViewModel { SearchViewModel(it) }
    val state by vm.state.collectState()
    val text by vm.queryText.collectState()
    val icons = remember { MODULES.associate { it.route to it.icon } + TOOLS.associate { it.route to it.icon } }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun open(route: String) {
        if (!nav.openRoute(route)) scope.launch { snackbar.showSnackbar("That screen is not available.") }
    }

    ScreenScaffold(title = "Search", snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 24.dp),
        ) {
            item {
                TextInput(text, vm::setQuery, "Search everything", maxLength = 100, modifier = Modifier.testTag("search_box"))
                Text(
                    "Vault items are found by their title only, and only while the vault is unlocked. " +
                        (if (state.vaultSearched) "It is unlocked now, so its titles are included." else "It is locked now, so nothing from it is shown.") +
                        (if (state.journalHidden) " The journal is locked and left out." else ""),
                    color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp).testTag("search_vault_note"),
                )
            }
            when {
                !state.searched -> item {
                    EmptyState(Icons.Filled.Search, "Search across AD ONE", "Type at least ${SearchQuery.MIN_LENGTH} characters to find tasks, notes, people, bills, tools and more.")
                }
                state.groups.isEmpty() -> item {
                    EmptyState(Icons.Filled.SearchOff, "No results", "Nothing matches \"${state.query.trim()}\".", Modifier.testTag("search_empty"))
                }
                else -> {
                    item {
                        Text(SearchGrouping.countLabel(state.total), color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("search_count"))
                    }
                    var index = 0
                    state.groups.forEach { group ->
                        val start = index
                        val results = group.results
                        index += results.size
                        item { SectionHeader("${group.kind} · ${group.total}") }
                        items(results.size) { i ->
                            val hit = results[i]
                            val icon: ImageVector = icons[hit.route.substringBefore('/')] ?: if (hit.route == "briefing") Icons.Filled.WbSunny else Icons.Filled.Search
                            ListRow(
                                title = hit.title,
                                subtitle = hit.subtitle,
                                leading = { Icon(icon, contentDescription = null, tint = AdColors.Blue) },
                                onClick = { open(hit.route) },
                                modifier = Modifier.testTag("search_hit_${start + i}"),
                            )
                        }
                        if (group.total > results.size) {
                            item {
                                Text(
                                    "+${group.total - results.size} more. Type a little more to narrow it down.",
                                    color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
