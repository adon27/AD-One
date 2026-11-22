package com.adone.app.feature.news.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.safely
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.news.data.NewsError
import com.adone.app.feature.news.data.NewsRepository
import com.adone.app.feature.news.data.NewsResult
import com.adone.app.feature.news.domain.Briefing
import com.adone.app.feature.news.domain.BriefingInput
import com.adone.app.feature.news.domain.BriefingSection
import com.adone.app.feature.news.domain.CachedSection
import com.adone.app.feature.news.domain.NewsCache
import com.adone.app.feature.news.domain.NewsItem
import com.adone.app.feature.news.domain.NewsSection
import com.adone.app.feature.news.domain.NewsSections
import com.adone.app.feature.news.domain.Story
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NewsTab(val key: String, val title: String)

/** What is known about one section right now. */
data class SectionUi(
    val items: List<NewsItem> = emptyList(),
    val stories: List<Story> = emptyList(),
    /** When the shown stories were downloaded; null when there are none. */
    val fetchedAt: Long? = null,
    /** Which source the shown stories came from ("Google News", or the fallback publisher). */
    val via: String = "",
    val loading: Boolean = false,
    /** The user asked for this refresh (button or pull), as opposed to the automatic one on opening. */
    val refreshing: Boolean = false,
    /** Why the last refresh failed; the stories (if any) are then the cached ones. */
    val error: NewsError? = null,
    /** The cache has been looked at, so "no stories" really means none. */
    val checked: Boolean = false,
)

data class NewsUiState(
    val tabs: List<NewsTab> = listOf(NewsTab(NewsSections.TODAY, "Today")),
    val selected: String = NewsSections.TODAY,
    val sections: Map<String, SectionUi> = emptyMap(),
    val briefing: List<BriefingSection> = emptyList(),
    /** The sections the digest is built from (the hidden ones left out). */
    val briefingKeys: List<String> = NewsSections.BRIEFING,
    val place: String = "",
    val topics: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    /** Built-in sections the user may hide. */
    val hideable: List<NewsTab> = emptyList(),
    val privacySeen: Boolean = true,
    /** One-off text for the snackbar. */
    val message: String? = null,
) {
    /** The digest has no download of its own: its status is that of the sections it is made from. */
    fun today(): SectionUi {
        val parts = briefingKeys.mapNotNull { sections[it] }
        val errors = parts.mapNotNull { it.error }
        return SectionUi(
            // The oldest part, so "Updated …" never claims more than is true for any of them.
            fetchedAt = parts.mapNotNull { it.fetchedAt }.minOrNull(),
            loading = parts.any { it.loading },
            refreshing = parts.any { it.refreshing },
            error = if (NewsError.OFFLINE in errors) NewsError.OFFLINE else errors.firstOrNull(),
            checked = parts.size == briefingKeys.size && parts.all { it.checked },
        )
    }

    fun current(): SectionUi = if (selected == NewsSections.TODAY) today() else sections[selected] ?: SectionUi()
}

class NewsViewModel(private val repo: NewsRepository) : ViewModel() {
    private val _state = MutableStateFlow(NewsUiState())
    val state: StateFlow<NewsUiState> = _state.asStateFlow()

    /** Every section that exists for the current settings, including the hidden ones and "top". */
    private var catalogue: List<NewsSection> = emptyList()
    private val jobs = HashMap<String, Job>()
    /** Identifies the newest load of a section, so an older one that was cancelled cannot clear its "loading". */
    private val tokens = HashMap<String, Any>()
    private val lastAttempt = HashMap<String, Long>()
    private var briefingJob: Job? = null

    init {
        // A preferences file that cannot be read means defaults, not a broken screen.
        rebuild(
            place = safelyOrNull { repo.place }.orEmpty(),
            topics = safelyOrNull { repo.topics }.orEmpty(),
            hidden = safelyOrNull { repo.hidden } ?: NewsSections.DEFAULT_HIDDEN,
        )
        _state.update { it.copy(privacySeen = safelyOrNull { repo.privacySeen } ?: false) }
        open(NewsSections.TODAY, force = false)
    }

    private fun rebuild(place: String, topics: List<String>, hidden: Set<String>) {
        catalogue = NewsSections.builtIn(place) + topics.map { NewsSections.custom(it) }.distinctBy { it.key }
        val tabs = listOf(NewsTab(NewsSections.TODAY, "Today")) +
            catalogue.filter { it.key != NewsSections.TOP && it.key !in hidden }.map { NewsTab(it.key, it.title) }
        _state.update { s ->
            s.copy(
                tabs = tabs,
                selected = if (tabs.any { it.key == s.selected }) s.selected else NewsSections.TODAY,
                briefingKeys = NewsSections.BRIEFING.filter { it == NewsSections.TOP || it !in hidden },
                place = place, topics = topics, hidden = hidden,
                hideable = catalogue.filter { it.key != NewsSections.TOP && it.key != NewsSections.LOCAL && !it.custom }.map { NewsTab(it.key, it.title) },
            )
        }
    }

    private inline fun patch(key: String, change: (SectionUi) -> SectionUi) =
        _state.update { s -> s.copy(sections = s.sections + (key to change(s.sections[key] ?: SectionUi()))) }

