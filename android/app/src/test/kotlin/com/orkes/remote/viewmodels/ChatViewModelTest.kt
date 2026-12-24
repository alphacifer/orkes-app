package com.orkes.remote.viewmodels

import com.orkes.remote.noise.Identity
import com.orkes.remote.protocol.ChatEntry
import com.orkes.remote.protocol.ChatEntryEvent
import com.orkes.remote.protocol.ChatId
import com.orkes.remote.protocol.ChatStatusEvent
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.OpenedChat
import com.orkes.remote.protocol.json
import com.orkes.remote.store.PairedDesktop
import com.orkes.remote.tunnel.FakeDesktop
import com.orkes.remote.tunnel.FakeOpener
import com.orkes.remote.tunnel.FakeTunnel
import com.orkes.remote.tunnel.RemoteClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatViewModelTest {
    private val desktop = FakeDesktop()

    private fun model(chat: String?, tunnel: FakeTunnel): ChatViewModel {
        val client = RemoteClient(FakeOpener(tunnel), Identity.generate(), "Lily's Pixel")
        return ChatViewModel(DesktopSession(client, PairedDesktop.from(desktop.offer, 0)), "/work/orkes", chat)
    }

    private fun entry(chat: String, index: Int, text: String) = Message.notification(
        "chat.entry",
        json.encodeToJsonElement(ChatEntryEvent.serializer(), ChatEntryEvent(chat, index, ChatEntry("agent", text))),
    )

    @Test
    fun followsAReplyAsItStreams() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message?.method != "chat.open") return@FakeTunnel emptyList()
            listOf(
                Message(
                    id = message.id,
                    result = json.encodeToJsonElement(
                        OpenedChat.serializer(),
                        OpenedChat(3, listOf(ChatEntry("user", "Fix it")), "working"),
                    ),
                ),
                entry("c1", 4, "On"),
                entry("c1", 4, "On it."),
                entry("other", 4, "No"),
                Message.notification("chat.status", json.encodeToJsonElement(ChatStatusEvent.serializer(), ChatStatusEvent("c1", "idle"))),
            )
        }
        val model = model("c1", tunnel)
        val following = launch { model.follow() }
        repeat(100) { if (model.state.value.state != "idle" || model.state.value.loading) delay(10) }
        following.cancel()

        assertEquals(listOf(ChatEntry("user", "Fix it"), ChatEntry("agent", "On it.")), model.state.value.entries)
        assertEquals("idle", model.state.value.state)
    }

    @Test
    fun sendingStartsAChat() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message?.method != "chat.send") return@FakeTunnel emptyList()
            listOf(Message(id = message.id, result = json.encodeToJsonElement(ChatId.serializer(), ChatId("c9"))))
        }
        val model = model(null, tunnel)
        model.send("Add tests")

        assertEquals("c9", model.chat)
        val params = tunnel.heard.first { it.method == "chat.send" }.params!!.jsonObject
        assertEquals(JsonPrimitive("Add tests"), params["text"])
        assertNull(params["chat"])
        assertNotNull(params["op"])
    }

    @Test
    fun answersAPermissionByItsIndex() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message?.method != "permission.answer") return@FakeTunnel emptyList()
            listOf(Message(id = message.id, result = JsonObject(emptyMap())))
        }
        model("c1", tunnel).answer(2, "allow")
        val params = tunnel.heard.first { it.method == "permission.answer" }.params!!.jsonObject
        assertEquals(JsonPrimitive(2), params["index"])
        assertEquals(JsonPrimitive("allow"), params["option"])
    }
}
