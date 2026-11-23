package com.adone.app.feature.capture

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import com.adone.app.core.di.AppContainer
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.feature.capture.data.CaptureRepository
import com.adone.app.feature.capture.data.CaptureSinks
import com.adone.app.feature.capture.domain.CaptureLimits
import com.adone.app.feature.capture.domain.Destination
import com.adone.app.feature.capture.domain.ShareClassifier
import com.adone.app.feature.capture.domain.SharedContent
import com.adone.app.feature.capture.domain.SharedKind
import com.adone.app.feature.capture.domain.SharedText
import com.adone.app.feature.capture.ui.CaptureDone
import com.adone.app.feature.capture.ui.CaptureError
import com.adone.app.feature.capture.ui.CaptureViewModel

/**
 * "Share to AD ONE": another app hands over text, a link, pictures or a PDF, and a small sheet over that app
 * asks where to keep it.
 *
 * Everything received is treated as untrusted: the intent is read defensively, text is cut to the limits of
 * the screen it goes to, and files are copied into private storage with a size cap and checked by their
 * content, not by the type the sender claimed. The permission to read a shared file ends with this sheet;
 * it is never made permanent and no link to the other app's file is stored.
 */
class ShareReceiverActivity : CaptureBaseActivity() {
    /** The files this share offers, in the order of [SharedContent.files]. */
    private var uris: List<Uri> = emptyList()

    override fun onReady(c: AppContainer) {
        val content = read()
        setContent {
            Sheet(c, "Save to AD ONE", Icons.Filled.SaveAlt) { Body(content) }
        }
    }

    /** Reads the share. An intent that cannot be unpacked (a hostile or broken extra) is "nothing to save". */
    private fun read(): SharedContent = try {
        val i = intent
        val text = i?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val subject = i?.getStringExtra(Intent.EXTRA_SUBJECT) ?: i?.getStringExtra(Intent.EXTRA_TITLE)
        val streams: List<Uri> = when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(i?.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> i?.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.filterNotNull().orEmpty()
            else -> emptyList()
        }
        // The provider is asked for the type of the first few only; the rest are beyond the limit anyway.
        val mimes = streams.mapIndexed { n, uri ->
            if (n < ShareClassifier.MAX_FILES * 2) runCatching { contentResolver.getType(uri) }.getOrNull() else "application/octet-stream"
        }
        val content = ShareClassifier.classify(i?.action, i?.type, text, subject, mimes)
        uris = content.files.mapNotNull { streams.getOrNull(it.index) }
        content
    } catch (t: Throwable) {
        CrashGuard.record(this, t, "capture", "A share could not be read: nothing was saved")
        uris = emptyList()
        SharedContent(SharedKind.UNSUPPORTED)
    }

    private fun icon(d: Destination) = when (d) {
        Destination.NOTE -> Icons.Filled.EditNote
        Destination.TASK -> Icons.Filled.TaskAlt
        Destination.INBOX -> Icons.Filled.Inbox
        Destination.SNIPPET -> Icons.Filled.ContentPaste
        Destination.RECEIPT -> Icons.Filled.ReceiptLong
        Destination.DOCUMENT -> Icons.Filled.Description
    }

    @Composable
    private fun ColumnScope.Body(content: SharedContent) {
        val vm = adViewModel { CaptureViewModel(CaptureRepository(it), it.appContext) }
        val isText = content.kind == SharedKind.TEXT || content.kind == SharedKind.LINK

        LaunchedEffect(Unit) {
            if (!vm.prefilled) {
                vm.prefilled = true
                vm.text = content.text
                vm.title = if (isText && !content.textInFile) SharedText.title(content.text, content.subject, CaptureLimits.NOTE_TITLE) else content.subject
            }
            if (content.textInFile) vm.loadFileText(uris.firstOrNull())
        }
        // The text of a shared .txt file arrives a moment later.
        val fileText = vm.fileText
        LaunchedEffect(fileText) {
            if (content.textInFile && !fileText.isNullOrEmpty() && vm.text.isEmpty()) {
                vm.text = fileText
                if (vm.title.isBlank()) vm.title = SharedText.title(fileText, "", CaptureLimits.NOTE_TITLE)
            }
        }

        val saved = vm.saved
        when {
            saved != null -> CaptureDone(saved, onOpen = { open(saved.route) }, onDone = { close() })
            content.kind == SharedKind.UNSUPPORTED -> Closing("AD ONE can keep text, links, pictures and PDF files. This share has none of those, so nothing was saved.")
            content.textInFile && fileText == null -> Text("Reading the file…", color = AdColors.TextDim)
            content.textInFile && fileText.isNullOrEmpty() -> Closing("The text file could not be read, or it is not plain text. Nothing was saved.")
            else -> {
                Text(ShareClassifier.describe(content), style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft, modifier = Modifier.testTag("share_summary"))
                if (isText) {
                    Text(vm.text.take(300), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                TextInput(
                    vm.title, { vm.title = it }, "Title", maxLength = CaptureLimits.NOTE_TITLE,
                    placeholder = if (isText) null else "Leave empty to use the file name",
                )
                CaptureError(vm.error)
                if (vm.busy) {
                    Text("Saving…", color = AdColors.TextDim, modifier = Modifier.testTag("capture_busy"))
                } else {
                    Text("Save as", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                    ShareClassifier.destinations(content, snippets = CaptureSinks.saveSnippet != null).forEach { d ->
                        ListRow(
                            title = d.label, subtitle = d.hint,
                            leading = { Icon(icon(d), contentDescription = null, tint = AdColors.Blue) },
                            onClick = { save(vm, content, d) },
                            modifier = Modifier.testTag(d.tag),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { close() }, modifier = Modifier.testTag("capture_cancel")) { Text("Cancel") }
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Closing(message: String) {
        Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("share_nothing"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { close() }, modifier = Modifier.testTag("capture_cancel")) { Text("Close") }
        }
    }

    private fun save(vm: CaptureViewModel, content: SharedContent, dest: Destination) {
        val title = vm.title
        val text = vm.text
        val files = uris
        vm.run { repo ->
            when (dest) {
                Destination.NOTE -> repo.saveNote(title, text)
                Destination.TASK -> {
                    val name = title.ifBlank { SharedText.title(text, "", CaptureLimits.TASK_TITLE) }
                    repo.saveTask(name, SharedText.remainder(text, name, CaptureLimits.TASK_NOTES), dueDate = null)
                }
                // An inbox item is one line: a link keeps its page title in front of the address.
                Destination.INBOX -> repo.saveInbox(if (content.kind == SharedKind.LINK && content.subject.isNotBlank()) content.subject + " " + text else text)
                Destination.SNIPPET -> repo.saveSnippet(title, text)
                Destination.RECEIPT, Destination.DOCUMENT -> repo.importFiles(files, dest, title)
            }
        }
    }
}
