package com.adone.app.core.security

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Thrown when an auth-bound key is used outside its authentication window: the UI must re-prompt. */
class AuthRequiredException : Exception("Authentication required")

/** Thrown when the lock screen was removed/reset and the Keystore destroyed the key. Data under it is unrecoverable. */
class KeyInvalidatedException : Exception("The encryption key was invalidated by a lock screen change")

/**
 * AES-256-GCM with non-exportable keys in the Android Keystore.
 * Output format: Base64( iv(12) || ciphertext+tag ).
 *
 * @param authBound when true the key can only be used for [AUTH_WINDOW_SECONDS] after the user
 *   authenticated with a strong biometric or the device credential (used for the vault).
 */
class CryptoManager(
    private val context: Context,
    private val alias: String,
    private val authBound: Boolean,
) {
    companion object {
        const val AUTH_WINDOW_SECONDS = 300
        private const val STORE = "AndroidKeyStore"
        private const val TRANSFORM = "AES/GCM/NoPadding"

        fun vault(context: Context) = CryptoManager(context, "adone_vault_key", authBound = true)
        fun prefs(context: Context) = CryptoManager(context, "adone_prefs_key", authBound = false)
    }

    /** An auth-bound key can only be created when the device has a secure lock screen. */
    fun isDeviceSecure(): Boolean =
        context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    fun hasKey(): Boolean = KeyStore.getInstance(STORE).apply { load(null) }.containsAlias(alias)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply {
                if (authBound) {
                    setUserAuthenticationRequired(true)
                    setUserAuthenticationParameters(
                        AUTH_WINDOW_SECONDS,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                    )
                    setInvalidatedByBiometricEnrollment(false)
                }
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec) }.generateKey()
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: UserNotAuthenticatedException) {
        throw AuthRequiredException()
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw KeyInvalidatedException()
    }

    fun encrypt(plain: ByteArray): String = guarded {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(plain)
        Base64.encodeToString(cipher.iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String): ByteArray = guarded {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        require(raw.size > 12 + 16) { "Ciphertext too short" }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        cipher.doFinal(raw, 12, raw.size - 12)
    }

    fun encryptString(plain: String): String = if (plain.isEmpty()) "" else encrypt(plain.toByteArray(Charsets.UTF_8))

    /** Returns "" when the value is empty or can no longer be decrypted (e.g. after a restore onto a new device). */
    fun decryptStringOrEmpty(encoded: String): String = if (encoded.isEmpty()) "" else try {
        String(decrypt(encoded), Charsets.UTF_8)
    } catch (e: Exception) {
        ""
    }

    /** Destroys the key. Everything encrypted under it becomes unreadable. */
    fun deleteKey() {
        KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(alias)
    }
}
