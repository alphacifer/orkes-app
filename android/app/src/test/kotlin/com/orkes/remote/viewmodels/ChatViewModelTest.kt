package com.orkes.remote.viewmodels

import com.orkes.remote.noise.Identity
import com.orkes.remote.protocol.ChatChoices
import com.orkes.remote.protocol.ChatDeltaEvent
import com.orkes.remote.protocol.ChatEntry
import com.orkes.remote.protocol.ChatEntryEvent
import com.orkes.remote.protocol.ChatId
import com.orkes.remote.protocol.ChatStatusEvent
import com.orkes.remote.protocol.ChoiceOption
import com.orkes.remote.protocol.ChoicePicker
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.ModelChoice
import com.orkes.remote.protocol.OpenedChat
import com.orkes.remote.protocol.RpcError
import com.orkes.remote.protocol.json
import com.orkes.remote.store.PairedDesktop
import com.orkes.remote.tunnel.FakeDesktop
import com.orkes.remote.tunnel.FakeOpener
import com.orkes.remote.tunnel.FakeTunnel
import com.orkes.remote.tunnel.RemoteClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatViewModelTest {
    private val desktop = FakeDesktop()

    private fun model(chat: String?, tunnel: FakeTunnel, kind: String = "chat"): ChatViewModel {
        val client = RemoteClient(FakeOpener(tunnel), Identity.generate(), "Lily's Pixel")
        return ChatViewModel(DesktopSession(client, PairedDesktop.from(desktop.offer, 0)), "/work/orkes", chat, kind)
    }

    private val opus = ModelChoice("claude", "work", "opus")

    private fun choices(id: Int?, next: String? = null): Message {
        val picker = ChoicePicker("planning", "Auto", listOf(ChoiceOption("Auto", chosen = true), ChoiceOption("Opus", choice = opus)))
        return Message(id = id, result = json.encodeToJsonElement(ChatChoices.serializer(), ChatChoices(pickers = listOf(picker), next = next)))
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
    fun aReplyGoesOnByWhatItGained() {
        val model = model("c1", FakeTunnel(desktop) { emptyList() })
        fun delta(at: Int, text: String) = Message.notification(
            "chat.delta",
            json.encodeToJsonElement(ChatDeltaEvent.serializer(), ChatDeltaEvent("c1", 0, at, text)),
        )
        model.apply(entry("c1", 0, "\uD83D\uDE00 On"))
        // Told before the chat was opened, so it is there already.
        model.apply(delta(3, "On"))
        model.apply(delta(5, " it"))
        model.apply(delta(8, "."))

        assertEquals(listOf("\uD83D\uDE00 On it."), model.state.value.entries.map { it.text })
    }

    @Test
    fun aMessageShowsUntilTheDesktopHasIt() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message?.method != "chat.send") return@FakeTunnel emptyList()
            listOf(Message(id = message.id, result = json.encodeToJsonElement(ChatId.serializer(), ChatId("c1"))))
        }
        val model = model("c1", tunnel)
        model.send("Add tests")
        assertEquals(listOf("Add tests"), model.state.value.pending)
        assertEquals("Sending…", model.state.value.activity)

        val sent = ChatEntryEvent("c1", 0, ChatEntry("user", "Add tests"))
        model.apply(Message.notification("chat.entry", json.encodeToJsonElement(ChatEntryEvent.serializer(), sent)))
        assertEquals(emptyList<String>(), model.state.value.pending)
        assertEquals(listOf(ChatEntry("user", "Add tests")), model.state.value.entries)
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
    fun aNewSessionStartsOnceItsChoicesAreRead() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            when (message?.method) {
                "chat.choices" -> listOf(choices(message?.id))
                "chat.send" -> listOf(Message(id = message?.id, result = json.encodeToJsonElement(ChatId.serializer(), ChatId("s1"))))
                else -> emptyList()
            }
        }
        val model = model(null, tunnel, "orchestrator")
        assertFalse(model.send("Add tests"))

        model.loadChoices()
        assertTrue(model.send("Add tests"))

        assertEquals("s1", model.chat)
        val params = tunnel.heard.first { it.method == "chat.send" }.params!!.jsonObject
        assertEquals(JsonPrimitive("orchestrator"), params["kind"])
        assertEquals(JsonPrimitive("/work/orkes"), params["project"])
    }

    @Test
    fun anOldDesktopStartsNoSession() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message?.method != "chat.choices") return@FakeTunnel emptyList()
            listOf(Message(id = message.id, error = RpcError(-32_601, "unknown method")))
        }
        val model = model(null, tunnel, "orchestrator")
        model.loadChoices()

        assertFalse(model.state.value.canSend)
        assertNotNull(model.state.value.error)
    }

    @Test
    fun anOldDesktopsChatSaysWhyThereIsNoChoice() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message?.method != "chat.choices") return@FakeTunnel emptyList()
            listOf(Message(id = message.id, error = RpcError(-32_601, "unknown method")))
        }
        val model = model("c1", tunnel)
        model.loadChoices()

        assertTrue(model.state.value.desktopTooOld)
        assertNull(model.state.value.error)
    }

    @Test
    fun choosingSendsTheOptionBack() = runBlocking {
        val tunnel = FakeTunnel(desktop) { message ->
            when (message?.method) {
                "chat.choices" -> listOf(choices(message?.id))
                "chat.choose" -> listOf(choices(message?.id, next = "planning"))
                else -> emptyList()
            }
        }
        val model = model("s1", tunnel, "orchestrator")
        model.loadChoices()
        val picker = model.state.value.choices!!.pickers.first()
        model.choose(picker.options[1], picker)
        model.choose(picker.options[0], picker)

        assertEquals("planning", model.state.value.choices?.next)
        val sent = tunnel.heard.filter { it.method == "chat.choose" }.map { it.params!!.jsonObject }
        assertEquals(JsonPrimitive("planning"), sent[0]["role"])
        assertEquals(JsonPrimitive("s1"), sent[0]["chat"])
        assertEquals(opus, json.decodeFromJsonElement(ModelChoice.serializer(), sent[0]["choice"]!!))
        assertEquals(JsonNull, sent[1]["choice"])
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
