package com.adone.app.feature.vault.data

import com.adone.app.core.database.dao.VaultItemDao
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.core.di.AppContainer
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.security.VaultSession
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultPayloadCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Vault storage. Rows hold only the category in plaintext; everything else is one encrypted JSON payload.
 * Encrypt / decrypt may throw `AuthRequiredException` or `KeyInvalidatedException` — callers must handle both.
 */
class VaultRepository(
    private val dao: VaultItemDao,
    private val session: VaultSession,
    private val crypto: CryptoManager,
) {
    constructor(c: AppContainer) : this(c.db.vaultItemDao(), c.vaultSession, c.vaultCrypto)

    val unlocked: StateFlow<Boolean> get() = session.unlocked

    fun isDeviceSecure(): Boolean = try {
        session.isDeviceSecure()
    } catch (e: Exception) {
        false
    }

    fun onAuthenticated() = session.onAuthenticated()
    fun lock() = session.lock()
    fun touch() = session.touch()
    fun checkIdle(): Boolean = session.checkIdle()

    fun observeItems(): Flow<List<VaultItem>> = dao.observeAll()

    /** Returns null when the decrypted text is not a valid payload. */
    suspend fun decrypt(item: VaultItem): VaultPayload? = withContext(Dispatchers.Default) {
        VaultPayloadCodec.decodeOrNull(session.decrypt(item.cipher))
    }

    /** Encrypts [payload] and creates the item, or replaces the content of item [id] when it exists. */
    suspend fun save(id: String?, category: String, payload: VaultPayload) {
        val cipher = withContext(Dispatchers.Default) { session.encrypt(VaultPayloadCodec.encode(category, payload)) }
        val existing = id?.let { dao.get(it) }
        val item = existing?.copy(category = category, cipher = cipher)
            ?: if (id != null) VaultItem(id = id, category = category, cipher = cipher) else VaultItem(category = category, cipher = cipher)
        dao.save(item)
    }

    suspend fun delete(id: String) = dao.softDelete(id)

    /** Removes the unreadable local rows (no tombstones: other devices keep their copies) and destroys the Keystore key; a fresh key is created on the next save. */
    suspend fun reset() {
        dao.hardDeleteAllLocal()
        withContext(Dispatchers.Default) { crypto.deleteKey() }
        session.lock()
    }
}
