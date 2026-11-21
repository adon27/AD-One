package com.adone.app.feature.authenticator.ui

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import java.security.MessageDigest

/**
 * Same approach as the vault's clipboard helper (features do not import each other, so it is duplicated).
 *
 * Copies a secret to the clipboard marked as sensitive (hidden from the clipboard preview) and clears
 * it 30 seconds later — but only if the clipboard still holds that value.
 *
 * Android only lets the focused app read the clipboard. If AD ONE is in the background when the 30 s
 * are over, the check cannot be made, so it is repeated as soon as the app is in the foreground again.
 * Only a SHA-256 digest of the copied value is kept for the comparison, never the value itself.
 */
object AuthClipboard {
    const val CLEAR_AFTER_MS = 30_000L
    private const val FOCUS_SETTLE_MS = 600L

    private val handler = Handler(Looper.getMainLooper())
    private var pendingDigest: ByteArray? = null
    private var dueAt = 0L
    private var callbacksRegistered = false

    private fun digest(text: CharSequence): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(text.toString().toByteArray(Charsets.UTF_8))

    /** Returns false when the system clipboard is unavailable. */
    fun copy(context: Context, value: String): Boolean {
        val app = context.applicationContext
        val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("AD ONE", value)
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        try {
            clipboard.setPrimaryClip(clip)
        } catch (e: RuntimeException) {
            return false
        }
        pendingDigest = digest(value)
        dueAt = android.os.SystemClock.elapsedRealtime() + CLEAR_AFTER_MS
        registerCallbacks(app)
        handler.removeCallbacksAndMessages(this)
        handler.postDelayed({ clearIfDue(app) }, this, CLEAR_AFTER_MS)
        return true
    }

    private fun clearIfDue(app: Context) {
        val expected = pendingDigest ?: return
        if (android.os.SystemClock.elapsedRealtime() < dueAt) return
        val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return
        try {
            if (!clipboard.hasPrimaryClip()) {
                // Either already empty, or AD ONE is not focused and may not read the clipboard.
                // Writing does not need focus, so clear anyway rather than leave a secret behind.
                clipboard.clearPrimaryClip()
                pendingDigest = null
                return
            }
            val current = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text ?: return
            if (MessageDigest.isEqual(digest(current), expected)) clipboard.clearPrimaryClip()
            pendingDigest = null // readable: either cleared now or replaced by something else
        } catch (e: RuntimeException) {
            // Clipboard service refused; retried on next resume.
        }
    }

    private fun registerCallbacks(app: Context) {
        if (callbacksRegistered) return
        val application = app as? Application ?: return
        callbacksRegistered = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (pendingDigest == null) return
                // Clipboard access needs window focus, which arrives shortly after onResume.
                handler.postDelayed({ clearIfDue(application) }, this@AuthClipboard, FOCUS_SETTLE_MS)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
