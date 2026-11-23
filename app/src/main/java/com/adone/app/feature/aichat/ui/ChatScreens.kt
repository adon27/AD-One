package com.adone.app.feature.aichat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.aichat.domain.ChatDefaults
import com.adone.app.feature.aichat.domain.ChatMessage
import com.adone.app.feature.aichat.domain.Engine
import com.adone.app.feature.aichat.domain.Providers
import com.adone.app.feature.aichat.domain.Role

internal const val ONLINE_NOTICE =
    "In Online mode, every message you send in this chat, the earlier messages of the chat and its system prompt " +
        "are sent over the internet to the provider you chose, with your API key. The provider sees that text, " +
        "your IP address and when you use it, and may store it under its own privacy policy. AD ONE sends " +
        "nothing else: no other app data is ever added to a chat automatically. On-device mode sends nothing."

@Composable
fun ChatListScreen(onBack: () -> Unit, onOpen: (String) -> Unit, onModels: () -> Unit, onOnline: () -> Unit) {
    val vm = adViewModel { ChatListViewModel(it) }
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingAll by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    LaunchedEffect(vm.notice) {
        val text = vm.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.notice = null
    }
    val s = vm.status

    ScreenScaffold(
        title = "Apertus AI",
        onBack = onBack,
        actions = {
            IconButton(onClick = onModels, modifier = Modifier.testTag("aichat_models")) { Icon(Icons.Filled.Download, contentDescription = "Models") }
            IconButton(onClick = onOnline, modifier = Modifier.testTag("aichat_online")) { Icon(Icons.Filled.Cloud, contentDescription = "Online setup") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(
                        text = { Text("Delete all chats", color = AdColors.Bad) },
                        enabled = state.chats.isNotEmpty(),
                        onClick = { menu = false; deletingAll = true },
                        modifier = Modifier.testTag("aichat_delete_all"),
                    )
                }
            }
        },
        fab = { AddFab("New chat") { onOpen("new") } },
        snackbar = snackbar,
    ) { padding ->
        if (state.loading) {
            CenterMessage("Loading…")
            return@ScreenScaffold
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
        ) {
            item(key = "engine") { EngineCard(s, vm::setDefaultEngine, onModels, onOnline) }
            if (state.chats.isEmpty()) {
                item(key = "empty") {
                    EmptyState(Icons.Filled.Forum, "No chats yet", "Ask Apertus anything. On-device chats never leave this phone.")
                }
            } else {
                items(state.chats, key = { it.id }) { c ->
                    ListRow(
                        title = c.title,
                        subtitle = "${c.engine.label} · ${Dates.formatDateTime(c.updatedAt)}",
                        onClick = { onOpen(c.id) },
                        onDelete = { deletingId = c.id },
                        modifier = Modifier.testTag("aichat_row"),
                    )
                }
            }
        }
    }

    state.chats.firstOrNull { it.id == deletingId }?.let { c ->
        ConfirmDialog("Delete chat?", "\"${c.title}\" will be deleted. This cannot be undone.", onConfirm = { vm.delete(c.id); deletingId = null }, onDismiss = { deletingId = null })
    }
    if (deletingAll) {
        ConfirmDialog(
            "Delete all chats?", "All ${state.chats.size} chats will be deleted from this phone. This cannot be undone.",
            confirmLabel = "Delete all", onConfirm = { vm.deleteAll(); deletingAll = false }, onDismiss = { deletingAll = false },
        )
    }
}