    fun select(key: String) {
        if (_state.value.tabs.none { it.key == key }) return
        _state.update { it.copy(selected = key) }
        open(key, force = false)
    }

    /** The refresh button and pull-to-refresh: fetch the shown tab now, however fresh it is. */
    fun refresh() = open(_state.value.selected, force = true)

    private fun open(key: String, force: Boolean) {
        if (key == NewsSections.TODAY) _state.value.briefingKeys.forEach { load(it, force) } else load(key, force)
    }

    /**
     * Shows the cached stories at once (if any), then downloads when they are older than 30 minutes or the
     * user asked. Each section loads on its own, so one failing feed never blanks another. An automatic
     * download that just failed is not tried again for a minute, so flicking between tabs while offline
     * does not hammer the network.
     */
    private fun load(key: String, force: Boolean) {
        val section = catalogue.firstOrNull { it.key == key } ?: return
        if (jobs[key]?.isActive == true) return
        val token = Any()
        tokens[key] = token
        patch(key) { it.copy(loading = true, refreshing = force) }
        jobs[key] = viewModelScope.launch {
            try {
                if (_state.value.sections[key]?.checked != true) {
                    safelyOrNull { repo.cached(section) }?.let { show(key, it) }
                    patch(key) { it.copy(checked = true) }
                }
                val now = System.currentTimeMillis()
                val stale = NewsCache.isStale(_state.value.sections[key]?.fetchedAt, now)
                val sinceAttempt = now - (lastAttempt[key] ?: 0L)
                val triedJustNow = sinceAttempt >= 0L && sinceAttempt < RETRY_AFTER_MS
                if (force || (stale && !triedJustNow)) {
                    lastAttempt[key] = now
                    // Whatever the network or the feed does, "loading" ends: an unexpected failure is shown as a service problem.
                    when (val result = safely { repo.refresh(section) }.valueOrNull() ?: NewsResult.Failed(NewsError.SERVICE)) {
                        is NewsResult.Ok -> {
                            show(key, result.value)
                            patch(key) { it.copy(error = null) }
                        }
                        is NewsResult.Failed -> patch(key) { it.copy(error = result.error) }
                    }
                }
            } finally {
                if (tokens[key] === token) patch(key) { it.copy(loading = false, refreshing = false) }
            }
        }
    }

    private suspend fun show(key: String, cached: CachedSection) {
        val stories = withContext(Dispatchers.Default) { safelyOrNull { Briefing.cluster(cached.items) } } ?: cached.items.map { Story(it) }
        patch(key) { it.copy(items = cached.items, stories = stories, fetchedAt = cached.fetchedAt, via = cached.via) }
        if (key in _state.value.briefingKeys) rebuildBriefing()
    }

    /** Sections finish in any order; only the newest rebuild may publish, so the digest never goes back to an older mix. */
    private fun rebuildBriefing() {
        briefingJob?.cancel()
        briefingJob = viewModelScope.launch {
            val s = _state.value
            val input = s.briefingKeys.mapNotNull { key ->
                catalogue.firstOrNull { it.key == key }?.let { BriefingInput(key, it.title, s.sections[key]?.items.orEmpty()) }
            }
            val built = withContext(Dispatchers.Default) { safelyOrNull { Briefing.build(input) } } ?: return@launch
            _state.update { it.copy(briefing = built) }
        }
    }

    private fun drop(key: String) {
        jobs.remove(key)?.cancel()
        tokens.remove(key)
        lastAttempt.remove(key)
        _state.update { it.copy(sections = it.sections - key) }
        viewModelScope.launch { safelyOrNull { repo.forget(key) } }
    }

    /**
     * Saves the place, the custom topics and the hidden sections. Returns an error for the place field, or
     * null when saved.
     */
    fun applySettings(placeRaw: String, topicsRaw: List<String>, hidden: Set<String>): String? {
        val place = if (placeRaw.isBlank()) "" else NewsSections.cleanQuery(placeRaw) ?: return "Type at least two letters, or leave this empty"
        val topics = topicsRaw.mapNotNull { NewsSections.cleanQuery(it) }.distinctBy { it.lowercase() }.take(NewsSections.MAX_TOPICS)
        val before = _state.value
        val saved = safely {
            repo.place = place
            repo.topics = topics
            repo.hidden = hidden
        }
        if (saved is Outcome.Failed) return "Your choices could not be saved. Try again."
        // What was kept for a place or topic that is gone must not be shown for its replacement, or left on disk.
        if (!place.equals(before.place, ignoreCase = true)) drop(NewsSections.LOCAL)
        before.topics.filter { old -> topics.none { it.equals(old, ignoreCase = true) } }.forEach { drop(NewsSections.topicKey(it)) }
        rebuild(place, topics, hidden)
        rebuildBriefing()
        open(_state.value.selected, force = false)
        return null
    }

    fun dismissPrivacy() {
        safelyOrNull { repo.privacySeen = true }
        _state.update { it.copy(privacySeen = true) }
    }

    fun saveToNotes(story: Story) {
        viewModelScope.launch {
            val saved = safely { repo.saveToNotes(story.item) }
            _state.update { it.copy(message = if (saved !is Outcome.Failed) "Saved to your notes in Knowledge" else "The note could not be saved. Try again.") }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private companion object {
        const val RETRY_AFTER_MS = 60_000L
    }
}
