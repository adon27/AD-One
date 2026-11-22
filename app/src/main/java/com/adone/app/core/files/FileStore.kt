package com.adone.app.core.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Private, app-internal file storage for everything that is too large for the database:
 * scanned documents, PDFs, processed images, receipt photos and voice recordings.
 *
 * Files live under the app's private files directory (not visible to other apps, removed on uninstall).
 * NOTE: these files are NOT part of the encrypted backup / sync snapshot, which covers database rows only.
 */
class FileStore(private val context: Context) {
    enum class Area(val dir: String) {
        DOCUMENTS("documents"), RECEIPTS("receipts"), RECORDINGS("recordings"), WALLET("wallet"), TEMP("tmp")
    }

    fun dir(area: Area): File = File(context.filesDir, area.dir).apply { mkdirs() }

    /** A new, unique file path in [area] with the given extension (no dot). The file is not created. */
    fun newFile(area: Area, extension: String): File = File(dir(area), UUID.randomUUID().toString() + "." + extension.trimStart('.'))

    /** Resolves a stored file name. Names never contain path separators, so this cannot escape the area. */
    fun file(area: Area, name: String): File {
        require(name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") { "Invalid file name" }
        return File(dir(area), name)
    }

    fun delete(area: Area, name: String): Boolean = name.isNotEmpty() && runCatching { file(area, name).delete() }.getOrDefault(false)

    /** Deletes files in [area] that no live database row refers to. Returns how many were removed. */
    fun deleteOrphans(area: Area, liveNames: Collection<String>): Int {
        val keep = liveNames.toSet()
        var removed = 0
        dir(area).listFiles()?.forEach { f -> if (f.isFile && f.name !in keep && f.delete()) removed++ }
        return removed
    }

    fun clearTemp() { dir(Area.TEMP).listFiles()?.forEach { it.delete() } }

    /** Removes every copy made for sharing (decrypted wallet pictures included). Called at every app start. */
    fun clearShare() { File(context.cacheDir, "share").deleteRecursively() }

    /** Removes every stored file. Used by "Erase all data". */
    fun wipeAll() {
        Area.entries.forEach { a -> dir(a).listFiles()?.forEach { it.delete() } }
        clearShare()
    }

    /**
     * Copies a private file into the short-lived share folder and returns a content URI another app may read.
     * Only called for an explicit user action (Share / Open with).
     */
    fun shareUri(source: File, displayName: String): Uri {
        val root = File(context.cacheDir, "share").apply { mkdirs() }
        // Copies from earlier shares are removed once they are an hour old (and all of them at every app start).
        root.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000 }?.forEach { it.deleteRecursively() }
        // A fresh random folder per share: a URI granted for one share can never be reused to read a later file.
        val shareDir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        val safeName = displayName.replace(Regex("""[^\w.\- ]"""), "_").take(80).ifBlank { source.name }
        val target = File(shareDir, safeName)
        source.copyTo(target, overwrite = true)
        return FileProvider.getUriForFile(context, context.packageName + ".files", target)
    }

    fun shareIntent(source: File, displayName: String, mime: String): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, shareUri(source, displayName))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share",
        )

    fun viewIntent(source: File, displayName: String, mime: String): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(shareUri(source, displayName), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/**
 * Per-file encryption for sensitive attachments (ID wallet images).
 * Each file gets its own random AES-256-GCM key. The key is returned to the caller, who stores it inside
 * an already-encrypted database payload (the wallet card's cipher). File layout: iv(12) || ciphertext+tag.
 * Pure JVM crypto, unit tested.
 */
object EncryptedFiles {
    private const val IV_LEN = 12

    /** Encrypts [plain] into [target] and returns the Base64 key needed to read it back. */
    fun write(target: File, plain: ByteArray): String {
        val random = SecureRandom()
        val key = ByteArray(32).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        target.outputStream().use { it.write(iv); it.write(cipher.doFinal(plain)) }
        return java.util.Base64.getEncoder().encodeToString(key)
    }

    /** @throws IOException when the file is missing, damaged or the key is wrong. */
    fun read(source: File, keyBase64: String): ByteArray = try {
        val data = source.readBytes()
        if (data.size < IV_LEN + 16) throw IOException("Encrypted file is too short")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(java.util.Base64.getDecoder().decode(keyBase64), "AES"), GCMParameterSpec(128, data, 0, IV_LEN))
        cipher.doFinal(data, IV_LEN, data.size - IV_LEN)
    } catch (e: java.security.GeneralSecurityException) {
        throw IOException("Encrypted file cannot be read")
    } catch (e: IllegalArgumentException) {
        throw IOException("Encrypted file cannot be read")
    }
}