@Composable
private fun EngineCard(s: EngineStatus, onEngine: (Engine) -> Unit, onModels: () -> Unit, onOnline: () -> Unit) {
    AdCard(Modifier.padding(vertical = 4.dp)) {
        Text("New chats use", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        ChipRow(Engine.entries, s.defaultEngine, onEngine, label = { it.label }, modifier = Modifier.testTag("aichat_engine"))
        Spacer(Modifier.height(4.dp))
        when (s.defaultEngine) {
            Engine.LOCAL -> {
                val text = when {
                    !s.nativeReady -> "On-device AI is not included in this build yet. You can use Online mode meanwhile."
                    s.chatModel == null -> "No model downloaded. Download the Main (8B) or Mini model to chat offline."
                    else -> "Answers come from ${s.chatModel.name} on this phone. Nothing is sent anywhere."
                }
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (s.chatModel == null) TextButton(onClick = onModels) { Text("Download a model") }
            }
            Engine.ONLINE -> {
                Text(
                    if (s.onlineReady) "Answers come from ${s.providerName}. Messages are sent over the internet."
                    else "Set up a provider and your own API key first.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!s.onlineReady) TextButton(onClick = onOnline) { Text("Set up online") }
            }
        }
    }
}

@Composable
fun ChatScreen(id: String, onBack: () -> Unit, onModels: () -> Unit, onOnline: () -> Unit) {
    val context = LocalContext.current
    val vm = adViewModel(key = "aichat_$id") { ChatViewModel(it, id) }
    val chat = vm.chat
    val streaming = vm.streaming
    val snackbar = remember { SnackbarHostState() }
    var input by rememberSaveable { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(vm.notice) {
        val text = vm.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.notice = null
    }
    val count = chat?.messages?.size ?: 0
    LaunchedEffect(count, streaming?.answer?.length, streaming != null) {
        val last = count + (if (streaming != null) 1 else 0)
        if (last > 0) listState.scrollToItem(last)
    }
    val copy: (String) -> Unit = { if (!ChatActions.copy(context, it)) vm.notice = "The text could not be copied." }

    ScreenScaffold(
        title = chat?.title ?: "Chat",
        onBack = onBack,
        actions = {
            IconButton(onClick = { settings = true }, modifier = Modifier.testTag("aichat_settings")) { Icon(Icons.Filled.Tune, contentDescription = "Chat settings") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Models") }, onClick = { menu = false; onModels() })
                    DropdownMenuItem(text = { Text("Online setup") }, onClick = { menu = false; onOnline() })
                    DropdownMenuItem(text = { Text("Delete chat", color = AdColors.Bad) }, onClick = { menu = false; deleting = true })
                }
            }
        },
        snackbar = snackbar,
    ) { padding ->
        if (chat == null) {
            CenterMessage("Loading…")
            return@ScreenScaffold
        }
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding().navigationBarsPadding()) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "head") {
                    Text(
                        if (chat.engine == Engine.LOCAL) "On this phone · nothing leaves the device"
                        else "Online · ${Providers.byId(vm.prefs.providerId).name} sees this chat",
                        style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim,
                    )
                }
                val lastAssistant = chat.messages.indexOfLast { it.role == Role.ASSISTANT }
                items(chat.messages.size, key = { "m$it" }) { i ->
                    val m = chat.messages[i]
                    MessageView(m, canRetry = i == lastAssistant && streaming == null, onCopy = copy, onRetry = vm::retry)
                }
                if (streaming != null) {
                    item(key = "stream") {
                        if (streaming.loadingModel || (streaming.answer.isEmpty() && streaming.thoughts.isEmpty())) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(if (streaming.loadingModel) "Loading the model… this takes a few seconds." else "Thinking…", color = AdColors.TextDim)
                            }
                        } else {
                            MessageView(
                                ChatMessage(Role.ASSISTANT, streaming.answer, 0, streaming.thoughts),
                                canRetry = false, onCopy = copy, onRetry = {}, live = true,
                            )
                        }
                    }
                }
            }
            InputBar(
                value = input,
                onChange = { input = it },
                busy = streaming != null,
                onSend = { if (vm.send(input)) input = "" },
                onStop = vm::stop,
            )
        }
    }

    if (vm.needsOnlineNotice) {
        ConfirmDialog(
            title = "Sent to ${Providers.byId(vm.prefs.providerId).name}",
            text = ONLINE_NOTICE,
            confirmLabel = "I understand", destructive = false,
            onConfirm = vm::acceptOnlineNotice,
            onDismiss = onBack,
        )
    }
    if (settings && chat != null) {
        ChatSettingsDialog(
            chat = chat,
            onlineThinking = Providers.byId(vm.prefs.providerId).thinkingSuffix != null,
            onDismiss = { settings = false },
            onSave = { sys, t, m, th, e -> vm.updateSettings(sys, t, m, th, e); settings = false },
        )
    }
    if (deleting) {
        ConfirmDialog("Delete chat?", "This chat will be deleted. This cannot be undone.", onConfirm = { deleting = false; vm.deleteChat(onBack) }, onDismiss = { deleting = false })
    }
}

