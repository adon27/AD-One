package com.adone.app.feature.capture.data

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.adone.app.core.camera.Images
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.DocKind
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.InboxItem
import com.adone.app.core.database.entity.Note
import com.adone.app.core.database.entity.Receipt
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.capture.domain.CaptureLimits
import com.adone.app.feature.capture.domain.CaptureLines
import com.adone.app.feature.capture.domain.Destination
import com.adone.app.feature.capture.domain.FileSniffer
import com.adone.app.feature.capture.domain.SharedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** What was saved: the line to show and the route the "Open" button goes to. */
data class CaptureSaved(val line: String, val route: String)

/** A failure whose [message] is already fit to show to the user. */
class CaptureFailure(message: String) : Exception(message)

/**
 * Hook for the one destination that is not a database table. Features do not import each other, so the
 * application sets this at start (see the Snippets tool); while it is null, "Snippet" is not offered.
 */
object CaptureSinks {
    /** Saves (title, text) as a snippet; returns false when it could not be kept (store full). */
    @Volatile var saveSnippet: (suspend (context: Context, title: String, text: String) -> Boolean)? = null
}

/**
 * Writes captured content through the shared database and file store only. Everything that comes from
 * another app is cut to the same limits the owning screens use, so nothing they cannot show is stored.
 */
class CaptureRepository(private val c: AppContainer) {
    private val context: Context get() = c.appContext
    private val files: FileStore get() = c.fileStore

    // ── Text ──

    suspend fun saveNote(title: String, content: String): CaptureSaved {
        val body = content.trim().take(CaptureLimits.NOTE_CONTENT)
        val name = SharedText.oneLine(title).take(CaptureLimits.NOTE_TITLE).ifBlank { SharedText.title(body, "", CaptureLimits.NOTE_TITLE) }
        if (body.isBlank() && title.isBlank()) throw CaptureFailure("There is nothing to save.")
        c.db.noteDao().save(Note(title = name, content = body))
        return CaptureSaved(CaptureLines.saved(Destination.NOTE, name), Routes.KNOWLEDGE)
    }

    suspend fun saveTask(title: String, notes: String, dueDate: Long?): CaptureSaved {
        val name = SharedText.oneLine(title).take(CaptureLimits.TASK_TITLE)
        if (name.isBlank()) throw CaptureFailure("Give the task a title.")
        // No due time, so no reminder is involved: the row alone is the whole task.
        c.db.taskDao().save(TaskItem(title = name, notes = notes.trim().take(CaptureLimits.TASK_NOTES), dueDate = dueDate))
        return CaptureSaved(CaptureLines.saved(Destination.TASK, name), Routes.CALENDAR)
    }

    suspend fun saveInbox(text: String): CaptureSaved {
        val body = SharedText.shorten(text.trim(), CaptureLimits.INBOX_TEXT)
        if (body.isBlank()) throw CaptureFailure("There is nothing to save.")
        c.db.inboxItemDao().save(InboxItem(text = body))
        return CaptureSaved(CaptureLines.saved(Destination.INBOX, body), Routes.ASSISTANT)
    }

    suspend fun saveSnippet(title: String, text: String): CaptureSaved {
        val sink = CaptureSinks.saveSnippet ?: throw CaptureFailure("Snippets are not available.")
        val body = text.trim().take(CaptureLimits.SNIPPET_TEXT)
        if (body.isBlank()) throw CaptureFailure("There is nothing to save.")
        val name = SharedText.oneLine(title).take(CaptureLimits.SNIPPET_TITLE).ifBlank { SharedText.title(body, "", CaptureLimits.SNIPPET_TITLE) }
        if (!sink(context, name, body)) throw CaptureFailure("The snippet could not be saved. The Snippets tool may be full.")
        return CaptureSaved(CaptureLines.saved(Destination.SNIPPET, name), SNIPPETS_ROUTE)
    }

    // ── Expense ──

    /** Accounts an expense can be recorded on: the ones not archived. */
    suspend fun accounts(): List<Account> = c.db.accountDao().getAll().filter { !it.archived }

    suspend fun expenseCategories(): List<FinCategory> = c.db.finCategoryDao().getAll().filter { it.kind == TxType.EXPENSE }

