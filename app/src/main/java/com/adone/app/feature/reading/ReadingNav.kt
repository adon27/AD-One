package com.adone.app.feature.reading

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.adone.app.core.ui.adViewModel
import com.adone.app.feature.reading.data.ReadingRepository
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.ui.NO_ARG
import com.adone.app.feature.reading.ui.ReaderScreen
import com.adone.app.feature.reading.ui.ReadingBookScreen
import com.adone.app.feature.reading.ui.ReadingCategoryScreen
import com.adone.app.feature.reading.ui.ReadingHomeScreen
import com.adone.app.feature.reading.ui.ReadingLibraryScreen
import com.adone.app.feature.reading.ui.ReadingSavedScreen
import com.adone.app.feature.reading.ui.ReadingSearchScreen
import com.adone.app.feature.reading.ui.ReadingViewModel

/** Root route of Reading Corner. Every other route of the feature starts with "reading/". */
const val READING_ROUTE = "reading"

private const val SEARCH = "$READING_ROUTE/search"
private const val SAVED = "$READING_ROUTE/saved"
private const val LIBRARY = "$READING_ROUTE/library"
private fun category(key: String) = "$READING_ROUTE/category/$key"
private fun book(id: String) = "$READING_ROUTE/book/$id"

/** Ids and keys are short words of letters and digits, so they need no escaping in a route. */
private fun reader(kind: String, arg: String, start: Int) = "$READING_ROUTE/read/$kind/${arg.ifBlank { NO_ARG }}/$start"

/**
 * All Reading Corner screens share the view model that belongs to the feature's first screen: the library
 * is then parsed once, and a card read in the reader is already ticked on the screen underneath.
 * Should the first screen ever be missing from the back stack, the screen simply keeps a view model of its own.
 */
@Composable
private fun Shared(nav: NavHostController, entry: NavBackStackEntry, content: @Composable (ReadingViewModel) -> Unit) {
    val owner: ViewModelStoreOwner = remember(entry) {
        try { nav.getBackStackEntry(READING_ROUTE) } catch (e: IllegalArgumentException) { entry }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        content(adViewModel { ReadingViewModel(ReadingRepository(it)) })
    }
}

/** Entry point of Reading Corner. Registers every route that starts with "reading". */
fun NavGraphBuilder.readingGraph(nav: NavHostController) {
    fun open(route: String) = nav.navigate(route) { launchSingleTop = true }
    val back: () -> Unit = { nav.popBackStack() }

    composable(READING_ROUTE) { entry ->
        Shared(nav, entry) { vm ->
            ReadingHomeScreen(
                vm, onBack = back,
                onRead = { kind, arg, start -> open(reader(kind, arg, start)) },
                onCategory = { open(category(it)) },
                onSearch = { open(SEARCH) },
                onSaved = { open(SAVED) },
                onBook = { open(book(it)) },
                onLibrary = { open(LIBRARY) },
            )
        }
    }
    composable("$READING_ROUTE/category/{key}", arguments = listOf(navArgument("key") { type = NavType.StringType })) { entry ->
        val key = entry.arguments?.getString("key").orEmpty()
        Shared(nav, entry) { vm -> ReadingCategoryScreen(vm, key, onBack = back, onBook = { open(book(it)) }) }
    }
    composable("$READING_ROUTE/book/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        val id = entry.arguments?.getString("id").orEmpty()
        Shared(nav, entry) { vm -> ReadingBookScreen(vm, id, onBack = back, onRead = { start -> open(reader(ReaderSets.BOOK, id, start)) }) }
    }
    composable(SEARCH) { entry ->
        Shared(nav, entry) { vm ->
            ReadingSearchScreen(
                vm, onBack = back,
                onBook = { open(book(it)) },
                onIdea = { bookId, index -> open(reader(ReaderSets.BOOK, bookId, index)) },
            )
        }
    }
    composable(LIBRARY) { entry ->
        Shared(nav, entry) { vm -> ReadingLibraryScreen(vm, onBack = back) }
    }
    composable(SAVED) { entry ->
        Shared(nav, entry) { vm -> ReadingSavedScreen(vm, onBack = back, onOpen = { index -> open(reader(ReaderSets.SAVED, NO_ARG, index)) }) }
    }
    // Full-screen reader. "start" is the page to open on; -1 means the first idea not read yet.
    composable(
        "$READING_ROUTE/read/{kind}/{arg}/{start}",
        arguments = listOf(
            navArgument("kind") { type = NavType.StringType },
            navArgument("arg") { type = NavType.StringType },
            navArgument("start") { type = NavType.IntType },
        ),
    ) { entry ->
        val kind = entry.arguments?.getString("kind").orEmpty()
        val arg = entry.arguments?.getString("arg").orEmpty()
        val start = entry.arguments?.getInt("start", -1) ?: -1
        Shared(nav, entry) { vm -> ReaderScreen(vm, kind, arg, start, onClose = back) }
    }
}