@Composable
private fun MessageView(m: ChatMessage, canRetry: Boolean, onCopy: (String) -> Unit, onRetry: () -> Unit, live: Boolean = false) {
    if (m.role == Role.USER) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(color = AdColors.Surface2, shape = MaterialTheme.shapes.medium, modifier = Modifier.widthIn(max = 320.dp)) {
                Text(m.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(12.dp))
            }
        }
        return
    }
    var showThoughts by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().then(if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)) {
        if (m.thoughts.isNotEmpty()) {
            TextButton(onClick = { showThoughts = !showThoughts }) { Text(if (showThoughts) "Hide thinking" else "Show thinking") }
            if (showThoughts) Text(m.thoughts, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        if (m.text.isNotEmpty()) MarkdownText(m.text, onCopy)
        if (m.error != null) Text(m.error, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn, modifier = Modifier.padding(top = 4.dp))
        if (!live) {
            Row {
                if (m.text.isNotEmpty()) {
                    IconButton(onClick = { onCopy(m.text) }, modifier = Modifier.testTag("aichat_copy")) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Copy answer", tint = AdColors.TextDim, modifier = Modifier.size(18.dp))
                    }
                }
                if (canRetry) {
                    IconButton(onClick = onRetry, modifier = Modifier.testTag("aichat_retry")) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Ask again", tint = AdColors.TextDim, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun InputBar(value: String, onChange: (String) -> Unit, busy: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
        OutlinedTextField(
            value = value,
            onValueChange = { if (it.length <= ChatDefaults.MAX_INPUT_CHARS) onChange(it) },
            placeholder = { Text("Message Apertus") },
            maxLines = 6,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.weight(1f).testTag("aichat_input"),
        )
        Spacer(Modifier.width(8.dp))
        if (busy) {
            FilledIconButton(onClick = onStop, modifier = Modifier.testTag("aichat_stop")) { Icon(Icons.Filled.Stop, contentDescription = "Stop") }
        } else {
            FilledIconButton(onClick = onSend, enabled = value.isNotBlank(), modifier = Modifier.testTag("aichat_send")) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun ChatSettingsDialog(
    chat: com.adone.app.feature.aichat.domain.Conversation,
    onlineThinking: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Double, Int, Boolean, Engine) -> Unit,
) {
    var system by remember { mutableStateOf(chat.systemPrompt) }
    var temp by remember { mutableStateOf(chat.temperature.toString()) }
    var max by remember { mutableStateOf(chat.maxTokens.toString()) }
    var thinking by remember { mutableStateOf(chat.thinking) }
    var engine by remember { mutableStateOf(chat.engine) }
    var tempError by remember { mutableStateOf<String?>(null) }
    var maxError by remember { mutableStateOf<String?>(null) }
    val thinkingAvailable = engine == Engine.LOCAL || onlineThinking

    FormDialog(
        title = "Chat settings",
        onDismiss = onDismiss,
        onSave = {
            val t = temp.toDoubleOrNull()
            val m = max.toIntOrNull()
            tempError = if (t == null || t < 0 || t > 2) "Use a value from 0 to 2" else null
            maxError = if (m == null || m < 16 || m > ChatDefaults.MAX_TOKENS_LIMIT) "Use 16 to ${ChatDefaults.MAX_TOKENS_LIMIT}" else null
            if (tempError == null && maxError == null) onSave(system, t!!, m!!, thinking && thinkingAvailable, engine)
        },
    ) {
        Text("Answers from", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        ChipRow(Engine.entries, engine, { engine = it }, label = { it.label })
        TextInput(system, { system = it }, "System prompt", singleLine = false, minLines = 3, maxLength = ChatDefaults.MAX_SYSTEM_CHARS)
        TextButton(onClick = { system = ChatDefaults.SYSTEM_PROMPT }) { Text("Use the default prompt") }
        NumberInput(temp, { temp = it }, "Temperature (0 to 2)", error = tempError, decimal = true)
        Text("Lower is more focused, higher is more varied.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        NumberInput(max, { max = it }, "Max tokens", error = maxError)
        if (thinkingAvailable) {
            SwitchRow(
                "Thinking", thinking, { thinking = it },
                description = if (engine == Engine.LOCAL) "The model reasons first (shown folded), then answers. Slower."
                else "Uses the provider's \"-thinking\" model variant.",
            )
        }
    }
}
