package com.orkes.remote.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orkes.remote.protocol.ChatChoices
import com.orkes.remote.protocol.ChatDeltaEvent
import com.orkes.remote.protocol.ChatEntry
import com.orkes.remote.protocol.ChatEntryEvent
import com.orkes.remote.protocol.ChatId
import com.orkes.remote.protocol.ChatList
import com.orkes.remote.protocol.ChatStatusEvent
import com.orkes.remote.protocol.ChatSummary
import com.orkes.remote.protocol.ChoiceOption
import com.orkes.remote.protocol.ChoicePicker
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.ModelChoice
import com.orkes.remote.protocol.OpenedChat
import com.orkes.remote.protocol.PermissionErrorCode
import com.orkes.remote.protocol.RpcErrorCode
import com.orkes.remote.protocol.json
import com.orkes.remote.tunnel.RpcException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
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
    /**
     * The messages sent that the desktop's chat does not show yet: on their
     * way, or waiting there for the turn under way to end.
     */
    val pending: List<String> = emptyList(),
    /** `idle`, `working` or `waiting`. */
    val state: String = "idle",
    val loading: Boolean = true,
    val sending: Boolean = false,
    val error: String? = null,
    val choices: ChatChoices? = null,
    /** The desktop is too old to say what can be chosen. */
    val desktopTooOld: Boolean = false,
    /**
     * A new session waits for its choices: a desktop that has none to give
     * is too old to start one, and would start a chat.
     */
    val needsChoices: Boolean = false,
) {
    val working: Boolean get() = state != "idle"

    /** What goes on while no reply is being written; null when nothing does, or the agent waits for leave. */
    val activity: String?
        get() = when {
            state == "idle" -> if (pending.isEmpty()) null else "Sending…"
            state == "waiting" -> null
            else -> when (entries.lastOrNull()?.kind) {
                "agent" -> null
                "thought" -> "Thinking…"
                else -> "Working…"
            }
        }
    val canSend: Boolean get() = !sending && (!needsChoices || choices != null)
}

/**
 * Each request that changes something carries an id made once, so a repeat
 * after a reconnect runs once.
 * `chat` null is a new chat, or a new Orchestrator session when `kind` is
 * `orchestrator`, started by its first message.
 */
