package com.adone.app.feature.capture

import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adone.app.AdOneApp
import com.adone.app.core.di.AppContainer
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.shortcuts.Shortcuts
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AdOneTheme
import com.adone.app.feature.capture.ui.CaptureGate
import com.adone.app.feature.capture.ui.CaptureLocked
import com.adone.app.feature.capture.ui.CaptureSheet

/**
 * What the share sheet and the quick capture sheet have in common:
 *  - they never run in safe mode or without storage (a short message, then they close);
 *  - they use the user's theme and accent;
 *  - when AD ONE's app lock is on, nothing is shown or saved until the user has confirmed it is them, and
 *    that is asked again every time the sheet comes back to the screen;
 *  - "Open" goes through the main screen's normal entry point, which applies the app lock itself.
 */
abstract class CaptureBaseActivity : FragmentActivity() {
    protected lateinit var gate: CaptureGate
        private set

    final override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        gate = ViewModelProvider(this)[CaptureGate::class.java]
        val container = try {
            if (CrashGuard.isSafeMode(this)) null else (application as? AdOneApp)?.containerOrNull
        } catch (t: Throwable) {
            null
        }
        if (container == null) {
            // Safe mode, or storage could not be set up: no feature code runs.
            close("AD ONE needs attention before it can save anything. Open the app first.")
            return
        }
        try {
            onReady(container)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "capture", "The sheet could not start: closed")
            close("That could not be opened.")
        }
    }

    /** Called once storage is known to be available and the app is not in safe mode. */
    protected abstract fun onReady(c: AppContainer)

    /** Closes the sheet, with a short message when there is something to say. Never throws. */
    protected fun close(message: String? = null) {
        if (message != null) runCatching { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
        runCatching { finish() }
    }

    protected fun open(route: String) {
        try {
            startActivity(Shortcuts.openIntent(this, route))
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "capture", "The saved item could not be opened from the sheet")
        }
        close()
    }

    private fun unlock() {
        gate.notice = null
        BiometricAuth.prompt(this, "Unlock AD ONE", "Confirm it is you") { ok, error ->
            if (ok) gate.unlocked = true else if (error != null) gate.notice = error
        }
    }

    override fun onStop() {
        super.onStop()
        // Rotation keeps the answer; leaving the screen does not.
        if (!isChangingConfigurations && ::gate.isInitialized) {
            gate.unlocked = false
            gate.autoPrompted = false
        }
    }

    /**
     * The sheet in the user's theme. [content] is composed only when [ready] and the app lock is off or has
     * been answered.
     */
    @Composable
    protected fun Sheet(c: AppContainer, title: String, icon: ImageVector, ready: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
        // Dark with blue until the settings are read, as in the main app.
        val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
        AdOneTheme(c, settings?.currencySymbol ?: "₹", settings?.themeMode ?: "dark", settings?.accent ?: "blue") {
            val s = settings
            val locked = s == null || (s.appLockEnabled && !gate.unlocked)
            LaunchedEffect(s?.appLockEnabled, gate.unlocked, ready) {
                if (ready && s != null && s.appLockEnabled && !gate.unlocked && !gate.autoPrompted) {
                    gate.autoPrompted = true
                    unlock()
                }
            }
            CaptureSheet(title, icon, onBackdropTap = { close() }) {
                when {
                    s == null -> Text("…", color = AdColors.TextDim)
                    // Opened from the lock screen: nothing happens until the phone itself has been unlocked.
                    !ready -> Text("Unlock your phone to continue.", color = AdColors.TextDim)
                    locked -> CaptureLocked(gate.notice, onUnlock = { unlock() }, onCancel = { close() })
                    else -> content()
                }
            }
        }
    }
}
