package com.orkes.remote.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

@Serializable
data class Message(
    val jsonrpc: String = "2.0",
    val id: Int? = null,
    val method: String? = null,
    val params: JsonElement? = null,
    val result: JsonElement? = null,
    val error: RpcError? = null,
) {
    fun encoded(): ByteArray = json.encodeToString(this).toByteArray()

    companion object {
        fun request(id: Int, method: String, params: JsonElement = JsonObject(emptyMap())) =
            Message(id = id, method = method, params = params)

        fun notification(method: String, params: JsonElement = JsonObject(emptyMap())) =
            Message(method = method, params = params)

        fun decode(bytes: ByteArray): Message? =
            runCatching { json.decodeFromString<Message>(bytes.decodeToString()) }
                .getOrNull()
                ?.takeIf { it.jsonrpc == "2.0" }
    }
}

@Serializable
data class RpcError(val code: Int, val message: String)

@Serializable
data class PhoneIntro(
    val name: String,
    val platform: String = "android",
    @SerialName("push_token") val pushToken: String? = null,
)

@Serializable
data class DesktopHello(
    val name: String,
    val version: String,
    val protocol: Int,
    val projects: List<Project>,
)

@Serializable
data class Project(val id: String, val name: String)
