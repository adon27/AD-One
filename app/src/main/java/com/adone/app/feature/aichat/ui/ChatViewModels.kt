package com.adone.app.feature.aichat.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.di.AppContainer
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.safely
import com.adone.app.feature.aichat.data.AiChatPrefs
import com.adone.app.feature.aichat.data.ConversationStore
import com.adone.app.feature.aichat.data.ModelDownloads
import com.adone.app.feature.aichat.data.ModelFiles
import com.adone.app.feature.aichat.data.OnlineClient
import com.adone.app.feature.aichat.data.OnlineEvent
import com.adone.app.feature.aichat.domain.ChatDefaults
import com.adone.app.feature.aichat.domain.ChatMessage
import com.adone.app.feature.aichat.domain.Conversation
import com.adone.app.feature.aichat.domain.ConversationRules
import com.adone.app.feature.aichat.domain.Engine
import com.adone.app.feature.aichat.domain.ModelEntry
import com.adone.app.feature.aichat.domain.ModelRouting
import com.adone.app.feature.aichat.domain.Providers
import com.adone.app.feature.aichat.domain.Role
import com.adone.app.feature.aichat.domain.WireMessage
import com.adone.app.feature.aichat.engine.GenParams
import com.adone.app.feature.aichat.engine.LocalEvent
import com.adone.app.feature.aichat.engine.LocalLlm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** What the list screen shows about where answers come from. */
data class EngineStatus(
    val nativeReady: Boolean,
    val installed: List<ModelEntry>,
    val chatModel: ModelEntry?,
    val defaultEngine: Engine,
    val onlineReady: Boolean,
    val providerName: String,
)

data class ChatListState(val loading: Boolean = true, val chats: List<Conversation> = emptyList())

class ChatListViewModel(private val c: AppContainer) : ViewModel() {
    private val ctx: Context = c.appContext
    val prefs = AiChatPrefs(ctx, c.prefsCrypto)

    val state: StateFlow<ChatListState> =
        ConversationStore.observe(ctx).map { ChatListState(false, ConversationRules.sorted(it)) }.stateInVm(viewModelScope, ChatListState())

    var status by mutableStateOf(readStatus())
        private set

    var notice by mutableStateOf<String?>(null)

    init {
        // Downloads finishing elsewhere change what is installed.
        viewModelScope.launch { ModelDownloads.revision.collect { status = readStatus() } }
    }

    fun refresh() { status = readStatus() }

    private fun readStatus(): EngineStatus {
        val installed = ModelFiles.installed(ctx)
        val provider = prefs.providerId
        return EngineStatus(
            nativeReady = LocalLlm.available,
            installed = installed,
            chatModel = ModelRouting.forChat(installed, prefs.preferredModel),
            defaultEngine = prefs.defaultEngine,
            onlineReady = prefs.hasKey(provider) && prefs.model(provider).isNotBlank(),
            providerName = Providers.byId(provider).name,
        )
    }

    fun setDefaultEngine(e: Engine) {
        prefs.defaultEngine = e
        refresh()
    }

    fun delete(id: String) {
        viewModelScope.launch { safely("The chat could not be deleted.") { ConversationStore.delete(ctx, id) }.messageOrNull()?.let { notice = it } }
    }

    fun deleteAll() {
        viewModelScope.launch { safely("The chats could not be deleted.") { ConversationStore.deleteAll(ctx) }.messageOrNull()?.let { notice = it } }
    }
}

/** The answer being written right now. */
data class Streaming(val answer: String = "", val thoughts: String = "", val loadingModel: Boolean = false)

class ChatViewModel(private val c: AppContainer, routeId: String) : ViewModel() {
    private val ctx: Context = c.appContext
    val prefs = AiChatPrefs(ctx, c.prefsCrypto)
    private val online = OnlineClient()

    var chat by mutableStateOf<Conversation?>(null)
        private set
    var streaming by mutableStateOf<Streaming?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
    /** True until the user accepted the notice about sending messages to an online provider. */
    var needsOnlineNotice by mutableStateOf(false)
        private set

    private var job: Job? = null

