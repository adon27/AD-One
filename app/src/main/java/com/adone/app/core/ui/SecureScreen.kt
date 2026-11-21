package com.adone.app.core.ui

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import com.adone.app.core.security.BiometricAuth.findFragmentActivity

/**
 * Number of composables currently requiring a secure window. During a navigation transition the entering
 * screen's effect runs before the leaving screen's dispose, so the flag must only be cleared at zero.
 * Touched on the main thread only.
 */
private var secureCount = 0

/**
 * While this composable is in the composition the window is FLAG_SECURE:
 * no screenshots, no screen recording, blank preview in the recent-apps list.
 * Use on every screen that shows secrets (vault, locked journal).
 */
@Composable
fun SecureScreen() {
    val activity = LocalContext.current.findFragmentActivity()
    DisposableEffect(activity) {
        if (secureCount++ == 0) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (--secureCount <= 0) {
                secureCount = 0
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}
