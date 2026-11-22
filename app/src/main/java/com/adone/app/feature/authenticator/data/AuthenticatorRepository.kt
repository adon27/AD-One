package com.adone.app.feature.authenticator.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import com.adone.app.core.camera.QrDecoder
import com.adone.app.core.database.dao.TotpAccountDao
import com.adone.app.core.database.entity.TotpAccount
import com.adone.app.core.di.AppContainer
import com.adone.app.core.security.VaultSession
import com.adone.app.feature.authenticator.domain.OtpAccount
import com.adone.app.feature.authenticator.domain.OtpAccountCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Authenticator storage. A row holds nothing in plaintext: issuer, account name, secret and parameters are one
 * JSON payload encrypted with the vault key. Encrypt / decrypt may throw `AuthRequiredException` or
 * `KeyInvalidatedException` — callers must handle both.
 *
 * Picked files are read straight into memory and never copied into app storage.
 */
class AuthenticatorRepository(
    private val dao: TotpAccountDao,
    private val session: VaultSession,
    private val resolver: ContentResolver,
) {
    constructor(c: AppContainer) : this(c.db.totpAccountDao(), c.vaultSession, c.appContext.contentResolver)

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

    fun observeRows(): Flow<List<TotpAccount>> = dao.observeAll()

    /** Returns null when the decrypted text is not a usable account. */
    suspend fun decrypt(row: TotpAccount): OtpAccount? = withContext(Dispatchers.Default) {
        OtpAccountCodec.decodeOrNull(session.decrypt(row.cipher))
    }

    /** Encrypts every account first and writes them in one go, so a failure leaves nothing half-imported. */
    suspend fun add(accounts: List<OtpAccount>) {
        if (accounts.isEmpty()) return
        val ciphers = withContext(Dispatchers.Default) { accounts.map { session.encrypt(OtpAccountCodec.encode(it)) } }
        val first = dao.maxSortOrder() + 1
        val now = System.currentTimeMillis()
        dao.upsertAll(ciphers.mapIndexed { i, cipher -> TotpAccount(cipher = cipher, sortOrder = first + i, createdAt = now + i, updatedAt = now) })
    }

    /** Replaces the content of an existing account, keeping its position. */
    suspend fun update(id: String, account: OtpAccount) {
        val existing = dao.get(id) ?: return
        val cipher = withContext(Dispatchers.Default) { session.encrypt(OtpAccountCodec.encode(account)) }
        dao.save(existing.copy(cipher = cipher))
    }

    suspend fun delete(id: String) = dao.softDelete(id)

    /** Stores the manual order: position = index in [idsInOrder]. Only rows whose position changes are written. */
    suspend fun reorder(idsInOrder: List<String>) {
        val rows = dao.getAll().associateBy { it.id }
        idsInOrder.forEachIndexed { index, id ->
            val row = rows[id] ?: return@forEachIndexed
            if (row.sortOrder != index) dao.save(row.copy(sortOrder = index))
        }
    }

    // ── files (memory only) ──

    /** Reads a picked file as text. Null when it cannot be read, is larger than [maxBytes] or is not text. */
    suspend fun readText(uri: Uri, maxBytes: Int = 5 * 1024 * 1024): String? = withContext(Dispatchers.IO) {
        try {
            // Most providers state the size: a file over the limit is refused before a single byte is buffered.
            // (Providers that do not are still stopped by the running count below.)
            val declared = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
            if (declared > maxBytes) return@withContext null
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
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

    /** Decodes a QR code from a picked image. The image is downsampled, decoded in memory and recycled. */
    suspend fun decodeQrImage(uri: Uri): String? = withContext(Dispatchers.Default) {
        var bitmap: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
            bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            bitmap?.let { QrDecoder.decodeBitmap(it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            null // a corrupt or huge picture simply has no QR code in it
        } finally {
            bitmap?.recycle()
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

    suspend fun discardDocument(uri: Uri) = withContext(Dispatchers.IO) {
        try {
            if (emptyDocument(uri)) DocumentsContract.deleteDocument(resolver, uri) else false
        } catch (e: Exception) {
            false
        }
        Unit
    }
}
