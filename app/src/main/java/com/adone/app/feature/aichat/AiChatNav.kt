package com.adone.app.feature.aichat

import android.content.Context
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubHit
import com.adone.app.core.hub.HubSource
import com.adone.app.feature.aichat.data.AiChatPrefs
import com.adone.app.feature.aichat.data.ConversationStore
import com.adone.app.feature.aichat.data.ModelDownloads
import com.adone.app.feature.aichat.data.ModelFiles
import com.adone.app.feature.aichat.domain.ConversationRules
import com.adone.app.feature.aichat.engine.AiChatEngine
import com.adone.app.feature.aichat.engine.LocalLlm
import com.adone.app.feature.aichat.ui.ChatListScreen
import com.adone.app.feature.aichat.ui.ChatScreen
import com.adone.app.feature.aichat.ui.ModelsScreen
import com.adone.app.feature.aichat.ui.OnlineSetupScreen

/** Route of the Apertus AI tool. Every route starting with "aichat" belongs to it. */
const val AICHAT_ROUTE = "aichat"
internal const val AICHAT_CHAT = "aichat/chat"
internal const val AICHAT_MODELS = "aichat/models"
internal const val AICHAT_ONLINE = "aichat/online"

/** Entry point of the Apertus AI tool. */
fun NavGraphBuilder.aiChatGraph(nav: NavHostController) {
    composable(AICHAT_ROUTE) {
        ChatListScreen(
            onBack = { nav.popBackStack() },
            onOpen = { id -> nav.navigate("$AICHAT_CHAT/$id") },
            onModels = { nav.navigate(AICHAT_MODELS) },
            onOnline = { nav.navigate(AICHAT_ONLINE) },
        )
    }
    composable("$AICHAT_CHAT/{id}") { entry ->
        val id = entry.arguments?.getString("id").orEmpty()
        ChatScreen(
            id = id,
            onBack = { nav.popBackStack() },
            onModels = { nav.navigate(AICHAT_MODELS) },
            onOnline = { nav.navigate(AICHAT_ONLINE) },
        )
    }
    composable(AICHAT_MODELS) { ModelsScreen(onBack = { nav.popBackStack() }) }
    composable(AICHAT_ONLINE) { OnlineSetupScreen(onBack = { nav.popBackStack() }) }
}

/** Chats in the app-wide search, by title only. Message text is never searched or shown outside the tool. */
object AiChatHub : HubSource {
    override val name: String = AICHAT_ROUTE

    override suspend fun search(c: AppContainer, query: String, limit: Int): List<HubHit> =
        ConversationRules.search(ConversationStore.all(c.appContext), query, limit).map {
            HubHit(source = name, id = it.id, title = it.title, detail = "AI chat", route = "$AICHAT_CHAT/${it.id}", updatedAt = it.updatedAt)
        }
}

/** Start-up and "Erase all data" hooks. Call these from the app (see the integration notes in the report). */
object AiChat {
    /** Folders under filesDir that "Erase all data" must delete. */
    val ERASE_DIRS = listOf(ConversationStore.FOLDER, ModelFiles.FOLDER)
    const val ERASE_PREFS = AiChatPrefs.PREFS

    /** From Application.onCreate: makes the on-device model available to other features through core.ai.AiEngine. */
    fun install(context: Context) {
        AiChatEngine.install(context)
    }

    /**
     * From "Erase all data", BEFORE the folders above are deleted: stops downloads and frees the loaded model.
     * Blocking for at most the end of a running generation; call it from a background dispatcher.
     */
    suspend fun eraseAll(context: Context) {
        runCatching { ModelDownloads.cancelAll(context) }
        runCatching { if (LocalLlm.available) LocalLlm.get(context).unload() }
        runCatching { java.io.File(context.filesDir, ModelFiles.FOLDER).deleteRecursively() }
        runCatching { ConversationStore.forget(context) }
        runCatching { context.getSharedPreferences(AiChatPrefs.PREFS, Context.MODE_PRIVATE).edit().clear().commit() }
    }
}
