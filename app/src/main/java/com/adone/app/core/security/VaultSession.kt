package com.adone.app.core.security

import android.os.SystemClock
import com.adone.app.core.backup.VaultBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Process-wide vault lock state. The vault is "unlocked" only after a successful BiometricPrompt and
 * re-locks when the app goes to the background or after [IDLE_LOCK_MS] without activity. The idle timer
 * is owned here (not by a screen) and uses the monotonic clock, so it cannot be defeated by leaving the
 * vault screen or by changing the system time. Independently of this flag the Keystore itself refuses
 * to use the vault key outside its authentication window.
 */
class VaultSession(private val crypto: CryptoManager) {
    companion object { const val IDLE_LOCK_MS = 4 * 60 * 1000L }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked
    @Volatile private var lastActivity = 0L
    private var idleJob: Job? = null

    @Synchronized
    private fun armIdleTimer() {
        idleJob?.cancel()
        idleJob = scope.launch {
            while (_unlocked.value) {
                val remaining = lastActivity + IDLE_LOCK_MS - SystemClock.elapsedRealtime()
                if (remaining <= 0) { lock(); break }
                delay(remaining)
            }
        }
    }

    fun onAuthenticated() {
        lastActivity = SystemClock.elapsedRealtime()
        _unlocked.value = true
        armIdleTimer()
    }

    fun lock() { _unlocked.value = false }
    fun touch() { if (_unlocked.value) lastActivity = SystemClock.elapsedRealtime() }

    /** Locks when idle for too long. Returns the resulting state. */
    fun checkIdle(): Boolean {
        if (_unlocked.value && SystemClock.elapsedRealtime() - lastActivity > IDLE_LOCK_MS) lock()
        return _unlocked.value
    }

    fun isDeviceSecure(): Boolean = crypto.isDeviceSecure()

    /** @throws AuthRequiredException when the key's authentication window has expired. */
    fun encrypt(plain: String): String = crypto.encrypt(plain.toByteArray(Charsets.UTF_8)).also { touch() }
    fun decrypt(cipher: String): String = String(crypto.decrypt(cipher), Charsets.UTF_8).also { touch() }

    /** Bridge for backup/sync, or null while the vault is locked (vault rows are then left out). */
    fun bridgeOrNull(): VaultBridge? = if (checkIdle()) VaultBridge(decrypt = ::decrypt, encrypt = ::encrypt) else null
}
