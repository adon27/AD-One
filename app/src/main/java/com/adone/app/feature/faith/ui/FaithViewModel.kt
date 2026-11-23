package com.adone.app.feature.faith.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.faith.data.FaithContent
import com.adone.app.feature.faith.data.FaithReminder
import com.adone.app.feature.faith.data.FaithStore
import com.adone.app.feature.faith.domain.BibleBook
import com.adone.app.feature.faith.domain.BibleIndex
import com.adone.app.feature.faith.domain.BibleSearch
import com.adone.app.feature.faith.domain.Chapters
import com.adone.app.feature.faith.domain.FaithState
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.Lectionary
import com.adone.app.feature.faith.domain.Mark
import com.adone.app.feature.faith.domain.Passage
import com.adone.app.feature.faith.domain.Passages
import com.adone.app.feature.faith.domain.Plans
import com.adone.app.feature.faith.domain.PrayerBook
import com.adone.app.feature.faith.domain.RefParser
import com.adone.app.feature.faith.domain.RosaryData
import com.adone.app.feature.faith.domain.RosaryPlace
import com.adone.app.feature.faith.domain.SaintBook
import com.adone.app.feature.faith.domain.SearchResult
import com.adone.app.feature.faith.domain.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FaithUi(
    val loading: Boolean = true,
    /** The local day (epoch day) the screens are showing "today" for. */
    val today: Long = 0,
    val user: FaithState = FaithState(),
    /** Null for each of these means the content file is not installed (or has nothing usable in it). */
    val lectionary: Lectionary? = null,
    val prayers: PrayerBook? = null,
    val rosary: RosaryData? = null,
    val saints: SaintBook? = null,
    /** Installed translations by key. */
    val indexes: Map<String, BibleIndex> = emptyMap(),
    /** One-off note for a snackbar. */
    val message: String? = null,
) {
    val lang: Lang get() = user.lang

    /** The chosen translation when it is installed, else whichever one is. */
    val translation: String get() = if (user.translation in indexes) user.translation else indexes.keys.firstOrNull() ?: user.translation
    val index: BibleIndex? get() = indexes[translation]
    val bibleInstalled: Boolean get() = indexes.isNotEmpty()

    /** The book's name in the chosen language; the code itself when no translation is installed. */
    fun bookName(code: String): String = (index?.book(code) ?: indexes.values.firstNotNullOfOrNull { it.book(code) })?.title(user.lang) ?: code

    /** Always the English name: used next to English Bible text (copy, share). */
    fun bookNameEn(code: String): String = (index?.book(code) ?: indexes.values.firstNotNullOfOrNull { it.book(code) })?.name ?: code
}

enum class SearchScope(val label: String) { ALL("Whole Bible"), OT("Old Testament"), NT("New Testament") }

data class SearchUi(
    val query: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val running: Boolean = false,
    /** Null until a search has finished for the current query. */
    val result: SearchResult? = null,
)

/** One instance serves every Faith screen (it is scoped to the feature's first screen). */
class FaithViewModel(private val c: AppContainer, private val day: () -> Long = { Dates.today() }) : ViewModel() {
    private val context get() = c.appContext
    private val _state = MutableStateFlow(FaithUi(today = day()))
    val state: StateFlow<FaithUi> = _state.asStateFlow()

