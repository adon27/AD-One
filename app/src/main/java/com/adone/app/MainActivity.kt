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

        setContent {
            val settings by app.container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AdOneTheme(app.container, settings?.currencySymbol ?: "₹") {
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
    }

    @Composable
    private fun AppRoot(app: AdOneApp, settings: Settings) {
        // Locked on cold start when the app lock is on; re-locked after the configured time in the background.
        var locked by remember { mutableStateOf(settings.appLockEnabled) }
        val backgroundedAt by app.backgroundedAt.collectAsStateWithLifecycle()
        androidx.lifecycle.compose.LifecycleResumeEffect(settings.appLockEnabled, settings.lockTimeoutSeconds) {
            val since = app.backgroundedAt.value
            if (settings.appLockEnabled && since > 0 &&
                System.currentTimeMillis() - since >= settings.lockTimeoutSeconds * 1000L
            ) locked = true
            app.backgroundedAt.value = 0
            onPauseOrDispose { }
        }
        LaunchedEffect(settings.appLockEnabled) { if (!settings.appLockEnabled) locked = false }
        @Suppress("UNUSED_EXPRESSION") backgroundedAt

        if (locked) {
            LockScreen(onUnlocked = { locked = false })
        } else {
            val nav = rememberNavController()
            val route by pendingRoute.collectAsStateWithLifecycle()
            var homeTab by remember { mutableStateOf(0) }
            LaunchedEffect(route) {
                val r = route ?: return@LaunchedEffect
                pendingRoute.value = null
                when {
                    r == Routes.DASHBOARD -> { homeTab = 0; nav.popBackStack(Routes.HOME, inclusive = false) }
                    r == Routes.SETTINGS -> { homeTab = 3; nav.popBackStack(Routes.HOME, inclusive = false) }
                    MODULES.any { it.route == r } -> nav.navigate(r) { launchSingleTop = true }
                }
            }
            AppNavHost(nav, homeTab) { homeTab = it }
        }
    }

    @Composable
    private fun AppNavHost(nav: NavHostController, homeTab: Int, onHomeTab: (Int) -> Unit) {
        NavHost(navController = nav, startDestination = Routes.HOME, modifier = Modifier.fillMaxSize()) {
            composable(Routes.HOME) { HomeShell(nav, homeTab, onHomeTab) }
            featureGraphs(nav)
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
