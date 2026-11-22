package com.adone.app.feature.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.adone.app.core.ui.enterStagger
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.feature.dashboard.DashboardScreen
import com.adone.app.feature.search.SearchScreen
import com.adone.app.feature.settings.SettingsScreen

private data class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val TABS = listOf(
    Tab("Dashboard", Icons.Filled.Home),
    Tab("Modules", Icons.Filled.Apps),
    Tab("Tools", Icons.Filled.Construction),
    Tab("Search", Icons.Filled.Search),
    Tab("Settings", Icons.Filled.Settings),
)

/** The four top-level tabs. Feature modules are pushed on top of this shell. */
@Composable
fun HomeShell(nav: NavHostController, tab: Int, onTab: (Int) -> Unit) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        // Reminders are useless without notifications: ask once on first open (the system remembers a denial).
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(context)) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    Scaffold(
        containerColor = AdColors.Black,
        bottomBar = {
            NavigationBar(containerColor = AdColors.Black, tonalElevation = androidx.compose.ui.unit.Dp.Hairline) {
                TABS.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { onTab(i) },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AdColors.Black, selectedTextColor = AdColors.Blue,
                            indicatorColor = AdColors.Blue, unselectedIconColor = AdColors.TextDim,
                            unselectedTextColor = AdColors.TextDim,
                        ),
                        modifier = Modifier.testTag("tab_${t.label}"),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            // Tabs cross-fade with a small sideways move in the direction of travel.
            val still = com.adone.app.core.ui.rememberReducedMotion()
            androidx.compose.animation.AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val ms = if (still) 0 else com.adone.app.core.ui.Motion.STANDARD
                    val dir = if (targetState > initialState) 1 else -1
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(ms)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(ms)) { dir * it / 12 })
                        .togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(ms / 2)))
                },
                label = "tab",
            ) { shown ->
                when (shown) {
                    0 -> DashboardScreen(nav, onOpenTools = { onTab(2) })
                    1 -> ModulesScreen(nav)
                    2 -> ToolsScreen(nav)
                    3 -> SearchScreen(nav)
                    else -> SettingsScreen(nav)
                }
            }
        }
    }
}

@Composable
private fun ModulesScreen(nav: NavHostController) {
    val pinContext = androidx.compose.ui.platform.LocalContext.current
    ScreenScaffold(title = "Modules") { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(MODULES, key = { _, it -> it.route }) { index, m ->
                AdCard(onClick = { nav.navigate(m.route) { launchSingleTop = true } }, onLongClick = { com.adone.app.core.shortcuts.Shortcuts.pin(pinContext, m.route) }, onLongClickLabel = "Add to home screen", modifier = Modifier.enterStagger(index, "modules").testTag("module_${m.route}")) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(AdColors.Blue.copy(alpha = 0.14f)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Icon(m.icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(24.dp))
                    }
                    Text(m.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(m.tagline, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