    private val _search = MutableStateFlow(SearchUi())
    val search: StateFlow<SearchUi> = _search.asStateFlow()
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            val user = safelyOrNull { FaithStore.store.read(context) } ?: FaithState()
            val indexes = safelyOrNull { FaithContent.indexes(context) }.orEmpty()
            val lectionary = safelyOrNull { FaithContent.lectionary(context) }
            val prayers = safelyOrNull { FaithContent.prayers(context) }
            val rosary = safelyOrNull { FaithContent.rosary(context) }
            val saints = safelyOrNull { FaithContent.saints(context) }
            _state.update { it.copy(loading = false, user = user, indexes = indexes, lectionary = lectionary, prayers = prayers, rosary = rosary, saints = saints, today = day()) }
            FaithStore.store.observe(context).collect { latest -> _state.update { it.copy(user = latest) } }
        }
    }

    /** Call when a screen comes into view: after midnight "today" is another day. */
    fun refreshDay() {
        val today = day()
        if (today != _state.value.today) _state.update { it.copy(today = today) }
    }

    fun say(text: String) = _state.update { it.copy(message = text) }

    /** Clears [text] once it has been shown; a newer message that replaced it meanwhile is left alone. */
    fun messageShown(text: String) = _state.update { if (it.message == text) it.copy(message = null) else it }

    private fun save(change: (FaithState) -> FaithState) {
        viewModelScope.launch {
            if (safelyOrNull { FaithStore.store.update(context, change) } == null) say("That could not be saved. Please try again.")
        }
    }

    // ── Settings ──

    fun setLang(lang: Lang) = save { if (it.lang == lang) it else it.copy(lang = lang) }
    fun setPrayerLang(lang: Lang) = save { s -> (if (lang == Lang.ML) Lang.ML else Lang.EN).let { if (s.prayerLang == it) s else s.copy(prayerLang = it) } }
    fun setTranslation(key: String) = save { if (it.translation == key || key !in Translations.keys) it else it.copy(translation = key) }
    fun changeTextSize(by: Int) = save { s -> (s.textSize + by).coerceIn(0, FaithState.MAX_SIZE).let { if (it == s.textSize) s else s.copy(textSize = it) } }

    fun setReminder(minuteOfDay: Int) {
        val minute = if (minuteOfDay in 0..1439) minuteOfDay else -1
        viewModelScope.launch {
            if (safelyOrNull { FaithReminder.apply(c, minute) } == null) { say("The reminder could not be set."); return@launch }
            safelyOrNull { FaithStore.store.update(context) { if (it.reminderMinute == minute) it else it.copy(reminderMinute = minute) } }
        }
    }

    // ── Bible ──

    /** The chapters of one book in the translation in use; null when the book is not installed. */
    suspend fun chapters(code: String, translation: String = _state.value.translation): Chapters? =
        safelyOrNull { FaithContent.chapters(context, translation, code) }

    /**
     * The verses a reference points at, from the translation in use. The reference is in Hebrew Psalm numbering
     * (lectionary, Rosary, verse for today) and is mapped to the Vulgate numbering of the bundled Bibles. Never throws.
     */
    suspend fun passage(ref: String, translation: String = _state.value.translation): Passage {
        val parsed = RefParser.parse(ref)
        if (parsed.spans.isEmpty()) return Passage.EMPTY
        return withContext(Dispatchers.Default) {
            safelyOrNull { Passages.assembleHebrew(parsed.spans) { code -> FaithContent.chapters(context, translation, code) } } ?: Passage.EMPTY
        }
    }

    /** Remembers the place for "Continue reading". */
    fun opened(code: String, chapter: Int) = save { if (it.lastBook == code && it.lastChapter == chapter) it else it.copy(lastBook = code, lastChapter = chapter) }

    fun changeMarks(code: String, chapter: Int, verses: IntRange, change: (Mark) -> Mark) {
        val now = System.currentTimeMillis()
        save { it.withMarks(code, chapter, verses, now, change) }
    }

    fun removeMark(code: String, chapter: Int, verse: Int) = changeMarks(code, chapter, verse..verse) { Mark() }

    fun togglePlanDay(planId: String, dayIndex: Int) {
        val today = day()
        save { s -> s.copy(plans = s.plans + (planId to Plans.toggle(s.plan(planId), dayIndex, today))) }
    }

    fun restartPlan(planId: String) = save { s -> if (planId in s.plans) s.copy(plans = s.plans - planId) else s }

    // ── Search ──

    fun setSearch(query: String, scope: SearchScope = _search.value.scope) {
        val q = query.take(80)
        val before = _search.value
        if (q == before.query && scope == before.scope) return
        searchJob?.cancel()
        val terms = BibleSearch.terms(q)
        _search.value = SearchUi(q, scope, running = terms.isNotEmpty(), result = null)
        if (terms.isEmpty()) return
        val ui = _state.value
        val index = ui.index ?: run { _search.update { it.copy(running = false, result = SearchResult.EMPTY) }; return }
        val translation = ui.translation
        val books: List<BibleBook> = when (scope) {
            SearchScope.ALL -> index.books
            SearchScope.OT -> index.oldTestament
            SearchScope.NT -> index.newTestament
        }
        searchJob = viewModelScope.launch {
            delay(350) // typing: wait for a pause
            val result = withContext(Dispatchers.Default) {
                safelyOrNull {
                    BibleSearch.run(books, q) { code ->
                        coroutineContext.ensureActive()
                        // The book already open in the reader is taken from the cache; nothing is added to it.
                        FaithContent.chapters(context, translation, code, keep = false)
                    }
                } ?: SearchResult.EMPTY
            }
            _search.update { if (it.query == q && it.scope == scope) it.copy(running = false, result = result) else it }
        }
    }

    // ── Prayers and Rosary ──

    fun toggleFavourite(prayerId: String) = save { s ->
        when {
            prayerId in s.favourites -> s.copy(favourites = s.favourites - prayerId)
            s.favourites.size >= FaithState.MAX_FAVOURITES -> s
            else -> s.copy(favourites = s.favourites + prayerId)
        }
    }

    fun toggleSaintFavourite(saintId: String) = save { s ->
        when {
            saintId in s.saintFavourites -> s.copy(saintFavourites = s.saintFavourites - saintId)
            s.saintFavourites.size >= FaithState.MAX_FAVOURITES -> s
            else -> s.copy(saintFavourites = s.saintFavourites + saintId)
        }
    }

    fun setRosaryPlace(setId: String, index: Int) {
        val today = day()
        save { s -> RosaryPlace(setId, index.coerceAtLeast(0), today).let { if (s.rosary == it) s else s.copy(rosary = it) } }
    }
}
