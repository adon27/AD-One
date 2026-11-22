package com.adone.app.feature.ittools.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.Safely
import com.adone.app.core.util.safely
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.ittools.domain.HashAlgo
import com.adone.app.feature.ittools.domain.HashTools
import com.adone.app.feature.ittools.domain.ItVault
import com.adone.app.feature.ittools.domain.LogParser
import com.adone.app.feature.ittools.domain.OuiTable
import com.adone.app.feature.ittools.domain.PasswordGen
import com.adone.app.feature.ittools.domain.RegexSnippet
import com.adone.app.feature.ittools.domain.RegexTool
import com.adone.app.feature.ittools.domain.VaultCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Saved connections and shortcuts as loaded. [damaged] is true when a file exists but can no longer be decrypted. */
class VaultLoad(val vault: ItVault, val damaged: Boolean)

/** A piece of a log file. [nextByte] is where the following piece starts; [end] is true when the file has been read to its end. */
class LogChunk(val lines: List<String>, val nextByte: Long, val end: Boolean)

/**
 * Storage and file access of the IT Toolbox.
 *
 * Everything the toolbox keeps lives in `files/ittools/`:
 *  - `vault.enc`: SSH connections and remote shortcuts, one JSON document encrypted with the app's Keystore key
 *    for settings (no authentication needed to use it). It never holds passwords or private keys.
 *  - `regex_snippets.json`: saved regular expressions, plain text.
 * Files made for sharing go through [FileStore]'s temporary area and are removed by it.
 */
class ItRepository(private val context: Context, private val crypto: CryptoManager, private val fileStore: FileStore) {
    constructor(c: AppContainer) : this(c.appContext, c.prefsCrypto, c.fileStore)

    companion object {
        const val DIR = "ittools"
        const val VAULT_FILE = "vault.enc"
        const val SNIPPETS_FILE = "regex_snippets.json"

        /** Largest text a tool takes from a file into an editor field. */
        const val MAX_TEXT_BYTES = 5 * 1024 * 1024
        const val MAX_LOG_BYTES = 200L * 1024 * 1024
        const val LOG_CHUNK_BYTES = 4 * 1024 * 1024

        // Read once per process: both are static assets.
        @Volatile private var oui: OuiTable? = null
        @Volatile private var words: List<String>? = null
        private val vaultLock = Mutex()
    }

    private fun dir(): File = File(context.filesDir, DIR).apply { mkdirs() }

    // ── bundled tables ──

    suspend fun ouiTable(): OuiTable = oui ?: withContext(Dispatchers.IO) {
        (safelyOrNull { OuiTable.parse(context.assets.open("ittools/oui.tsv").bufferedReader().use { it.readText() }) } ?: OuiTable.parse("")).also { oui = it }
    }

    suspend fun wordList(): List<String> = words ?: withContext(Dispatchers.IO) {
        (safelyOrNull { PasswordGen.parseWords(context.assets.open("ittools/words.txt").bufferedReader().use { it.readText() }) } ?: emptyList()).also { words = it }
    }

    // ── saved connections and shortcuts ──

    suspend fun loadVault(): VaultLoad = withContext(Dispatchers.IO) {
        vaultLock.withLock {
            val file = File(dir(), VAULT_FILE)
            if (!file.exists() || file.length() == 0L) return@withLock VaultLoad(ItVault(), false)
            // An unreadable file (key lost after a restore, damaged storage) must not take the screen down with it.
            val vault = safelyOrNull {
                if (file.length() > 8L * 1024 * 1024) throw IOException("too large")
                val json = String(crypto.decrypt(file.readText()), Charsets.UTF_8)
                VaultCodec.decode(json)
            }
            if (vault == null) VaultLoad(ItVault(), true) else VaultLoad(vault, false)
        }
    }

    /** Writes to a temporary file first and renames it, so a crash mid-write cannot leave half a file. */
    suspend fun saveVault(vault: ItVault): Boolean = withContext(Dispatchers.IO) {
        vaultLock.withLock {
            safelyOrNull {
                val target = File(dir(), VAULT_FILE)
                val tmp = File(dir(), "$VAULT_FILE.tmp")
                tmp.writeText(crypto.encrypt(VaultCodec.encode(vault).toByteArray(Charsets.UTF_8)))
                if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
                true
            } ?: false
        }
    }

    suspend fun loadSnippets(): List<RegexSnippet> = withContext(Dispatchers.IO) {
        safelyOrNull {
            val file = File(dir(), SNIPPETS_FILE)
            if (!file.exists() || file.length() > 2L * 1024 * 1024) emptyList() else RegexTool.decodeSnippets(file.readText())
        } ?: emptyList()
    }

    suspend fun saveSnippets(list: List<RegexSnippet>): Boolean = withContext(Dispatchers.IO) {
        safelyOrNull { File(dir(), SNIPPETS_FILE).writeText(RegexTool.encodeSnippets(list)); true } ?: false
    }

    // ── picked files ──