class ChatViewModel(
    private val session: DesktopSession,
    private val project: String,
    chat: String?,
    private val kind: String = "chat",
) : ViewModel() {
    private val _state = MutableStateFlow(
        ChatState(loading = chat != null, needsChoices = chat == null && kind != "chat"),
    )
    val state: StateFlow<ChatState> = _state.asStateFlow()
    var chat: String? = chat
        private set

    /** The index of the first entry shown in the desktop's chat. */
    private var first = 0

    suspend fun follow() {
        var settled = false
        while (coroutineContext.isActive) {
            val chat = chat
            if (chat == null) {
                if (!settled) settled = loadChoices()
                delay(if (settled) 300 else 1_000)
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
                _state.update {
                    it.copy(
                        entries = opened.entries,
                        pending = it.pending.without(opened.entries),
                        state = opened.state,
                        loading = false,
                        error = null,
                    )
                }
                // The choices are read beside the entries, which do not wait for them.
                coroutineScope {
                    val scope = this
                    scope.launch { loadChoices() }
                    connection.notifications.collect { message ->
                        if (message.method == "chat.choices_changed") {
                            scope.launch { loadChoices() }
                        } else {
                            apply(message)
                        }
                    }
                    scope.coroutineContext.cancelChildren()
                }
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
        if (trimmed.isEmpty() || !_state.value.canSend) return false
        // It shows at once, before the desktop has it.
        _state.update { it.copy(sending = true, pending = it.pending + trimmed) }
        return try {
            val answer = session.call(
                "chat.send",
                JsonObject(target() + ("text" to JsonPrimitive(trimmed)) + op()),
                ChatId.serializer(),
            )
            chat = answer.chat
            _state.update { it.copy(sending = false, error = null, needsChoices = false) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _state.update { it.copy(sending = false, pending = it.pending - trimmed, error = explain(error)) }
            false
        }
    }

    /** The chat a request is about: this one, or the new one it would start. */
    private fun target(): Map<String, JsonElement> = chat?.let { mapOf("chat" to JsonPrimitive(it)) }
        ?: mapOf("project" to JsonPrimitive(project), "kind" to JsonPrimitive(kind))

    private fun op(): Pair<String, JsonElement> = "op" to JsonPrimitive(UUID.randomUUID().toString())

    /**
     * Reads what can be chosen; false to ask again later: the desktop is out
     * of reach, or still reads its accounts. A desktop too old to say leaves
     * a chat without choices.
     */
    suspend fun loadChoices(): Boolean = try {
        val read = session.call("chat.choices", JsonObject(target()), ChatChoices.serializer())
        _state.update { it.copy(choices = read, desktopTooOld = false, error = if (chat == null) null else it.error) }
        !read.reading
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: RpcException) {
        if (error.error.code != RpcErrorCode.METHOD_NOT_FOUND) {
            _state.update { it.copy(error = explain(error)) }
        } else {
            _state.update {
                it.copy(
                    desktopTooOld = true,
                    error = if (it.needsChoices) "Update Orkes on the desktop to start a session from here." else it.error,
                )
            }
        }
        true
    } catch (error: Exception) {
        _state.update { it.copy(error = explain(error)) }
        false
    }

    suspend fun choose(option: ChoiceOption, picker: ChoicePicker) {
        val choice = option.choice?.let { json.encodeToJsonElement(ModelChoice.serializer(), it) } ?: JsonNull
        change("chat.choose", target() + ("role" to JsonPrimitive(picker.role)) + ("choice" to choice))
    }

    /** Has `role`, `planning` or `execution`, get the next message. */
    suspend fun sendNextTo(role: String) = change("chat.next", target() + ("role" to JsonPrimitive(role)))

    private suspend fun change(method: String, params: Map<String, JsonElement>) {
        try {
            val now = session.call(method, JsonObject(params + op()), ChatChoices.serializer())
            _state.update { it.copy(choices = now, error = null) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _state.update { it.copy(error = explain(error)) }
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
                val event = read(message, ChatEntryEvent.serializer()) ?: return
                if (event.chat != chat) return
                _state.update { current ->
                    val position = event.index - first
                    val entries = when (position) {
                        in current.entries.indices -> current.entries.toMutableList().also { it[position] = event.entry }
                        current.entries.size -> current.entries + event.entry
                        else -> return@update current
                    }
                    val isNew = current.entries.getOrNull(position) != event.entry
                    current.copy(
                        entries = entries,
                        pending = if (isNew) current.pending.without(listOf(event.entry)) else current.pending,
                    )
                }
            }
            "chat.delta" -> {
                val event = read(message, ChatDeltaEvent.serializer()) ?: return
                if (event.chat != chat) return
                _state.update { current ->
                    val position = event.index - first
                    val entry = current.entries.getOrNull(position)
                    // One told before the chat was opened is in its entries already.
                    if (entry == null || entry.text.length != event.at) return@update current
                    val entries = current.entries.toMutableList()
                    entries[position] = entry.copy(text = entry.text + event.text)
                    current.copy(entries = entries)
                }
            }
            "chat.status" -> {
                val event = read(message, ChatStatusEvent.serializer()) ?: return
                if (event.chat != chat) return
                // A message the desktop took out of its queue never arrives.
                _state.update { it.copy(state = event.state, pending = if (event.state == "idle") emptyList() else it.pending) }
            }
        }
    }

    private fun <T> read(message: Message, serializer: KSerializer<T>): T? =
        runCatching { json.decodeFromJsonElement(serializer, message.params!!) }.getOrNull()
}

/** The messages still on their way once the desktop's chat has `entries`. */
private fun List<String>.without(entries: List<ChatEntry>): List<String> {
    val left = toMutableList()
    for (entry in entries) if (entry.kind == "user") left.remove(entry.text)
    return left
}
