package com.adone.app.core.security

import com.adone.app.core.backup.VaultBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Process-wide vault lock state. The vault is "unlocked" only after a successful BiometricPrompt and
 * re-locks when the app goes to the background or after [IDLE_LOCK_MS] without activity. Independently
 * of this flag the Keystore itself refuses to use the vault key outside its authentication window.
 */
class VaultSession(private val crypto: CryptoManager) {
    companion object { const val IDLE_LOCK_MS = 4 * 60 * 1000L }

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked
    private var lastActivity = 0L

    fun onAuthenticated() { lastActivity = System.currentTimeMillis(); _unlocked.value = true }
    fun lock() { _unlocked.value = false }
    fun touch() { if (_unlocked.value) lastActivity = System.currentTimeMillis() }

    /** Locks when idle for too long. Returns the resulting state. */
    fun checkIdle(): Boolean {
        if (_unlocked.value && System.currentTimeMillis() - lastActivity > IDLE_LOCK_MS) lock()
        return _unlocked.value
    }

    fun isDeviceSecure(): Boolean = crypto.isDeviceSecure()

    /** @throws AuthRequiredException when the key's authentication window has expired. */
    fun encrypt(plain: String): String = crypto.encrypt(plain.toByteArray(Charsets.UTF_8)).also { touch() }
    fun decrypt(cipher: String): String = String(crypto.decrypt(cipher), Charsets.UTF_8).also { touch() }

    /** Bridge for backup/sync, or null while the vault is locked (vault rows are then left out). */
    fun bridgeOrNull(): VaultBridge? = if (checkIdle()) VaultBridge(decrypt = ::decrypt, encrypt = ::encrypt) else null
}
