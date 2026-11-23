package com.adone.app.feature.faith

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
import com.adone.app.feature.faith.ui.BibleChaptersScreen
import com.adone.app.feature.faith.ui.BibleHomeScreen
import com.adone.app.feature.faith.ui.BibleMarksScreen
import com.adone.app.feature.faith.ui.BibleReaderScreen
import com.adone.app.feature.faith.ui.BibleSearchScreen
import com.adone.app.feature.faith.ui.FaithHomeScreen
import com.adone.app.feature.faith.ui.FaithPlansScreen
import com.adone.app.feature.faith.ui.FaithSettingsScreen
import com.adone.app.feature.faith.ui.FaithViewModel
import com.adone.app.feature.faith.ui.PrayerScreen
import com.adone.app.feature.faith.ui.PrayersScreen
import com.adone.app.feature.faith.ui.RosaryScreen
import com.adone.app.feature.faith.ui.SaintScreen
import com.adone.app.feature.faith.ui.SaintsScreen

/** Root route of Faith. Every other route of the feature starts with "faith/". Also the `sourceModule` of its reminder. */
const val FAITH_ROUTE = "faith"

internal object FaithRoutes {
    const val BIBLE = "$FAITH_ROUTE/bible"
    const val SEARCH = "$FAITH_ROUTE/bible/search"
    const val MARKS = "$FAITH_ROUTE/bible/marks"
    const val PLANS = "$FAITH_ROUTE/plans"
    const val PRAYERS = "$FAITH_ROUTE/prayers"
    const val ROSARY = "$FAITH_ROUTE/rosary"
    const val SAINTS = "$FAITH_ROUTE/saints"
    const val SETTINGS = "$FAITH_ROUTE/settings"

    fun book(code: String) = "$FAITH_ROUTE/bible/book/$code"

    /** [verse] 0 opens the chapter at the top. Codes are three letters or digits, so no escaping is needed. */
    fun read(code: String, chapter: Int, verse: Int) = "$FAITH_ROUTE/bible/read/$code/$chapter/$verse"
    fun prayer(id: String) = "$FAITH_ROUTE/prayer/$id"
    fun saint(day: String, id: String) = "$FAITH_ROUTE/saint/$day/$id"
}

/** Every Faith screen shares the view model of the first screen, so content is parsed once. */
@Composable
private fun Shared(nav: NavHostController, entry: NavBackStackEntry, content: @Composable (FaithViewModel) -> Unit) {
    val owner: ViewModelStoreOwner = remember(entry) {
        try { nav.getBackStackEntry(FAITH_ROUTE) } catch (e: IllegalArgumentException) { entry }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        content(adViewModel { FaithViewModel(it) })
    }
}

/** Entry point of Faith. Registers every route that starts with "faith". */
fun NavGraphBuilder.faithGraph(nav: NavHostController) {
    fun open(route: String) = nav.navigate(route) { launchSingleTop = true }
    val back: () -> Unit = { nav.popBackStack() }
    val read: (String, Int, Int) -> Unit = { code, chapter, verse -> open(FaithRoutes.read(code, chapter, verse)) }

    composable(FAITH_ROUTE) { entry ->
        Shared(nav, entry) { vm ->
            FaithHomeScreen(
                vm, onBack = back,
                onBible = { open(FaithRoutes.BIBLE) }, onPrayers = { open(FaithRoutes.PRAYERS) }, onRosary = { open(FaithRoutes.ROSARY) },
                onPlans = { open(FaithRoutes.PLANS) }, onSaints = { open(FaithRoutes.SAINTS) },
                onSaint = { day, id -> open(FaithRoutes.saint(day, id)) }, onSettings = { open(FaithRoutes.SETTINGS) }, onRead = read,
            )
        }
    }
    composable(FaithRoutes.BIBLE) { entry ->
        Shared(nav, entry) { vm ->
            BibleHomeScreen(
                vm, onBack = back, onBook = { open(FaithRoutes.book(it)) }, onRead = read,
                onSearch = { open(FaithRoutes.SEARCH) }, onMarks = { open(FaithRoutes.MARKS) }, onPlans = { open(FaithRoutes.PLANS) },
            )
        }
    }
    composable(FaithRoutes.SEARCH) { entry -> Shared(nav, entry) { vm -> BibleSearchScreen(vm, onBack = back, onRead = read) } }
    composable(FaithRoutes.MARKS) { entry -> Shared(nav, entry) { vm -> BibleMarksScreen(vm, onBack = back, onRead = read) } }
    composable("$FAITH_ROUTE/bible/book/{code}", arguments = listOf(navArgument("code") { type = NavType.StringType })) { entry ->
        val code = entry.arguments?.getString("code").orEmpty().uppercase()
        Shared(nav, entry) { vm -> BibleChaptersScreen(vm, code, onBack = back, onChapter = { open(FaithRoutes.read(code, it, 0)) }) }
    }
    composable(
        "$FAITH_ROUTE/bible/read/{code}/{chapter}/{verse}",
        arguments = listOf(
            navArgument("code") { type = NavType.StringType },
            navArgument("chapter") { type = NavType.IntType },
            navArgument("verse") { type = NavType.IntType },
        ),
    ) { entry ->
        val code = entry.arguments?.getString("code").orEmpty().uppercase()
        val chapter = entry.arguments?.getInt("chapter", 1) ?: 1
        val verse = entry.arguments?.getInt("verse", 0) ?: 0
        Shared(nav, entry) { vm -> BibleReaderScreen(vm, code, chapter, verse, onBack = back) }
    }
    composable(FaithRoutes.PLANS) { entry -> Shared(nav, entry) { vm -> FaithPlansScreen(vm, onBack = back, onRead = read) } }
    composable(FaithRoutes.PRAYERS) { entry ->
        Shared(nav, entry) { vm -> PrayersScreen(vm, onBack = back, onPrayer = { open(FaithRoutes.prayer(it)) }, onRosary = { open(FaithRoutes.ROSARY) }) }
    }
    composable("$FAITH_ROUTE/prayer/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
        val id = entry.arguments?.getString("id").orEmpty()
        Shared(nav, entry) { vm -> PrayerScreen(vm, id, onBack = back) }
    }
    composable(FaithRoutes.ROSARY) { entry -> Shared(nav, entry) { vm -> RosaryScreen(vm, onBack = back) } }
    composable(FaithRoutes.SAINTS) { entry ->
        Shared(nav, entry) { vm -> SaintsScreen(vm, onBack = back, onSaint = { day, id -> open(FaithRoutes.saint(day, id)) }) }
    }
    composable(
        "$FAITH_ROUTE/saint/{day}/{id}",
        arguments = listOf(navArgument("day") { type = NavType.StringType }, navArgument("id") { type = NavType.StringType }),
    ) { entry ->
        val day = entry.arguments?.getString("day").orEmpty()
        val id = entry.arguments?.getString("id").orEmpty()
        Shared(nav, entry) { vm -> SaintScreen(vm, day, id, onBack = back, onSaint = { d, i -> open(FaithRoutes.saint(d, i)) }) }
    }
    composable(FaithRoutes.SETTINGS) { entry -> Shared(nav, entry) { vm -> FaithSettingsScreen(vm, onBack = back) } }
}
