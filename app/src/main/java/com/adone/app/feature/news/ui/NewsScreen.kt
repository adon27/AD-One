package com.adone.app.feature.news.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.news.data.NewsError
import com.adone.app.feature.news.data.NewsRepository
import com.adone.app.feature.news.domain.NewsSections
import com.adone.app.feature.news.domain.NewsText
import com.adone.app.feature.news.domain.Story
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Starts an external activity. Returns false when no installed app can handle it. */
private fun launch(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
} catch (e: RuntimeException) { // an address the system refuses, or one too large to hand over
    false
}

private const val PRIVACY_NOTE =
    "Daily News is one of the few tools in AD ONE that use the internet. Headlines come from Google News and from " +
        "The Hindu, BBC News, The Indian Express and Onmanorama. Like any website, they see each request: your IP address " +
        "and the section or search words, including a town or topic you type here. Nothing from your AD ONE records is sent. " +
        "AD ONE shows only the headline, publisher and time; opening a story hands it to your browser, where the publisher's own site applies."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewsScreen(onBack: () -> Unit) {
    val vm = adViewModel { NewsViewModel(NewsRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun say(text: String) { scope.launch { snackbar.showSnackbar(text) } }

    var personalising by rememberSaveable { mutableStateOf(false) }
    // Relative times ("2 h ago") move on while the screen stays open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    fun open(story: Story) {
        // The link was checked when it was parsed and again when read from the cache; this is the last gate before another app gets it.
        val link = NewsText.safeLink(story.item.link)
        val view = link?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)).addCategory(Intent.CATEGORY_BROWSABLE) }
        if (view == null || !launch(context, view)) say("No browser on this phone can open this story.")
    }

    fun share(story: Story) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, story.item.title)
            .putExtra(Intent.EXTRA_TEXT, NewsText.shareText(story.item))
        if (!launch(context, Intent.createChooser(send, "Share link"))) say("No app can share this.")
    }

    fun copy(story: Story) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) { say("Copying is not available on this device."); return }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("News link", story.item.link))
            say("Link copied")
        } catch (e: RuntimeException) {
            say("The link could not be copied.")
        }
    }

    val current = state.current()
    val failure = current.error
    val isToday = state.selected == NewsSections.TODAY
    val hasStories = if (isToday) state.briefing.isNotEmpty() else current.stories.isNotEmpty()

    ScreenScaffold(
        title = "Daily News", onBack = onBack, snackbar = snackbar,
        actions = {
            IconButton(onClick = { vm.refresh() }, enabled = !current.loading, modifier = Modifier.testTag("news_refresh")) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh news")
            }
            IconButton(onClick = { personalising = true }, modifier = Modifier.testTag("news_personalise")) {
                Icon(Icons.Filled.Tune, contentDescription = "Choose sections, your town and topics")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            NewsTabs(state.tabs, state.selected, onSelect = { vm.select(it) })
            // Each tab is its own list: its own scroll position and its own entrance.
            key(state.selected) {
                PullToRefreshBox(isRefreshing = current.refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    ) {
                        if (!state.privacySeen) {
                            item(key = "privacy") { PrivacyCard(onOk = { vm.dismissPrivacy() }) }
                        }
                        if (hasStories) {
                            item(key = "status") { StatusLine(current, now) }
                        }
                        when {
                            hasStories && isToday -> {
                                var index = 0
                                state.briefing.forEach { section ->
                                    val hasTab = state.tabs.any { it.key == section.key }
                                    item(key = "h:${section.key}") {
                                        SectionHeader(
                                            section.title,
                                            actionLabel = if (hasTab) "More" else null,
                                            onAction = if (hasTab) ({ vm.select(section.key) }) else null,
                                        )
                                    }
                                    val first = index
                                    itemsIndexed(section.stories, key = { _, story -> "s:${section.key}:${story.item.link}" }) { i, story ->
                                        val position = first + i
                                        StoryRow(
                                            story, position, featured = position == 0, label = if (position == 0) "Top story" else null, now = now,
                                            onOpen = { open(story) }, onSave = { vm.saveToNotes(story) }, onShare = { share(story) }, onCopy = { copy(story) },
                                        )
                                    }
                                    index += section.stories.size
                                }
                                if (state.place.isBlank()) {
                                    item(key = "local_hint") {
                                        TextButton(onClick = { personalising = true }, modifier = Modifier.padding(top = 8.dp)) {
                                            Text("Add your town or district for local news")
                                        }
                                    }
                                }
                            }
                            hasStories -> {
                                itemsIndexed(current.stories, key = { _, story -> "s:${story.item.link}" }) { i, story ->
                                    StoryRow(
                                        story, i, featured = i == 0, label = null, now = now,
                                        onOpen = { open(story) }, onSave = { vm.saveToNotes(story) }, onShare = { share(story) }, onCopy = { copy(story) },
                                    )
                                }
                            }
                            // Not looked at the cache yet, or downloading with nothing to show: placeholders in the shape of the list.
                            !current.checked || current.loading -> {
                                item(key = "skeleton_top") {
                                    ShimmerBlock(Modifier.padding(vertical = 4.dp).semantics { contentDescription = "Loading stories" }, height = 148.dp)
                                }
                                items(5, key = { "skeleton_$it" }) { ShimmerBlock(Modifier.padding(vertical = 4.dp).clearAndSetSemantics {}, height = 64.dp) }
                            }
                            failure != null -> item(key = "error") { ErrorCard(failure, onRetry = { vm.refresh() }) }
                            else -> item(key = "empty") {
                                EmptyState(Icons.Filled.Newspaper, "No stories yet", "Pull down or tap refresh to load the latest headlines.")
                            }
                        }
                    }
                }
            }
        }
    }

    if (personalising) {
        PersonaliseDialog(state, onSave = { place, topics, hidden -> vm.applySettings(place, topics, hidden) }, onClose = { personalising = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsTabs(tabs: List<NewsTab>, selected: String, onSelect: (String) -> Unit) {
    PrimaryScrollableTabRow(
        selectedTabIndex = tabs.indexOfFirst { it.key == selected }.coerceAtLeast(0),
        containerColor = AdColors.Black, contentColor = AdColors.Blue, edgePadding = 8.dp,
    ) {
        tabs.forEach { tab ->
            Tab(
                selected = tab.key == selected, onClick = { onSelect(tab.key) },
                // A custom topic can be 60 characters; a tab that long would push every other tab off screen.
                text = { Text(if (tab.title.length > 22) tab.title.take(21) + "…" else tab.title, maxLines = 1) },
                selectedContentColor = AdColors.Blue, unselectedContentColor = AdColors.TextDim,
                modifier = Modifier.testTag("news_tab_${tab.key}"),
            )
        }
    }
}

@Composable
private fun PrivacyCard(onOk: () -> Unit) {
    AdCard(Modifier.padding(vertical = 4.dp)) {
        Text("Where the news comes from", style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(PRIVACY_NOTE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextButton(onClick = onOk, modifier = Modifier.align(Alignment.End).testTag("news_privacy_ok")) { Text("OK") }
    }
}

/** Above the stories: how old they are, or a banner when they could not be refreshed and are the saved copy. */
@Composable
private fun StatusLine(section: SectionUi, now: Long) {
    val age = section.fetchedAt?.let { NewsText.relative(it, now) }.orEmpty()
    val error = section.error
    if (error != null) {
        AdCard(Modifier.padding(vertical = 4.dp).testTag("news_banner").semantics { liveRegion = LiveRegionMode.Polite }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CloudOff, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        if (error == NewsError.OFFLINE) "You are offline" else "Not refreshed: ${error.title.lowercase()}",
                        style = MaterialTheme.typography.titleSmall, color = AdColors.Warn,
                    )
                    Text(
                        if (age.isEmpty()) "Showing the stories saved on this phone." else "Showing the stories saved $age.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
        }
    } else {
        val parts = listOfNotNull(
            if (age.isEmpty()) null else "Updated $age",
            section.via.takeIf { it.isNotBlank() && it != "Google News" }?.let { "from $it" },
            if (section.loading) "updating…" else null,
        )
        Text(
            parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            modifier = Modifier.padding(vertical = 4.dp).testTag("news_updated"),
        )
    }
}

@Composable
private fun ErrorCard(error: NewsError, onRetry: () -> Unit) {
    AdCard(Modifier.padding(vertical = 4.dp).testTag("news_error")) {
        Text(error.title, style = MaterialTheme.typography.titleSmall, color = AdColors.Warn)
        Text(error.message, style = MaterialTheme.typography.bodyMedium)
        Text("There are no saved stories for this section yet.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

/**
 * One story. The whole row is a single button for a screen reader ("headline, publisher, time"): tap opens
 * the publisher's page in the browser, long-press or the overflow button offers the other actions.
 * The featured row is a card with larger type and the one-sentence summary; the rest are compact.
 */
@Composable
private fun StoryRow(
    story: Story, index: Int, featured: Boolean, label: String?, now: Long,
    onOpen: () -> Unit, onSave: () -> Unit, onShare: () -> Unit, onCopy: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val spoken = NewsText.spoken(story, now)
    val shape = if (featured) MaterialTheme.shapes.medium else MaterialTheme.shapes.small
    Column(Modifier.enterStagger(index, key = story.item.link)) {
        Row(
            Modifier.fillMaxWidth()
                .padding(vertical = if (featured) 4.dp else 0.dp)
                .clip(shape)
                .then(if (featured) Modifier.background(AdColors.Surface1).border(1.dp, AdColors.Hairline, shape) else Modifier)
                .combinedClickable(
                    onClick = onOpen, onClickLabel = "Open in your browser",
                    onLongClick = { menu = true }, onLongClickLabel = "More options", role = Role.Button,
                )
                .semantics { contentDescription = spoken }
                .testTag("news_item_$index")
                .padding(start = if (featured) 16.dp else 4.dp, top = if (featured) 16.dp else 12.dp, bottom = if (featured) 16.dp else 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // The row speaks for its texts (see contentDescription above), so they are not read a second time.
            Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                if (label != null) {
                    Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = AdColors.Blue, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    story.item.title,
                    style = if (featured) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                    fontWeight = if (featured) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = if (featured) 6 else 4, overflow = TextOverflow.Ellipsis,
                )
                if (featured && story.item.snippet.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(story.item.snippet, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                val byline = NewsText.byline(story, now)
                if (byline.isNotEmpty()) {
                    Spacer(Modifier.height(if (featured) 10.dp else 4.dp))
                    Text(byline, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for ${story.item.title}" }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Save to notes") }, onClick = { menu = false; onSave() }, modifier = Modifier.testTag("news_save_note"))
                    DropdownMenuItem(text = { Text("Share link") }, onClick = { menu = false; onShare() }, modifier = Modifier.testTag("news_share_link"))
                    DropdownMenuItem(text = { Text("Copy link") }, onClick = { menu = false; onCopy() }, modifier = Modifier.testTag("news_copy_link"))
                }
            }
        }
        if (!featured) HorizontalDivider(color = AdColors.Hairline)
    }
}

/** Text field with its own test tag (the shared TextInput derives its tag from the label). */
@Composable
private fun NewsField(
    value: String, onValueChange: (String) -> Unit, label: String, tag: String,
    modifier: Modifier = Modifier, placeholder: String? = null, error: String? = null, hint: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= NewsSections.MAX_QUERY && '\n' !in it) onValueChange(it) },
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = error != null,
        supportingText = when {
            error != null -> ({ Text(error, color = AdColors.Bad, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) })
            hint != null -> ({ Text(hint, color = AdColors.TextDim) })
            else -> null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = modifier.fillMaxWidth().testTag(tag).semantics { if (error != null) error(error) },
    )
}

/**
 * The few settings of this tool: the town for the Local tab, custom search topics, and which built-in
 * sections are shown. Everything is a draft until Save; Cancel changes nothing.
 */
@Composable
private fun PersonaliseDialog(state: NewsUiState, onSave: (String, List<String>, Set<String>) -> String?, onClose: () -> Unit) {
    var place by rememberSaveable { mutableStateOf(state.place) }
    // Lists are kept as one line per entry so they survive rotation without a custom saver.
    var topicsText by rememberSaveable { mutableStateOf(state.topics.joinToString("\n")) }
    var hiddenText by rememberSaveable { mutableStateOf(state.hidden.joinToString("\n")) }
    var topic by rememberSaveable { mutableStateOf("") }
    var placeError by remember { mutableStateOf<String?>(null) }
    var topicError by remember { mutableStateOf<String?>(null) }
    val topics = topicsText.split('\n').filter { it.isNotBlank() }
    val hidden = hiddenText.split('\n').filter { it.isNotBlank() }.toSet()

    /** Adds the typed topic to the draft. Returns the new list, or null (with a field error) when it cannot be added. */
    fun addTopic(): List<String>? {
        val clean = NewsSections.cleanQuery(topic)
        val problem = when {
            clean == null -> "Type at least two letters"
            topics.any { it.equals(clean, ignoreCase = true) } -> "You already have this topic"
            topics.size >= NewsSections.MAX_TOPICS -> "You can have up to ${NewsSections.MAX_TOPICS} topics. Remove one first."
            else -> null
        }
        topicError = problem
        if (clean == null || problem != null) return null
        val next = topics + clean
        topicsText = next.joinToString("\n")
        topic = ""
        return next
    }

    fun save() {
        // A topic that was typed but not added yet is added by Save, so it is not silently lost.
        val all = if (topic.isBlank()) topics else addTopic() ?: return
        val problem = onSave(place, all, hidden)
        placeError = problem
        if (problem == null) onClose()
    }

    FormDialog(title = "Personalise news", onDismiss = onClose, onSave = { save() }) {
        NewsField(
            place, { place = it; placeError = null }, label = "Your town or district", tag = "news_local_place",
            placeholder = "For example: Kochi", error = placeError,
            hint = "Adds a Local tab. The name is sent to Google News as a search. Leave empty for no Local tab.",
        )
        Row(verticalAlignment = Alignment.Top) {
            NewsField(
                topic, { topic = it; topicError = null }, label = "Add a topic", tag = "news_topic_input",
                modifier = Modifier.weight(1f), placeholder = "For example: ISRO", error = topicError,
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { addTopic() }, modifier = Modifier.padding(top = 8.dp).testTag("news_add_topic")) { Text("Add") }
        }
        topics.forEach { name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(onClick = { topicsText = topics.filterNot { it == name }.joinToString("\n") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove topic $name", tint = AdColors.TextDim)
                }
            }
        }
        Text("Sections", style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft, fontWeight = FontWeight.SemiBold)
        Text(
            "Today is a digest of Top stories, Kerala, India, World, Technology and AI. A section you turn off is also left out of Today.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        state.hideable.forEach { tab ->
            SwitchRow(
                tab.title, checked = tab.key !in hidden,
                onChange = { on -> hiddenText = (if (on) hidden - tab.key else hidden + tab.key).joinToString("\n") },
            )
        }
    }
}
