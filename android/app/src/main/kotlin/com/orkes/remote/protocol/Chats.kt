package com.orkes.remote.protocol

import kotlinx.serialization.Serializable

/** A chat or Orchestrator session in a project; `kind` is `chat` or `orchestrator`, `state` `idle`, `working` or `waiting`. */
@Serializable
data class ChatSummary(val id: String, val title: String, val kind: String, val updated: Long, val state: String)

@Serializable
data class ChatList(val chats: List<ChatSummary>)

/** One of an agent's choices for a permission request; `kind` is `allow_once`, `allow_always`, `reject_once` or `reject_always`. */
@Serializable
data class PermissionChoice(val id: String, val name: String, val kind: String)

/**
 * An entry of a chat: `user`, `agent` (Markdown), `tool` (its `detail`
 * `running`, `done` or `failed`), `notice`, `phase` or `permission`.
 */
@Serializable
data class ChatEntry(
    val kind: String,
    val text: String,
    val detail: String? = null,
    val options: List<PermissionChoice>? = null,
    val chosen: String? = null,
)

/** `chat.open`'s answer: the latest entries, numbered from `first`. */
@Serializable
data class OpenedChat(val first: Int, val entries: List<ChatEntry>, val state: String)

/** `chat.entry`: entry `index` added, or changed as a reply streams. */
@Serializable
data class ChatEntryEvent(val chat: String, val index: Int, val entry: ChatEntry)

@Serializable
data class ChatStatusEvent(val chat: String, val state: String)

@Serializable
data class ChatId(val chat: String)

object PermissionErrorCode {
    const val ALREADY_ANSWERED = -32_010
}
