package com.adone.app.feature.wallet.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.adone.app.core.camera.Images
import com.adone.app.core.database.dao.WalletCardDao
import com.adone.app.core.database.entity.WalletCard
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.EncryptedFiles
import com.adone.app.core.files.FileStore
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.security.VaultSession
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.wallet.domain.CardImage
import com.adone.app.feature.wallet.domain.Expiry
import com.adone.app.feature.wallet.domain.WalletCodec
import com.adone.app.feature.wallet.domain.WalletPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Wallet storage. A row holds nothing in plaintext: the whole card, including its title and the keys of its
 * pictures, is one JSON payload encrypted with the vault key. Pictures are separate files, each encrypted
 * with its own key. Encrypt / decrypt may throw `AuthRequiredException` or `KeyInvalidatedException`.
 */
class WalletRepository(
    private val dao: WalletCardDao,
    private val session: VaultSession,
    private val files: FileStore,
    private val reminders: ReminderCenter,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.walletCardDao(), c.vaultSession, c.fileStore, c.reminderCenter, c.appContext)

    companion object {
        /** Pictures are stored at most this large on the long side: enough to read every line of an ID. */
        private const val IMAGE_SIDE = 1600
        private const val MAX_PICK_BYTES = 30 * 1024 * 1024
    }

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

    fun observeCards(): Flow<List<WalletCard>> = dao.observeAll()

    /** Returns null when the decrypted text is not a valid payload. */
    suspend fun decrypt(card: WalletCard): WalletPayload? = withContext(Dispatchers.Default) {
        WalletCodec.decodeOrNull(session.decrypt(card.cipher))
    }

    /** Encrypts [payload] and creates the card, or replaces the content of card [id]. Returns the card id. */
    suspend fun save(id: String?, payload: WalletPayload): String {
        val cipher = withContext(Dispatchers.Default) { session.encrypt(WalletCodec.encode(payload)) }
        val existing = id?.let { dao.get(it) }
        val card = existing?.copy(cipher = cipher) ?: if (id != null) WalletCard(id = id, cipher = cipher) else WalletCard(cipher = cipher)
        dao.save(card)
        syncReminder(card.id, payload)
        return card.id
    }

    /** The reminder names the kind of card and the expiry date only, never its title, holder or number. */
    private suspend fun syncReminder(cardId: String, payload: WalletPayload) {
        val expiry = payload.expiryDate
        val day = Expiry.reminderDay(expiry, payload.reminderDays)
        if (expiry == null || day == null) {
            reminders.clearFor(Routes.WALLET, cardId)
            return
        }
        val today = Dates.today()
        reminders.setFor(
            Routes.WALLET, cardId,
            title = Expiry.reminderTitle(payload.cardKind),
            note = Expiry.reminderNote(Dates.formatDate(expiry)),
            triggerAt = Dates.toMillis(day, Expiry.REMINDER_MINUTE),
            // Set later than "N days before": remind tomorrow morning, as long as the card has not expired yet.
            ifPast = if (expiry > today) Dates.toMillis(today + 1, Expiry.REMINDER_MINUTE) else null,
        )
    }

    /** Deletes the card, its reminder and (when the card could be read) its encrypted pictures. */
    suspend fun delete(id: String, payload: WalletPayload?) {
        dao.softDelete(id)
        reminders.clearFor(Routes.WALLET, id)
        payload?.let { deleteImages(it.imageFiles) }
    }

    // ── pictures ──

    fun captureDir(): File = files.dir(FileStore.Area.TEMP)

    /** Encrypts JPEG bytes into a new file in the wallet folder. */
    suspend fun storeImage(jpeg: ByteArray): CardImage = withContext(Dispatchers.IO) {
        val target = files.newFile(FileStore.Area.WALLET, "bin")
        try {
            CardImage(target.name, EncryptedFiles.write(target, jpeg))
        } catch (e: Throwable) { // Errors too: a half-written encrypted file must not stay behind
            target.delete()
            throw e
        }
    }

    /** Decrypts a picture into memory. Null when the file is missing or damaged. Nothing is written to disk. */
    suspend fun readImage(image: CardImage): ByteArray? = withContext(Dispatchers.IO) {
        try {
            EncryptedFiles.read(files.file(FileStore.Area.WALLET, image.file), image.key)
        } catch (e: Throwable) { // nothing in here suspends; a damaged or oversized file reads as "missing"
            null
        }
    }

    suspend fun deleteImages(names: Collection<String>) = withContext(Dispatchers.IO) {
        names.forEach { files.delete(FileStore.Area.WALLET, it) }
    }

    /** Removes encrypted pictures no card refers to (left by a form that was never saved). */
    suspend fun cleanOrphans(liveNames: Collection<String>) = withContext(Dispatchers.IO) {
        files.deleteOrphans(FileStore.Area.WALLET, liveNames)
    }

    /**
     * Turns a photo written by the camera view into JPEG bytes and deletes the photo at once: the camera can
     * only write to a file, so the plain picture exists in the private temporary folder for a moment.
     */
    suspend fun encodeCapture(captured: File): ByteArray? = withContext(Dispatchers.Default) {
        try {
            val bitmap = Images.loadUpright(captured, IMAGE_SIDE) ?: return@withContext null
            try { toJpeg(bitmap) } finally { bitmap.recycle() }
        } catch (e: Throwable) { // nothing in here suspends, so there is no cancellation to pass on
            null
        } finally {
            captured.delete()
        }
    }

    /** Reads a picked picture straight into memory (no temporary file) and returns upright JPEG bytes. */
    suspend fun encodePicked(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > MAX_PICK_BYTES) return@withContext null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= IMAGE_SIDE) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext null
            val degrees = runCatching {
                when (ExifInterface(ByteArrayInputStream(raw)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)
            val upright = if (degrees == 0f) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees) }, true)
            if (upright !== decoded) decoded.recycle()
            try { toJpeg(upright) } finally { upright.recycle() }
        } catch (e: Throwable) { // corrupt, crafted or too large for this phone: all "could not be read"
            null
        }
    }

    private fun toJpeg(bitmap: Bitmap): ByteArray {
        val long = maxOf(bitmap.width, bitmap.height)
        val scaled = if (long > IMAGE_SIDE) {
            val f = IMAGE_SIDE.toFloat() / long
            Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * f).toInt()), maxOf(1, (bitmap.height * f).toInt()), true)
        } else bitmap
        return try {
            ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * The one place a decrypted picture touches the disk: an explicit, re-authenticated Share. The copy goes
     * to the app's short-lived share folder and is handed to the app the user picks.
     */
    suspend fun shareIntent(image: CardImage, displayName: String): Intent? = withContext(Dispatchers.IO) {
        val plain = try {
            EncryptedFiles.read(files.file(FileStore.Area.WALLET, image.file), image.key)
        } catch (e: Throwable) {
            return@withContext null
        }
        val temp = File(files.dir(FileStore.Area.TEMP), "wallet-share-" + UUID.randomUUID() + ".jpg")
        try {
            temp.writeBytes(plain)
            files.shareIntent(temp, displayName, "image/jpeg")
        } catch (e: Throwable) {
            null
        } finally {
            temp.delete()
        }
    }
}
