package com.adone.app.core.ui

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import com.adone.app.core.security.BiometricAuth.findFragmentActivity

/**
 * While this composable is in the composition the window is FLAG_SECURE:
 * no screenshots, no screen recording, blank preview in the recent-apps list.
 * Use on every screen that shows secrets (vault, locked journal).
 */
@Composable
fun SecureScreen() {
    val activity = LocalContext.current.findFragmentActivity()
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
