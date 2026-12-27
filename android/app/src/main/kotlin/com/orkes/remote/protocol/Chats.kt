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

/** `chat.entry`: entry `index` added or changed. */
@Serializable
data class ChatEntryEvent(val chat: String, val index: Int, val entry: ChatEntry)

/** `chat.delta`: the reply of entry `index` goes on with `text`, after its first `at` UTF-16 units. */
@Serializable
data class ChatDeltaEvent(val chat: String, val index: Int, val at: Int, val text: String)

@Serializable
data class ChatStatusEvent(val chat: String, val state: String)

@Serializable
data class ChatId(val chat: String)

/**
 * An agent, its account, its model (null for the CLI's default) and its
 * effort (null for the model's default), as the desktop names them.
 */
@Serializable
data class ModelChoice(val agent: String, val account: String, val model: String? = null, val effort: String? = null)

/**
 * A line of a menu, under the account `group` when it has one; picking it
 * sends its `choice` back, null for a role's Auto.
 */
@Serializable
data class ChoiceOption(
    val label: String,
    val group: String? = null,
    val choice: ModelChoice? = null,
    val chosen: Boolean = false,
)

/**
 * Who answers: a chat's model (`role` `chat`), or the agent of an
 * Orchestrator's role (`planning`, `execution` or `review`); `effort` is the one in
 * use, for a model that has `efforts`.
 */
@Serializable
data class ChoicePicker(
    val role: String,
    val label: String,
    val options: List<ChoiceOption>,
    val effort: String? = null,
    val efforts: List<ChoiceOption> = emptyList(),
)

/**
 * `chat.choices`' answer: what can be chosen for a chat or session;
 * `reading` while the desktop still reads its accounts. `next` is who gets
 * a session's next message, `planning` or `execution`, while that can be
 * chosen.
 */
@Serializable
data class ChatChoices(
    val reading: Boolean = false,
    val pickers: List<ChoicePicker> = emptyList(),
    val next: String? = null,
)

object RpcErrorCode {
    const val METHOD_NOT_FOUND = -32_601
}

object PermissionErrorCode {
    const val ALREADY_ANSWERED = -32_010
}
