package com.adone.app.feature.knowledge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Flashcard
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.util.Dates
import com.adone.app.feature.knowledge.domain.CardSchedule
import com.adone.app.feature.knowledge.domain.Grade
import com.adone.app.feature.knowledge.domain.Sm2

@Composable
internal fun FlashcardsTab(
    state: KnowledgeUiState,
    vm: KnowledgeViewModel,
    selectedDeck: String?,
    onSelectDeck: (String?) -> Unit,
    onReview: (String) -> Unit,
) {
    var editingCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingCardId by rememberSaveable { mutableStateOf<String?>(null) }
    var renamingDeck by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingDeck by rememberSaveable { mutableStateOf<String?>(null) }

    if (state.cards.isEmpty()) {
        EmptyState(Icons.Filled.Style, "No flashcards yet", "Add a card with a deck name; decks are created from the names you use.")
    } else {
        // A deck that disappeared (renamed or emptied) falls back to showing every card.
        val deck = selectedDeck?.takeIf { name -> state.decks.any { it.name == name } }
        val cards = remember(state.cards, deck) { if (deck == null) state.cards else state.cards.filter { it.deck == deck } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = knowledgeListPadding) {
            item(key = "decks_header") { SectionHeader("Decks") }
            items(state.decks, key = { "deck_${it.name}" }) { d ->
                val selected = d.name == deck
                ListRow(
                    title = d.name,
                    subtitle = "${d.total} ${if (d.total == 1) "card" else "cards"} · " +
                        (if (d.due == 0) "none due" else "${d.due} due today") + if (selected) " · showing below" else "",
                    onClick = { onSelectDeck(if (selected) null else d.name) },
                    onEdit = { renamingDeck = d.name }, onDelete = { deletingDeck = d.name },
                    trailing = if (d.due > 0) ({
                        TextButton(
                            onClick = { onReview(d.name) },
                            modifier = Modifier.testTag("review_${d.name}").semantics { contentDescription = "Review ${d.due} due cards in ${d.name}" },
                        ) { Text("Review") }
                    }) else null,
                )
            }
            item(key = "cards_header") {
                if (deck == null) SectionHeader("All cards")
                else SectionHeader("Cards in $deck", actionLabel = "Show all", onAction = { onSelectDeck(null) })
            }
            items(cards, key = { it.id }) { c ->
                val due = if (Sm2.isDue(c.dueDate, state.today)) "Due now" else "Due ${Dates.relative(c.dueDate, state.today).replaceFirstChar { it.lowercase() }}"
                ListRow(
                    title = c.front,
                    subtitle = listOf(if (deck == null) c.deck else "", c.back.lineSequence().firstOrNull().orEmpty().trim(), due)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    onClick = { editingCardId = c.id }, onEdit = { editingCardId = c.id }, onDelete = { deletingCardId = c.id },
                )
            }
        }
    }

    state.cards.firstOrNull { it.id == editingCardId }?.let { c -> CardForm(c, c.deck, vm, onClose = { editingCardId = null }) }
    state.cards.firstOrNull { it.id == deletingCardId }?.let { c ->
        ConfirmDialog(
            title = "Delete card?", text = "\"${c.front.take(80)}\" will be deleted from ${c.deck}.",
            onConfirm = { vm.deleteCard(c.id); deletingCardId = null }, onDismiss = { deletingCardId = null },
        )
    }
    state.decks.firstOrNull { it.name == renamingDeck }?.let { d ->
        RenameDeckForm(d.name, vm, onClose = { renamingDeck = null }, onRenamed = { new -> if (selectedDeck == d.name) onSelectDeck(new) })
    }
    state.decks.firstOrNull { it.name == deletingDeck }?.let { d ->
        ConfirmDialog(
            title = "Delete deck?",
            text = "\"${d.name}\" and its ${d.total} ${if (d.total == 1) "card" else "cards"} will be deleted.",
            onConfirm = { vm.deleteDeck(d.name); deletingDeck = null }, onDismiss = { deletingDeck = null },
        )
    }
}

