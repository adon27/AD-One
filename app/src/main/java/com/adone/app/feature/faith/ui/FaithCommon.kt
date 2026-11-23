package com.adone.app.feature.faith.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.feature.faith.domain.FaithState
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.Passage
import com.adone.app.feature.faith.domain.VerseLine

/** Reading sizes, smallest to largest. Step 1 is the default. */
private val SIZES = listOf(15, 17, 19, 22, 26)

internal fun readingSize(step: Int): TextUnit = SIZES[step.coerceIn(0, FaithState.MAX_SIZE)].sp

/** Malayalam letters stack marks above and below the line, so they get more room between lines than English. */
internal fun lineHeight(size: TextUnit, malayalam: Boolean): TextUnit = size * (if (malayalam) 1.8f else 1.5f)

internal fun isMalayalam(text: String): Boolean = text.any { it in 'ഀ'..'ൿ' }

/** Highlight colours, index 1..4 (0 = none). Translucent, so the text keeps its contrast on light and dark pages. */
internal fun highlightColor(index: Int): Color = when (index) {
    1 -> AdColors.Warn.copy(alpha = 0.28f)
    2 -> AdColors.Good.copy(alpha = 0.25f)
    3 -> AdColors.Blue.copy(alpha = 0.28f)
    4 -> AdColors.Bad.copy(alpha = 0.25f)
    else -> Color.Transparent
}

internal val HIGHLIGHT_NAMES = listOf("None", "Amber", "Green", "Accent", "Red")

/** Opens [url] in the browser. Returns false when nothing on the phone can open it. */
internal fun openUrl(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/** Opens the system share sheet with plain text. Returns false when nothing on the phone can take it. */
internal fun shareText(context: Context, subject: String, text: String): Boolean = try {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/** Copies plain text. The phone shows its own "copied" note. Returns false when the clipboard is not available. */
internal fun copyText(context: Context, label: String, text: String): Boolean = try {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    if (clipboard == null) false else { clipboard.setPrimaryClip(ClipData.newPlainText(label, text)); true }
} catch (e: RuntimeException) {
    false
}

/**
 * Shows the view model's one-off message in [snackbar]. It is cleared when the snackbar goes away, and also
 * when the screen is left first, so the next screen does not show it again.
 */
@Composable
internal fun FaithMessages(vm: FaithViewModel, message: String?, snackbar: SnackbarHostState) {
    LaunchedEffect(message) {
        if (message != null) {
            try {
                snackbar.showSnackbar(message)
            } finally {
                vm.messageShown(message)
            }
        }
    }
}

/** A plain card that says a piece of content is not there yet, in place of the content. */
@Composable
internal fun NotInstalled(what: String, modifier: Modifier = Modifier, tag: String = "faith_not_installed") {
    AdCard(modifier.testTag(tag)) {
        Text("$what not installed yet", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            "This part of Faith is added with an update of the app. Everything else keeps working.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}

/** English / Malayalam (and "Both" when [both]) as chips. Tags: `<tag>_en`, `<tag>_ml`, `<tag>_both`. */
@Composable
internal fun LangChips(selected: Lang, onSelect: (Lang) -> Unit, modifier: Modifier = Modifier, both: Boolean = false, tag: String = "faith_lang") {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (lang in Lang.entries) {
            if (lang == Lang.BOTH && !both) continue
            FilterChip(
                selected = lang == selected,
                onClick = { onSelect(lang) },
                label = { Text(lang.label) },
                leadingIcon = if (lang == selected) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                colors = selectedChipColors(),
                modifier = Modifier.testTag("${tag}_${lang.key}"),
            )
        }
    }
}

/** "A-" and "A+" for the reading size. */
@Composable
internal fun TextSizeButtons(step: Int, onChange: (Int) -> Unit) {
    IconButton(onClick = { onChange(-1) }, enabled = step > 0, modifier = Modifier.testTag("faith_text_smaller").semantics { contentDescription = "Smaller text" }) {
        Text("A", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
    IconButton(onClick = { onChange(1) }, enabled = step < FaithState.MAX_SIZE, modifier = Modifier.testTag("faith_text_larger").semantics { contentDescription = "Larger text" }) {
        Text("A", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Verses as one flowing paragraph with small verse numbers; a new chapter starts a new paragraph. */
internal fun passageText(verses: List<VerseLine>): AnnotatedString {
    val number = SpanStyle(color = AdColors.BlueSoft, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    return buildAnnotatedString {
        var chapter = -1
        var code = ""
        for (v in verses) {
            val newChapter = v.chapter != chapter || v.code != code
            if (newChapter && length > 0) append("\n\n")
            withStyle(number) { append(if (newChapter && (chapter != -1 || verses.last().chapter != v.chapter)) "${v.chapter}:${v.verse} " else "${v.verse} ") }
            append(v.text.trim())
            append(' ')
            chapter = v.chapter; code = v.code
        }
    }
}

/** A passage read in place: the verses, and plain words for whatever could not be shown. */
@Composable
internal fun PassageBlock(passage: Passage?, sizeStep: Int, translationName: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        when {
            passage == null -> Text("Opening…", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            passage.isEmpty && passage.missingBooks.isNotEmpty() ->
                Text("The Bible text is not installed yet, so this passage cannot be shown here.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
            passage.isEmpty ->
                Text("This passage could not be found in the $translationName. Its numbering may differ from the reference.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
            else -> {
                val size = readingSize(sizeStep)
                Text(passageText(passage.verses), fontSize = size, lineHeight = lineHeight(size, false), color = AdColors.Text)
                Spacer(Modifier.height(6.dp))
                val notes = buildList {
                    add(translationName)
                    if (passage.missingBooks.isNotEmpty()) add("part of it is from a book that is not installed")
                    if (passage.beyondEnd) add("the reference goes beyond the end of the chapter in this translation")
                    if (passage.truncated) add("shortened")
                }
                if (passage.renumbered) {
                    Text(
                        "This psalm is numbered differently in this translation, so the whole psalm is shown. Verses may be numbered differently in this translation.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (passage.absent > 0) {
                    Text(
                        if (passage.absent == 1) "One verse of this passage is not in this translation." else "${passage.absent} verses of this passage are not in this translation.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                Text(notes.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
            }
        }
    }
}

/** Small dim line under a text that had to be shown in the other language. */
@Composable
internal fun OtherLanguageNote(wanted: Lang, modifier: Modifier = Modifier) {
    Text(
        if (wanted == Lang.ML) "Not available in Malayalam yet. Shown in English." else "Not available in English yet. Shown in Malayalam.",
        style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, modifier = modifier.padding(top = 4.dp).testTag("faith_other_language"),
    )
}