    suspend fun saveExpense(amountMinor: Long, note: String, accountId: String, categoryId: String?): CaptureSaved {
        if (amountMinor <= 0 || amountMinor > Money.MAX_MINOR) throw CaptureFailure("Enter a valid amount.")
        // Read again at the moment of saving: the account may have been deleted since the sheet opened.
        val account = c.db.accountDao().get(accountId)?.takeIf { !it.archived } ?: throw CaptureFailure("That account is no longer available. Pick another.")
        // Same rule as the Finance form: a category must be of the transaction's own kind.
        val category = categoryId?.let { c.db.finCategoryDao().get(it) }?.takeIf { it.kind == TxType.EXPENSE }
        c.db.transactionDao().save(
            Transaction(
                accountId = account.id, type = TxType.EXPENSE, amountMinor = amountMinor, categoryId = category?.id,
                note = SharedText.oneLine(note).take(CaptureLimits.EXPENSE_NOTE), date = Dates.today(),
            )
        )
        val symbol = runCatching { c.settings.current().currencySymbol }.getOrDefault("₹")
        return CaptureSaved("Saved to Finance: ${Money.format(amountMinor, symbol)} from ${account.name}", Routes.FINANCE)
    }

    // ── Files ──

    /** Only content handed over by another app is read: never a file path, never AD ONE's own provider. */
    private fun acceptable(uri: Uri): Boolean {
        val authority = uri.authority.orEmpty().substringAfterLast('@')
        return uri.scheme == "content" && authority.isNotEmpty() && authority != context.packageName && !authority.startsWith(context.packageName + ".")
    }

    private fun reason(t: Throwable): String = when (t) {
        is CaptureFailure -> t.message ?: GENERIC
        is SecurityException -> "The other app no longer lets AD ONE read it. Share it again."
        is FileNotFoundException -> "It is no longer available. Share it again."
        is OutOfMemoryError -> "It is too large to open on this phone."
        is IOException -> if (t.message.orEmpty().let { it.contains("ENOSPC") || it.contains("No space left", ignoreCase = true) }) "There is not enough free storage on this phone." else GENERIC
        else -> GENERIC
    }