    init {
        viewModelScope.launch {
            val existing = if (routeId == "new") null else ConversationStore.get(ctx, routeId)
            val conv = existing ?: ConversationRules.newConversation(UUID.randomUUID().toString(), System.currentTimeMillis(), prefs.defaultEngine)
            chat = conv
            needsOnlineNotice = conv.engine == Engine.ONLINE && !prefs.onlineNoticeSeen
        }
    }

    val busy: Boolean get() = job?.isActive == true

    fun acceptOnlineNotice() {
        prefs.onlineNoticeSeen = true
        needsOnlineNotice = false
    }

    fun updateSettings(system: String, temperature: Double, maxTokens: Int, thinking: Boolean, engine: Engine) {
        val cur = chat ?: return
        val next = cur.copy(
            systemPrompt = system.take(ChatDefaults.MAX_SYSTEM_CHARS),
            temperature = ConversationRules.clampTemperature(temperature),
            maxTokens = ConversationRules.clampMaxTokens(maxTokens),
            thinking = thinking,
            engine = engine,
        )
        chat = next
        needsOnlineNotice = engine == Engine.ONLINE && !prefs.onlineNoticeSeen
        if (next.messages.isNotEmpty()) persist(next)
    }

    private fun persist(cv: Conversation) {
        viewModelScope.launch { safely("The chat could not be saved.") { ConversationStore.save(ctx, cv) }.messageOrNull()?.let { notice = it } }
    }

    fun send(text: String): Boolean {
        val cur = chat ?: return false
        val clean = text.trim().take(ChatDefaults.MAX_INPUT_CHARS)
        if (clean.isEmpty() || busy) return false
        if (cur.engine == Engine.ONLINE && needsOnlineNotice) return false
        val now = System.currentTimeMillis()
        val title = if (cur.messages.none { it.role == Role.USER }) ConversationRules.titleFrom(clean) else cur.title
        val next = cur.copy(title = title, updatedAt = now, messages = cur.messages + ChatMessage(Role.USER, clean, now))
        chat = next
        persist(next)
        generate(next)
        return true
    }

    /** Asks again for the last answer: drops it (if any) and regenerates from the last user message. */
    fun retry() {
        val cur = chat ?: return
        if (busy) return
        val lastUser = cur.messages.indexOfLast { it.role == Role.USER }
        if (lastUser < 0) return
        val next = cur.copy(messages = cur.messages.subList(0, lastUser + 1), updatedAt = System.currentTimeMillis())
        chat = next
        generate(next)
    }

    fun stop() {
        job?.cancel()
    }

