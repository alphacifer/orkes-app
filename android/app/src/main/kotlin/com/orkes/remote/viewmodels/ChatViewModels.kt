package com.orkes.remote.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orkes.remote.protocol.ChatEntry
import com.orkes.remote.protocol.ChatEntryEvent
import com.orkes.remote.protocol.ChatId
import com.orkes.remote.protocol.ChatList
import com.orkes.remote.protocol.ChatStatusEvent
import com.orkes.remote.protocol.ChatSummary
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.OpenedChat
import com.orkes.remote.protocol.PermissionErrorCode
import com.orkes.remote.protocol.json
import com.orkes.remote.tunnel.RpcException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.UUID
import kotlin.coroutines.coroutineContext

class ChatsViewModel(private val session: DesktopSession, private val project: String) :
    LoadingViewModel<List<ChatSummary>>() {
    override suspend fun fetch(): List<ChatSummary> = session.call(
        "chats.list",
        buildJsonObject { put("project", JsonPrimitive(project)) },
        ChatList.serializer(),
    ).chats
}

data class ChatState(
    val entries: List<ChatEntry> = emptyList(),
    /** `idle`, `working` or `waiting`. */
    val state: String = "idle",
    val loading: Boolean = true,
    val sending: Boolean = false,
    val error: String? = null,
) {
    val working: Boolean get() = state != "idle"
}

/**
 * Each request that changes something carries an id made once, so a repeat
 * after a reconnect runs once.
 * `chat` null is a new chat, started by its first message.
 */
class ChatViewModel(private val session: DesktopSession, private val project: String, chat: String?) : ViewModel() {
    private val _state = MutableStateFlow(ChatState(loading = chat != null))
    val state: StateFlow<ChatState> = _state.asStateFlow()
    var chat: String? = chat
        private set

    /** The index of the first entry shown in the desktop's chat. */
    private var first = 0

    suspend fun follow() {
        while (coroutineContext.isActive) {
            val chat = chat
            if (chat == null) {
                delay(300)
                continue
            }
            try {
                val connection = session.open()
                val opened = connection.call(
                    "chat.open",
                    buildJsonObject { put("chat", JsonPrimitive(chat)) },
                    OpenedChat.serializer(),
                )
                first = opened.first
                _state.update { it.copy(entries = opened.entries, state = opened.state, loading = false, error = null) }
                connection.notifications.collect(::apply)
                session.close()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(loading = false, error = explain(error)) }
                session.close()
            }
            delay(2_000)
        }
    }

    fun startFollowing() {
        viewModelScope.launch { follow() }
    }

    suspend fun send(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        _state.update { it.copy(sending = true) }
        return try {
            val answer = session.call(
                "chat.send",
                buildJsonObject {
                    put("project", JsonPrimitive(project))
                    chat?.let { put("chat", JsonPrimitive(it)) }
                    put("text", JsonPrimitive(trimmed))
                    put("op", JsonPrimitive(UUID.randomUUID().toString()))
                },
                ChatId.serializer(),
            )
            chat = answer.chat
            _state.update { it.copy(sending = false, error = null) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _state.update { it.copy(sending = false, error = explain(error)) }
            false
        }
    }

    suspend fun stop() {
        val chat = chat ?: return
        request("chat.stop", buildJsonObject { put("chat", JsonPrimitive(chat)) })
    }

    suspend fun answer(position: Int, option: String) {
        val chat = chat ?: return
        request(
            "permission.answer",
            buildJsonObject {
                put("chat", JsonPrimitive(chat))
                put("index", JsonPrimitive(first + position))
                put("option", JsonPrimitive(option))
            },
        )
    }

    suspend fun close() {
        val chat = chat ?: return
        runCatching {
            session.call(
                "chat.close",
                buildJsonObject { put("chat", JsonPrimitive(chat)) },
                kotlinx.serialization.json.JsonElement.serializer(),
            )
        }
    }

    fun launch(block: suspend ChatViewModel.() -> Unit) {
        viewModelScope.launch { block() }
    }

    private suspend fun request(method: String, params: Map<String, JsonElement>) {
        try {
            session.call(
                method,
                kotlinx.serialization.json.JsonObject(params + ("op" to JsonPrimitive(UUID.randomUUID().toString()))),
                kotlinx.serialization.json.JsonElement.serializer(),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: RpcException) {
            val message = if (error.error.code == PermissionErrorCode.ALREADY_ANSWERED) "It was already answered." else explain(error)
            _state.update { it.copy(error = message) }
        } catch (error: Exception) {
            _state.update { it.copy(error = explain(error)) }
        }
    }

    internal fun apply(message: Message) {
        when (message.method) {
            "chat.entry" -> {
                val event = runCatching {
                    json.decodeFromJsonElement(ChatEntryEvent.serializer(), message.params!!)
                }.getOrNull() ?: return
                if (event.chat != chat) return
                _state.update { current ->
                    val position = event.index - first
                    val entries = when (position) {
                        in current.entries.indices -> current.entries.toMutableList().also { it[position] = event.entry }
                        current.entries.size -> current.entries + event.entry
                        else -> return@update current
                    }
                    current.copy(entries = entries)
                }
            }
            "chat.status" -> {
                val event = runCatching {
                    json.decodeFromJsonElement(ChatStatusEvent.serializer(), message.params!!)
                }.getOrNull() ?: return
                if (event.chat == chat) _state.update { it.copy(state = event.state) }
            }
        }
    }
}
