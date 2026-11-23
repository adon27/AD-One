package com.adone.app.feature.aichat.data

import android.content.Context
import com.adone.app.core.util.JsonFileStore
import com.adone.app.feature.aichat.domain.ChatDefaults
import com.adone.app.feature.aichat.domain.Conversation
import com.adone.app.feature.aichat.domain.ConversationJson
import kotlinx.coroutines.flow.Flow

/**
 * Chats, kept in `files/aichat/conversations.json` through [JsonFileStore] (atomic writes, a damaged file is
 * set aside and the store starts empty). The folder is not listed in core/backup/ToolData.DIRS, so chats do
 * not travel in AD ONE backups; "Erase all data" deletes the folder and calls [forget].
 */
object ConversationStore {
    const val FOLDER = "aichat"

    private val store = JsonFileStore(
        folder = FOLDER,
        fileName = "conversations.json",
        empty = emptyList<Conversation>(),
        maxBytes = 16L * 1024 * 1024,
        decode = { ConversationJson.decode(it) },
        encode = { ConversationJson.encode(it) },
    )

    fun observe(context: Context): Flow<List<Conversation>> = store.observe(context)

    suspend fun all(context: Context): List<Conversation> = store.read(context)

    suspend fun get(context: Context, id: String): Conversation? = all(context).firstOrNull { it.id == id }

    /** Adds or replaces [c]. When the store is full the oldest chat is dropped to make room. */
    suspend fun save(context: Context, c: Conversation) {
        store.update(context) { list ->
            val others = list.filter { it.id != c.id }
            val kept = if (others.size >= ChatDefaults.MAX_CONVERSATIONS) others.sortedByDescending { it.updatedAt }.take(ChatDefaults.MAX_CONVERSATIONS - 1) else others
            listOf(c.copy(messages = c.messages.takeLast(ChatDefaults.MAX_MESSAGES))) + kept
        }
    }

    suspend fun delete(context: Context, id: String) {
        store.update(context) { list -> if (list.any { it.id == id }) list.filter { it.id != id } else list }
    }

    suspend fun deleteAll(context: Context) {
        store.update(context) { list -> if (list.isEmpty()) list else emptyList() }
    }

    /** After "Erase all data" deleted the folder: open screens show the empty list. */
    fun forget(context: Context) = store.forget(context)
}