    /** Copies the stream into a private temporary file, stopping at [maxBytes]. The caller deletes the file. */
    private suspend fun copyToTemp(uri: Uri, maxBytes: Long): File {
        if (!acceptable(uri)) throw CaptureFailure("AD ONE cannot read that kind of link to a file.")
        val temp = File(files.dir(FileStore.Area.TEMP), TEMP_PREFIX + java.util.UUID.randomUUID() + ".bin")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw CaptureFailure("It is no longer available. Share it again.")
            input.use { src ->
                temp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = src.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw CaptureFailure("It is larger than ${maxBytes / (1024 * 1024)} MB, which is the most AD ONE takes in one share.")
                        out.write(buf, 0, n)
                    }
                    if (total == 0L) throw CaptureFailure("The file is empty.")
                }
            }
            return temp
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    /** The name the other app shows for the file, as a title. "" when it does not say. */
    private fun displayTitle(uri: Uri): String = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && cursor.columnCount > 0) FileSniffer.titleFromName(cursor.getString(0)) else ""
        }.orEmpty()
    } catch (t: Throwable) {
        ""
    }

    /** The text of a shared text file, or null when it cannot be read as text. */
    suspend fun readText(uri: Uri): String? = withContext(Dispatchers.IO) {
        var temp: File? = null
        try {
            temp = copyToTemp(uri, CaptureLimits.MAX_TEXT_FILE_BYTES.toLong())
            val bytes = temp.readBytes()
            // A file with zero bytes in it is not text (a picture or archive sent with a text type).
            if (bytes.any { it == 0.toByte() }) null
            else String(bytes, Charsets.UTF_8).removePrefix("﻿").replace("\r\n", "\n").take(CaptureLimits.NOTE_CONTENT).takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        } finally {
            temp?.delete()
        }
    }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) {
            try { from.copyTo(to, overwrite = true) } catch (t: Throwable) { to.delete(); throw t }
            from.delete()
        }
    }

    private fun pdfPages(file: File): Int = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount.coerceAtLeast(1) } }
    } catch (t: Throwable) {
        // Password-protected or unusual: still worth keeping; the page count is simply not known.
        1
    }

    /** Stores one copied file. Returns the route that shows it. */
    private suspend fun store(temp: File, dest: Destination, title: String): String {
        val head = ByteArray(FileSniffer.HEAD_BYTES)
        val read = temp.inputStream().use { it.read(head) }.coerceAtLeast(0)
        if (FileSniffer.isPdf(head, read)) {
            if (dest == Destination.RECEIPT) throw CaptureFailure("A receipt has to be a picture. Save the PDF as a document instead.")
            val target = files.newFile(FileStore.Area.DOCUMENTS, "pdf")
            try {
                move(temp, target)
                c.db.documentFileDao().save(
                    DocumentFile(
                        title = title.ifBlank { "Shared PDF" }, kind = DocKind.PDF, fileName = target.name, mime = "application/pdf",
                        sizeBytes = target.length(), pageCount = pdfPages(target),
                    )
                )
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
            return Routes.PDF_TOOLS
        }

        // Not a PDF, so it has to be a picture Android can open, whatever type the sender claimed.
        if (temp.length() > CaptureLimits.MAX_IMAGE_BYTES) throw CaptureFailure("The picture is larger than ${CaptureLimits.MAX_IMAGE_BYTES / (1024 * 1024)} MB.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try { BitmapFactory.decodeFile(temp.path, bounds) } catch (t: Throwable) { bounds.outWidth = -1 }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw CaptureFailure("It is not a picture or PDF that AD ONE can open.")

        if (dest == Destination.RECEIPT) {
            // Same form as a receipt photographed in the app: upright JPEG, at most 2000 px.
            val target = files.newFile(FileStore.Area.RECEIPTS, "jpg")
            try {
                val bitmap = Images.loadUpright(temp, 2000) ?: throw CaptureFailure("The picture could not be opened.")
                try { Images.saveJpeg(bitmap, target, 88) } finally { bitmap.recycle() }
                c.db.receiptDao().save(
                    Receipt(
                        merchant = title.ifBlank { "Shared receipt" }.take(80), date = Dates.today(), imageFile = target.name,
                        note = "Shared from another app. Open it to fill in the details.",
                    )
                )
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
            return Routes.RECEIPTS
        }

        val keep = when (bounds.outMimeType) {
            "image/jpeg" -> "jpg" to "image/jpeg"
            "image/png" -> "png" to "image/png"
            "image/webp" -> "webp" to "image/webp"
            else -> null
        }
        val target = files.newFile(FileStore.Area.DOCUMENTS, keep?.first ?: "jpg")
        try {
            if (keep != null) {
                move(temp, target)
            } else {
                // GIF, HEIC and the like: kept as a JPEG, which every screen of the app can show.
                val bitmap = Images.loadUpright(temp, 4000) ?: throw CaptureFailure("The picture could not be opened.")
                try { Images.saveJpeg(bitmap, target, 90) } finally { bitmap.recycle() }
            }
            c.db.documentFileDao().save(
                DocumentFile(
                    title = title.ifBlank { "Shared picture" }, kind = DocKind.IMAGE, fileName = target.name,
                    mime = keep?.second ?: "image/jpeg", sizeBytes = target.length(), pageCount = 1,
                )
            )
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
        return Routes.IMAGE_TOOLS
    }

    /**
     * Copies every shared file into app storage as a receipt or a document. One file that fails does not
     * stop the others. Throws [CaptureFailure] only when nothing at all could be saved.
     */
    suspend fun importFiles(uris: List<Uri>, dest: Destination, title: String): CaptureSaved = withContext(Dispatchers.IO) {
        if (dest != Destination.RECEIPT && dest != Destination.DOCUMENT) throw CaptureFailure(GENERIC)
        if (uris.isEmpty()) throw CaptureFailure("There is nothing to save.")
        val given = SharedText.oneLine(title).take(CaptureLimits.DOC_TITLE)
        var saved = 0
        var route: String? = null
        var firstReason: String? = null
        uris.forEachIndexed { i, uri ->
            ensureActive()
            var temp: File? = null
            try {
                temp = copyToTemp(uri, CaptureLimits.MAX_FILE_BYTES)
                val name = when {
                    given.isNotEmpty() && uris.size == 1 -> given
                    given.isNotEmpty() -> "$given – ${i + 1}"
                    else -> displayTitle(uri)
                }
                val shown = store(temp, dest, name)
                saved++
                // Mixed pictures and PDFs: "Open" goes to where the first one is.
                if (route == null) route = shown
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (firstReason == null) firstReason = reason(t)
            } finally {
                temp?.delete()
            }
        }
        val open = route
        if (saved == 0 || open == null) throw CaptureFailure(if (uris.size == 1) firstReason ?: GENERIC else "None of the files could be saved. " + (firstReason ?: ""))
        CaptureSaved(CaptureLines.files(dest, saved, uris.size - saved), open)
    }

    companion object {
        /** Route of the Snippets tool (a plain string: this feature does not import that one). */
        const val SNIPPETS_ROUTE = "snippets"
        private const val TEMP_PREFIX = "capture_"
        private const val GENERIC = "It could not be saved. Please try again."
    }
}
