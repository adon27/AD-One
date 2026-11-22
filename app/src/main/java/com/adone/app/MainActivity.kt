package com.adone.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.adone.app.core.datastore.Settings
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.resilience.DIAGNOSTICS_ROUTE
import com.adone.app.core.resilience.DiagnosticsScreen
import com.adone.app.core.resilience.FaultInjector
import com.adone.app.core.resilience.RecoveryBanner
import com.adone.app.core.resilience.SafeModeScreen
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AdOneTheme
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.Routes
import com.adone.app.feature.featureGraphs
import com.adone.app.feature.home.HomeShell
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : FragmentActivity() {
    /** Route requested by a notification tap; consumed by the NavHost. */
    private val pendingRoute = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as AdOneApp
        if (savedInstanceState == null) pendingRoute.value = intent?.getStringExtra(Notifier.EXTRA_ROUTE)

        val container = app.containerOrNull
        if (container == null || CrashGuard.isSafeMode(this)) {
            // Safe mode: no database, settings or feature code on screen.
            setContent {
                androidx.compose.material3.MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                    Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) { SafeModeScreen(storageAvailable = container != null) }
                }
            }
            return
        }
        if (savedInstanceState == null) FaultInjector.fire(this, intent?.getStringExtra("adone.fault"))

        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AdOneTheme(container, settings?.currencySymbol ?: "₹", settings?.themeMode ?: "dark", settings?.accent ?: "blue") {
                Box(
                    Modifier.fillMaxSize().background(AdColors.Black).semantics { testTagsAsResourceId = true }
                ) {
                    val s = settings
                    if (s != null) AppRoot(app, s)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(Notifier.EXTRA_ROUTE)?.let { pendingRoute.value = it }
        FaultInjector.fire(this, intent.getStringExtra("adone.fault"))
    }

    /** The date this activity instance was created for; screens compute "today" once per instance. */
    private var createdDay = com.adone.app.core.util.Dates.today()

    override fun onResume() {
        super.onResume()
        // Crossing midnight (or a date/time-zone change) while the app was open or in the background:
        // start a fresh instance so no screen keeps acting on yesterday's date.
        if (com.adone.app.core.util.Dates.today() != createdDay) {
            val restart = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            finish()
            startActivity(restart)
        }
    }

    /**
     * Lock state held in a ViewModel: it survives rotation (no second prompt, nothing lost) but not process
     * death, so a cold start always fails closed.
     */
    class LockState : androidx.lifecycle.ViewModel() {
        var locked by mutableStateOf<Boolean?>(null)
    }

    @Composable
    private fun AppRoot(app: AdOneApp, settings: Settings) {
        val lock: LockState = androidx.lifecycle.viewmodel.compose.viewModel()
        // Locked on cold start when the app lock is on; re-locked after the configured time in the background.
        if (lock.locked == null) lock.locked = settings.appLockEnabled
        val locked = lock.locked == true
        androidx.lifecycle.compose.LifecycleResumeEffect(settings.appLockEnabled, settings.lockTimeoutSeconds) {
            val since = app.backgroundedAt.value
            // Monotonic clock: changing the system time cannot keep the app unlocked.
            val away = android.os.SystemClock.elapsedRealtime() - since
            if (settings.appLockEnabled && since > 0 && (away < 0 || away >= settings.lockTimeoutSeconds * 1000L)) lock.locked = true
            app.backgroundedAt.value = 0
            onPauseOrDispose { }
        }
        LaunchedEffect(settings.appLockEnabled) {
            if (!settings.appLockEnabled) lock.locked = false
            // With the app lock on, keep the last screen out of the recent-apps preview.
            setRecentsScreenshotEnabled(!settings.appLockEnabled)
        }

        // The navigation controller and tab live above the lock, so unlocking returns to the same place.
        val nav = rememberNavController()
        FaultInjector.checkComposition(LocalContext.current)
        // Lets diagnostics say which screen a problem happened on (the route name only).
        androidx.compose.runtime.DisposableEffect(nav) {
            val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, destination, _ -> CrashGuard.currentRoute = destination.route ?: "home" }
            nav.addOnDestinationChangedListener(listener)
            onDispose { nav.removeOnDestinationChangedListener(listener) }
        }
        var homeTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
        if (locked) {
            LockScreen(onUnlocked = { lock.locked = false })
        } else {
            val route by pendingRoute.collectAsStateWithLifecycle()
            LaunchedEffect(route) {
                val r = route ?: return@LaunchedEffect
                pendingRoute.value = null
                when {
                    r == Routes.DASHBOARD -> { homeTab = 0; nav.popBackStack(Routes.HOME, inclusive = false) }
                    r == Routes.SETTINGS -> { homeTab = 4; nav.popBackStack(Routes.HOME, inclusive = false) }
                    r == Routes.TOOLS -> { homeTab = 2; nav.popBackStack(Routes.HOME, inclusive = false) }
                    MODULES.any { it.route == r } || com.adone.app.core.ui.TOOLS.any { it.route == r } -> nav.navigate(r) { launchSingleTop = true }
                }
            }
            AppNavHost(nav, homeTab) { homeTab = it }
            RecoveryBanner(onDetails = { nav.navigate(DIAGNOSTICS_ROUTE) { launchSingleTop = true } })
        }
    }
    @Composable
    private fun AppNavHost(nav: NavHostController, homeTab: Int, onHomeTab: (Int) -> Unit) {
        // A screen opened from the home tabs slides in from the right over a fading home; Back reverses it.
        // With animations switched off on the phone, screens simply swap.
        val still = com.adone.app.core.ui.rememberReducedMotion()
        val ms = if (still) 0 else com.adone.app.core.ui.Motion.STANDARD
        NavHost(
            navController = nav, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize(),
            enterTransition = { androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(ms)) { it / 5 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(ms)) },
            exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(ms / 2)) },
            popEnterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(ms)) },
            popExitTransition = { androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(ms)) { it / 5 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(ms)) },
        ) {
            composable(Routes.HOME) { HomeShell(nav, homeTab, onHomeTab) }
            featureGraphs(nav)
            composable(com.adone.app.core.shortcuts.SHORTCUTS_ROUTE) { com.adone.app.core.shortcuts.ShortcutsScreen(onBack = { nav.popBackStack() }) }
            composable(com.adone.app.feature.settings.ABOUT_ROUTE) { com.adone.app.feature.settings.AboutScreen(onBack = { nav.popBackStack() }) }
            composable(DIAGNOSTICS_ROUTE) { DiagnosticsScreen(onBack = { nav.popBackStack() }) }
        }
    }

    @Composable
    private fun LockScreen(onUnlocked: () -> Unit) {
        val context = LocalContext.current
        var error by remember { mutableStateOf<String?>(null) }
        fun ask() = BiometricAuth.prompt(context, "Unlock AD ONE", "Confirm it is you") { ok, err ->
            if (ok) onUnlocked() else error = err
        }
        LaunchedEffect(Unit) { ask() }
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(64.dp))
            Spacer(Modifier.height(16.dp))
            Text("AD ONE is locked", style = MaterialTheme.typography.headlineSmall, color = AdColors.Text)
            Spacer(Modifier.height(8.dp))
            Text(
                error ?: "Authenticate to continue", color = if (error != null) AdColors.Bad else AdColors.TextDim,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = { ask() }, modifier = Modifier.testTag("unlock_button")) { Text("Unlock") }
        }
    }
}