    /** Display name and size of a picked document; either may be unknown. */
    fun describe(uri: Uri): Pair<String, Long?> = safelyOrNull {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) }
            val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
            (name ?: "file") to size
        }
    } ?: ("file" to null)

    /** At most [maxBytes] of the file. Fails with a plain message when the file is larger, missing or unreadable. */
    suspend fun readBytes(uri: Uri, maxBytes: Int = MAX_TEXT_BYTES): Outcome<ByteArray> = withContext(Dispatchers.IO) {
        safely("This file could not be read.") {
            val size = describe(uri).second
            if (size != null && size > maxBytes) throw TooLarge(maxBytes)
            (context.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) throw TooLarge(maxBytes)
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        }.let { o -> if (o is Outcome.Failed && o.error is TooLarge) Outcome.Failed(o.error, "This file is larger than ${maxBytes / (1024 * 1024)} MB, the most this tool takes.") else o }
    }

    private class TooLarge(max: Int) : IOException("larger than $max")

    /** The file as UTF-8 text; bytes that are not UTF-8 show as the replacement character rather than failing. */
    suspend fun readText(uri: Uri, maxBytes: Int = MAX_TEXT_BYTES): Outcome<String> = when (val bytes = readBytes(uri, maxBytes)) {
        is Outcome.Ok -> withContext(Dispatchers.Default) { safely(Safely.TOO_LARGE) { String(bytes.value, Charsets.UTF_8).removePrefix("﻿") } }
        is Outcome.Failed -> bytes
    }

    suspend fun write(uri: Uri, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        safelyOrNull { (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")).use { it.write(bytes) }; true } ?: false
    }

    /** Writes lines one by one, so exporting a large filtered log does not build one huge string first. */
    suspend fun writeLines(uri: Uri, lines: List<String>): Boolean = withContext(Dispatchers.IO) {
        safelyOrNull {
            (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")).bufferedWriter().use { w ->
                for ((i, l) in lines.withIndex()) {
                    if (i and 1023 == 0) currentCoroutineContext().ensureActive()
                    w.write(l); w.write("\n")
                }
            }
            true
        } ?: false
    }

    /** Hashes a file of any size as a stream. [onProgress] gets bytes read; cancelling the calling coroutine stops the read. */
    suspend fun hashFile(uri: Uri, onProgress: (Long) -> Unit): Outcome<Map<HashAlgo, String>> = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()[Job]
        safely("This file could not be read.") {
            (context.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use { input ->
                HashTools.hashStream(input) { read -> job?.ensureActive(); onProgress(read) }
            }
        }
    }

    /**
     * Reads the piece of a log file that starts at [fromByte]. A piece ends at the last line break inside
     * [LOG_CHUNK_BYTES], so no line (and no multi-byte character) is cut between two pieces.
     */
    suspend fun readLogChunk(uri: Uri, fromByte: Long): Outcome<LogChunk> = withContext(Dispatchers.IO) {
        safely("This file could not be read.") {
            (context.contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use { input ->
                var skipped = 0L
                while (skipped < fromByte) {
                    val n = input.skip(fromByte - skipped)
                    if (n <= 0) { if (input.read() < 0) break; skipped++ } else skipped += n
                }
                val buffer = ByteArray(LOG_CHUNK_BYTES)
                var filled = 0
                while (filled < buffer.size) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer, filled, buffer.size - filled)
                    if (n < 0) break
                    filled += n
                }
                val end = filled < buffer.size
                var cut = filled
                if (!end) {
                    var i = filled - 1
                    while (i >= 0 && buffer[i] != '\n'.code.toByte()) i--
                    if (i >= 0) cut = i + 1 // otherwise: one enormous line; take it all, the splitter caps its length
                }
                val lines = ArrayList<String>()
                val carry = StringBuilder()
                LogParser.splitLines(String(buffer, 0, cut, Charsets.UTF_8), carry, lines)
                if (carry.isNotEmpty()) lines.add(carry.toString())
                LogChunk(lines, fromByte + cut, end)
            }
        }
    }

    // ── sharing ──

    /** Text too long for a share intent travels as a file through the app's FileProvider. */
    suspend fun shareTextFile(text: String, name: String): Intent? = withContext(Dispatchers.IO) {
        safelyOrNull {
            val file = fileStore.newFile(FileStore.Area.TEMP, "txt")
            file.writeText(text)
            fileStore.shareIntent(file, name, "text/plain").also { file.delete() }
        }
    }

    suspend fun sharePng(bitmap: Bitmap, name: String): Intent? = withContext(Dispatchers.IO) {
        safelyOrNull {
            val file = fileStore.newFile(FileStore.Area.TEMP, "png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // shareIntent copies the file into the share folder, so the temporary one can go at once.
            fileStore.shareIntent(file, name, "image/png").also { file.delete() }
        }
    }

    suspend fun savePng(bitmap: Bitmap, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        safelyOrNull { (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } } ?: false
    }
}
