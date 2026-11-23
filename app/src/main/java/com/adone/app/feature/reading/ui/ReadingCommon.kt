package com.adone.app.feature.reading.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Church
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.CardText
import com.adone.app.feature.reading.domain.IdeaCard

internal fun categoryIcon(key: String): ImageVector = when (key) {
    "habits" -> Icons.Filled.CheckCircle
    "mind" -> Icons.Filled.Psychology
    "money" -> Icons.Filled.Savings
    "health" -> Icons.Filled.Spa
    "thinking" -> Icons.Filled.Lightbulb
    "philosophy" -> Icons.Filled.SelfImprovement
    "science" -> Icons.Filled.Science
    "history" -> Icons.Filled.Public
    "people" -> Icons.Filled.Forum
    "creativity" -> Icons.Filled.Brush
    "future" -> Icons.Filled.Memory
    "faith" -> Icons.Filled.Church
    "work" -> Icons.Filled.Work
    "family" -> Icons.Filled.FamilyRestroom
    "more" -> Icons.Filled.MoreHoriz
    else -> Icons.Filled.AutoStories
}

/**
 * Shows the view model's one-off message in [snackbar]. It is cleared when the snackbar goes away, and also
 * when the screen is left first (the effect is cancelled), so the next screen does not show it again.
 */
@Composable
internal fun ReadingMessages(vm: ReadingViewModel, message: String?, snackbar: SnackbarHostState) {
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

/** Opens the system share sheet with the card as plain text. Returns false when nothing on the phone can take it. */
internal fun shareCard(context: Context, card: IdeaCard, book: Book?): Boolean = try {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, card.title)
        .putExtra(Intent.EXTRA_TEXT, CardText.share(card, book))
    context.startActivity(Intent.createChooser(send, "Share idea").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/** The reminder that sits under every book: these cards introduce a book, they do not stand in for it. */
@Composable
internal fun IntroductionNote(modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 12.dp)) {
        Text(
            "These cards are AD ONE's own short introductions to ideas in each book, written to make you curious. " +
                "They are not a summary and not a replacement. If an idea stays with you, read the book: the author says it better, and says much more.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}