@Composable
internal fun CardForm(existing: Flashcard?, initialDeck: String, vm: KnowledgeViewModel, onClose: () -> Unit) {
    var deck by rememberSaveable { mutableStateOf(existing?.deck ?: initialDeck) }
    var front by rememberSaveable { mutableStateOf(existing?.front ?: "") }
    var back by rememberSaveable { mutableStateOf(existing?.back ?: "") }
    var errors by remember { mutableStateOf(CardFormErrors()) }

    FormDialog(
        title = if (existing == null) "New card" else "Edit card",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveCard(existing, deck, front, back)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(deck, { deck = it }, "Deck name", error = errors.deck, maxLength = 60)
        TextInput(front, { front = it }, "Front (question)", error = errors.front, singleLine = false, minLines = 2, maxLength = 1000)
        TextInput(back, { back = it }, "Back (answer)", error = errors.back, singleLine = false, minLines = 2, maxLength = 2000)
    }
}

@Composable
private fun RenameDeckForm(current: String, vm: KnowledgeViewModel, onClose: () -> Unit, onRenamed: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = "Rename deck",
        onDismiss = onClose,
        onSave = {
            error = vm.renameDeck(current, name)
            if (error == null) {
                onRenamed(com.adone.app.feature.knowledge.domain.KnowledgeText.deckName(name))
                onClose()
            }
        },
    ) {
        TextInput(name, { name = it }, "Deck name", error = error, maxLength = 60)
        Text("Renaming to an existing deck's name merges the two decks.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}

/** Full-screen review of the due cards of one deck: front → reveal → grade → next, until none are due. */
@Composable
internal fun ReviewScreen(deck: String, state: KnowledgeUiState, vm: KnowledgeViewModel, onExit: () -> Unit) {
    BackHandler(onBack = onExit)
    ScreenScaffold(title = "Review: $deck", onBack = onExit) { padding ->
        val queue = remember(state.cards, state.today, deck) { state.reviewQueue(deck) }
        val card = queue.firstOrNull()
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> Text("Loading…", color = AdColors.TextDim)
                card == null -> {
                    Spacer(Modifier.height(32.dp))
                    Text("All done", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Text(
                        "No cards are due in this deck right now.", color = AdColors.TextDim,
                        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    )
                    Button(onClick = onExit, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("review_done")) { Text("Back to decks") }
                }
                else -> {
                    // Keyed on the card and its last change so the answer is hidden again for every new showing.
                    var revealed by rememberSaveable(card.id, card.updatedAt) { mutableStateOf(false) }
                    Text("${queue.size} ${if (queue.size == 1) "card" else "cards"} due", color = AdColors.TextDim, style = MaterialTheme.typography.labelLarge)
                    AdCard(Modifier.heightIn(min = 180.dp)) {
                        Text("Front", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                        Text(card.front, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("review_front"))
                        if (revealed) {
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = AdColors.Outline)
                            Spacer(Modifier.height(12.dp))
                            Text("Back", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                            Text(card.back, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("review_back"))
                        }
                    }
                    if (!revealed) {
                        Button(onClick = { revealed = true }, modifier = Modifier.fillMaxWidth().testTag("review_reveal")) { Text("Show answer") }
                    } else {
                        Text("How well did you know it?", color = AdColors.TextDim, style = MaterialTheme.typography.labelLarge)
                        val schedule = CardSchedule(card.ease, card.intervalDays, card.reps, card.dueDate)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Grade.entries.forEach { grade ->
                                val next = Sm2.formatInterval(Sm2.review(schedule, grade, state.today).intervalDays)
                                OutlinedButton(
                                    onClick = { vm.grade(card.id, grade) },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("grade_${grade.label}")
                                        .semantics { contentDescription = "${grade.label}, next review $next" },
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(grade.label, maxLines = 1)
                                        Text(next, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
