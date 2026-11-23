package com.adone.app.feature.aichat.data

import android.content.Context
import com.adone.app.core.security.CryptoManager
import com.adone.app.feature.aichat.domain.ChatDefaults
import com.adone.app.feature.aichat.domain.Engine
import com.adone.app.feature.aichat.domain.Providers

/**
 * Settings of the AI chat, in the private preference file [PREFS].
 *
 * API keys are stored ONLY as ciphertext from the app's Keystore helper ([CryptoManager.prefs], AES-256-GCM
 * with a key that never leaves the Keystore). They are never logged, never shown after saving (the screen only
 * says a key is saved), and never travel in backups: [PREFS] is not in core/backup/ToolData.PREFS and Android
 * cloud backup is off for the whole app. "Erase all data" clears [PREFS] and deletes the Keystore key.
 */
class AiChatPrefs(context: Context, private val crypto: CryptoManager) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Which engine new chats use. On-device is the default. */
    var defaultEngine: Engine
        get() = Engine.of(prefs.getString("engine", Engine.LOCAL.key))
        set(v) { prefs.edit().putString("engine", v.key).apply() }

    var onlineNoticeSeen: Boolean
        get() = prefs.getBoolean("online_notice_seen", false)
        set(v) { prefs.edit().putBoolean("online_notice_seen", v).apply() }

    /** Downloads use Wi-Fi (unmetered networks) only unless the user turns this off. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", true)
        set(v) { prefs.edit().putBoolean("wifi_only", v).apply() }

    /** The local model the user picked for chat; null means "Main if downloaded, else Mini". */
    var preferredModel: String?
        get() = prefs.getString("preferred_model", null)
        set(v) { prefs.edit().putString("preferred_model", v).apply() }

    var providerId: String
        get() = Providers.byId(prefs.getString("provider", null)).id
        set(v) { prefs.edit().putString("provider", Providers.byId(v).id).apply() }

    fun baseUrl(provider: String): String =
        prefs.getString("base_$provider", null) ?: Providers.byId(provider).baseUrl

    fun model(provider: String): String =
        prefs.getString("model_$provider", null) ?: Providers.byId(provider).models.firstOrNull().orEmpty()

    fun saveEndpoint(provider: String, baseUrl: String, model: String) {
        prefs.edit().putString("base_$provider", baseUrl.trim()).putString("model_$provider", model.trim().take(200)).apply()
    }

    fun hasKey(provider: String): Boolean = !prefs.getString("key_$provider", null).isNullOrEmpty()

    /** The decrypted key, or "" when none is saved or it can no longer be decrypted. Keep the result short-lived. */
    fun key(provider: String): String = crypto.decryptStringOrEmpty(prefs.getString("key_$provider", null).orEmpty())

    /** Encrypts and saves [key]; an empty key removes it. Throws when the Keystore refuses (caller shows a message). */
    fun saveKey(provider: String, key: String) {
        val clean = key.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove("key_$provider").apply()
        } else {
            prefs.edit().putString("key_$provider", crypto.encryptString(clean)).apply()
        }
    }

    fun forgetKey(provider: String) {
        prefs.edit().remove("key_$provider").apply()
    }

    var lastTemperature: Double
        get() = prefs.getFloat("temp", ChatDefaults.TEMPERATURE.toFloat()).toDouble()
        set(v) { prefs.edit().putFloat("temp", v.toFloat()).apply() }

    companion object {
        const val PREFS = "aichat_prefs"
    }
}
