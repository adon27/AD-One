package com.adone.app.feature.vault.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.adone.app.core.database.dao.VaultItemDao
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.core.di.AppContainer
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.security.VaultSession
import com.adone.app.feature.vault.domain.ImportItem
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultPayloadCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Vault storage. Rows hold only the category in plaintext; everything else is one encrypted JSON payload.
 * Encrypt / decrypt may throw `AuthRequiredException` or `KeyInvalidatedException` — callers must handle both.
 *
 * Import and export files are read into / written from memory only; nothing is copied into app storage.
 */
class VaultRepository(
    private val dao: VaultItemDao,
    private val session: VaultSession,
    private val crypto: CryptoManager,
    private val resolver: ContentResolver,
    /** Removes everything else that was encrypted with the vault key (authenticator accounts, ID wallet). */
    private val clearOtherEncrypted: suspend () -> Unit = {},
) {
    constructor(c: AppContainer) : this(
        c.db.vaultItemDao(), c.vaultSession, c.vaultCrypto, c.appContext.contentResolver,
        clearOtherEncrypted = {
            withContext(Dispatchers.IO) {
                // Same key, so these rows are unreadable too once it is destroyed. Local removal only: no tombstones,
                // so nothing is deleted on other synced devices.
                c.db.runInTransaction {
                    val sdb = c.db.openHelper.writableDatabase
                    sdb.execSQL("DELETE FROM totp_accounts")
                    sdb.execSQL("DELETE FROM wallet_cards")
                }
                c.db.invalidationTracker.refreshVersionsAsync()
                c.fileStore.dir(com.adone.app.core.files.FileStore.Area.WALLET).listFiles()?.forEach { it.delete() }
                // The passkey rows went with the vault rows; their locked-state index must not outlive them.
                com.adone.app.feature.vault.passkey.PasskeyIndex.clear(c.appContext)
            }
        },
    )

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

    /** Rows of one category, newest first. */
    suspend fun itemsOf(category: String): List<VaultItem> = dao.getAll().filter { it.category == category }

    /** The decrypted text of a row whose content is not a [VaultPayload] (passkeys). Throws like [decrypt]. */
    suspend fun decryptRaw(item: VaultItem): String = withContext(Dispatchers.Default) { session.decrypt(item.cipher) }

    /** Encrypts [plain] as a new row of [category] and returns its id. */
    suspend fun addRaw(category: String, plain: String): String {
        val cipher = withContext(Dispatchers.Default) { session.encrypt(plain) }
        val item = VaultItem(category = category, cipher = cipher)
        dao.save(item)
        return item.id
    }

    /** Encrypts [payload] and creates the item, or replaces the content of item [id] when it exists. */
    suspend fun save(id: String?, category: String, payload: VaultPayload) {
        val cipher = withContext(Dispatchers.Default) { session.encrypt(VaultPayloadCodec.encode(category, payload)) }
        val existing = id?.let { dao.get(it) }
        val item = existing?.copy(category = category, cipher = cipher)
            ?: if (id != null) VaultItem(id = id, category = category, cipher = cipher) else VaultItem(category = category, cipher = cipher)
        dao.save(item)
    }

    /** Encrypts every item first and writes them in one go, so a failure leaves nothing half-imported. */
    suspend fun importAll(items: List<ImportItem>) {
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        val rows = withContext(Dispatchers.Default) {
            items.mapIndexed { i, item ->
                // Later rows get an earlier creation time so the list keeps the order of the file.
                VaultItem(category = item.category, cipher = session.encrypt(VaultPayloadCodec.encode(item.category, item.payload)), createdAt = now - i, updatedAt = now)
            }
        }
        dao.upsertAll(rows)
    }

    suspend fun delete(id: String) = dao.softDelete(id)

    /** Removes the unreadable local rows (no tombstones: other devices keep their copies) and destroys the Keystore key; a fresh key is created on the next save. */
    suspend fun reset() {
        dao.hardDeleteAllLocal()
        clearOtherEncrypted()
        withContext(Dispatchers.Default) { crypto.deleteKey() }
        session.lock()
    }

    // ── files (memory only) ──

    /** Reads a picked file as text. Null when it cannot be read, is larger than [maxBytes] or is not text. */
    suspend fun readText(uri: Uri, maxBytes: Int = 20 * 1024 * 1024): String? = withContext(Dispatchers.IO) {
        try {
            // Most providers state the size: a file over the limit is refused before a single byte is buffered.
            // (Providers that do not are still stopped by the running count below.)
            val declared = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
            if (declared > maxBytes) return@withContext null
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) return@withContext null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return@withContext null
            if (bytes.any { it == 0.toByte() }) null else String(bytes, Charsets.UTF_8)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            null // unreadable, revoked permission, or no memory for it: all "could not be read" to the caller
        }
    }

    suspend fun writeText(uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        try {
            resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
    }

    /** Removes the empty document the system created when an export is cancelled afterwards. Best effort. */
    /** True only for a document that holds nothing yet: never delete a file the user already had. */
    private fun emptyDocument(uri: Uri): Boolean = try {
        (resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L) == 0L
    } catch (e: Exception) {
        false
    }

    suspend fun discardDocument(uri: Uri) {
        withContext(Dispatchers.IO) {
            try {
                if (emptyDocument(uri)) DocumentsContract.deleteDocument(resolver, uri) else false
            } catch (e: Exception) {
                false
            }
        }
    }
}
