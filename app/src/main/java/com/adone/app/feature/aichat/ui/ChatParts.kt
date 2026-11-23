package com.adone.app.feature.aichat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.feature.aichat.domain.MarkdownLite
import com.adone.app.feature.aichat.domain.MdBlock

/** Clipboard and link helpers. Each returns false instead of throwing when Android refuses. */
internal object ChatActions {
    fun copy(context: Context, text: String): Boolean = try {
        val cm = context.applicationContext.getSystemService(ClipboardManager::class.java)
        if (cm == null) false else { cm.setPrimaryClip(ClipData.newPlainText("AD ONE chat", text)); true }
    } catch (e: RuntimeException) {
        false
    }

    /** Opens a fixed https page (model card, provider docs) in the user's browser. */
    fun open(context: Context, url: String): Boolean = try {
        if (!url.startsWith("https://")) false else {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }
    } catch (e: RuntimeException) {
        false
    }
}

private fun inlineText(text: String, codeBg: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    for (s in MarkdownLite.spans(text)) {
        when {
            s.bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(s.text) }
            s.code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(s.text) }
            else -> append(s.text)
        }
    }
}

/** Markdown-lite answer: paragraphs, headings, lists and code blocks with their own Copy button. */
@Composable
internal fun MarkdownText(text: String, onCopy: (String) -> Unit, modifier: Modifier = Modifier) {
    val blocks = remember(text) { MarkdownLite.blocks(text) }
    val codeBg = AdColors.Surface2
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in blocks) {
                when (b) {
                    is MdBlock.Paragraph -> Text(inlineText(b.text, codeBg), style = MaterialTheme.typography.bodyLarge)
                    is MdBlock.Heading -> Text(
                        inlineText(b.text, codeBg),
                        style = if (b.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        b.items.forEachIndexed { i, item ->
                            Row {
                                Text(b.markers.getOrElse(i) { "•" }, color = AdColors.BlueSoft, modifier = Modifier.width(28.dp))
                                Text(inlineText(item, codeBg), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    is MdBlock.Code -> CodeBlock(b, onCopy)
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(b: MdBlock.Code, onCopy: (String) -> Unit) {
    Surface(color = AdColors.Surface2, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(b.language.ifEmpty { "code" }, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, modifier = Modifier.weight(1f))
                IconButton(onClick = { onCopy(b.code) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy code", tint = AdColors.TextDim, modifier = Modifier.size(18.dp))
                }
            }
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                Text(b.code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false)
            }
            if (!b.closed) {
                Spacer(Modifier.padding(top = 4.dp))
                Text("…", color = AdColors.TextDim)
            }
        }
    }
}

internal fun formatGb(bytes: Long): String = if (bytes < 0) "unknown" else "%.1f GB".format(bytes / 1_000_000_000.0)