    private fun generate(cv: Conversation) {
        // Failed or stopped answers without text are not sent back to the model.
        val history = cv.messages.filter { it.text.isNotBlank() }.map { WireMessage(it.role.wire, it.text) }
        streaming = Streaming()
        job = viewModelScope.launch {
            val answer = StringBuilder()
            val thoughts = StringBuilder()
            var error: String? = null
            try {
                when (cv.engine) {
                    Engine.LOCAL -> {
                        val model = ModelRouting.forChat(ModelFiles.installed(ctx), prefs.preferredModel)
                        if (!LocalLlm.available) error = "On-device AI is not included in this build of AD ONE yet. You can use Online mode."
                        else if (model == null) error = "No model is downloaded yet. Open Models to download one."
                        else LocalLlm.get(ctx).generate(
                            model, cv.systemPrompt, history, cv.thinking,
                            GenParams(cv.maxTokens, cv.temperature.toFloat()),
                        ).collect { e ->
                            when (e) {
                                LocalEvent.Loading -> streaming = Streaming(loadingModel = true)
                                is LocalEvent.Piece -> {
                                    answer.append(e.answer); thoughts.append(e.thoughts)
                                    streaming = Streaming(answer.toString(), thoughts.toString())
                                }
                                is LocalEvent.Done -> if (e.limit) error = "The answer reached the max tokens limit."
                                is LocalEvent.Failed -> error = e.message
                            }
                        }
                    }
                    Engine.ONLINE -> {
                        val provider = Providers.byId(prefs.providerId)
                        val model = prefs.model(provider.id).let { m ->
                            if (cv.thinking && provider.thinkingSuffix != null && !m.endsWith(provider.thinkingSuffix)) m + provider.thinkingSuffix else m
                        }
                        val wire = listOf(WireMessage("system", cv.systemPrompt.ifBlank { ChatDefaults.SYSTEM_PROMPT })) + history
                        online.stream(prefs.baseUrl(provider.id), prefs.key(provider.id), model, wire, cv.temperature, cv.maxTokens).collect { e ->
                            when (e) {
                                is OnlineEvent.Delta -> {
                                    answer.append(e.content); thoughts.append(e.reasoning)
                                    streaming = Streaming(answer.toString(), thoughts.toString())
                                }
                                is OnlineEvent.Done -> when {
                                    e.truncated -> error = "The answer was longer than AD ONE accepts and was cut off."
                                    e.finishReason == "length" -> error = "The answer reached the max tokens limit."
                                }
                                is OnlineEvent.Failed -> error = e.error.message
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                error = "Stopped."
                throw e
            } catch (t: Throwable) {
                error = "Something went wrong. Please try again."
            } finally {
                withContext(NonCancellable) {
                    val text = answer.toString().trim()
                    val base = chat ?: cv
                    val msg = ChatMessage(Role.ASSISTANT, text, System.currentTimeMillis(), thoughts.toString().trim(), error)
                    val next = base.copy(messages = base.messages + msg, updatedAt = System.currentTimeMillis())
                    chat = next
                    streaming = null
                    runCatching { ConversationStore.save(ctx, next) }
                }
            }
        }
    }

    fun deleteChat(onDone: () -> Unit) {
        val id = chat?.id ?: return
        job?.cancel()
        viewModelScope.launch { safely("The chat could not be deleted.") { ConversationStore.delete(ctx, id) }.messageOrNull()?.let { notice = it } ?: onDone() }
    }
}

/** Models screen: catalogue, device check, download state. */
class ModelsViewModel(private val c: AppContainer) : ViewModel() {
    private val ctx: Context = c.appContext
    val prefs = AiChatPrefs(ctx, c.prefsCrypto)

    var wifiOnly by mutableStateOf(prefs.wifiOnly)
        private set
    var preferred by mutableStateOf(prefs.preferredModel)
        private set
    var notice by mutableStateOf<String?>(null)

    val totalRam: Long = ModelFiles.totalRam(ctx)
    var freeBytes by mutableStateOf(ModelFiles.freeBytes(ctx))
        private set

    val states = ModelDownloads.observe(ctx) { prefs.wifiOnly }
        .stateInVm(viewModelScope, emptyMap())

    val loadedId: StateFlow<String?>? = if (LocalLlm.available) LocalLlm.get(ctx).loaded else null

    init {
        viewModelScope.launch { ModelDownloads.revision.collect { freeBytes = ModelFiles.freeBytes(ctx) } }
    }

    fun changeWifiOnly(v: Boolean) { prefs.wifiOnly = v; wifiOnly = v }

    fun changePreferred(id: String?) { prefs.preferredModel = id; preferred = id }

    fun download(e: ModelEntry) {
        ModelDownloads.start(ctx, e, prefs.wifiOnly)?.let { notice = it }
    }

    fun pause(e: ModelEntry) = ModelDownloads.pause(ctx, e)

    fun cancel(e: ModelEntry) = ModelDownloads.cancel(ctx, e)

    fun delete(e: ModelEntry) {
        viewModelScope.launch {
            // The model may be in memory: free it before its file goes.
            if (LocalLlm.available && LocalLlm.get(ctx).loaded.value == e.id) LocalLlm.get(ctx).unload()
            ModelDownloads.delete(ctx, e)
            if (prefs.preferredModel == e.id) changePreferred(null)
            freeBytes = ModelFiles.freeBytes(ctx)
        }
    }

    fun unloadNow() {
        viewModelScope.launch { if (LocalLlm.available) LocalLlm.get(ctx).unload() }
    }
}
