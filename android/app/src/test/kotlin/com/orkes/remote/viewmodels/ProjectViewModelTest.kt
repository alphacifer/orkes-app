package com.orkes.remote.viewmodels

import com.orkes.remote.noise.Identity
import com.orkes.remote.protocol.Diff
import com.orkes.remote.protocol.DiffLine
import com.orkes.remote.protocol.FileChange
import com.orkes.remote.protocol.FileEntry
import com.orkes.remote.protocol.FileErrorCode
import com.orkes.remote.protocol.FileList
import com.orkes.remote.protocol.FileText
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.RpcError
import com.orkes.remote.protocol.json
import com.orkes.remote.store.PairedDesktop
import com.orkes.remote.tunnel.FakeDesktop
import com.orkes.remote.tunnel.FakeOpener
import com.orkes.remote.tunnel.FakeTunnel
import com.orkes.remote.tunnel.RemoteClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectViewModelTest {
    private val desktop = FakeDesktop()

    private fun session(answer: (Message) -> List<Message>): DesktopSession {
        val tunnel = FakeTunnel(desktop) { message -> message?.let(answer) ?: emptyList() }
        val client = RemoteClient(FakeOpener(tunnel), Identity.generate(), "Lily's Pixel")
        return DesktopSession(client, PairedDesktop.from(desktop.offer, 0))
    }

    private fun <T> result(message: Message, serializer: KSerializer<T>, value: T) =
        Message(id = message.id, result = json.encodeToJsonElement(serializer, value))

    @Test
    fun listsAFolder() = runBlocking {
        val entries = listOf(FileEntry("src", "/work/orkes/src", true))
        val model = FolderViewModel(session { listOf(result(it, FileList.serializer(), FileList(entries))) }, "/work/orkes", null)
        model.load()
        assertEquals(Loaded.Done(entries), model.state.value)
    }

    @Test
    fun aLargeAnswerIsJoinedFromItsParts() = runBlocking {
        val text = "line of text\n".repeat(20_000)
        val model = FileViewModel(
            session { message ->
                val whole = result(message, FileText.serializer(), FileText(text)).encoded().decodeToString()
                val pieces = whole.chunked(8_000)
                // In reverse, to show the order comes from their index.
                pieces.withIndex().reversed().map { (index, piece) ->
                    Message.notification(
                        "rpc.part",
                        buildJsonObject {
                            put("id", JsonPrimitive(message.id))
                            put("index", JsonPrimitive(index))
                            put("count", JsonPrimitive(pieces.size))
                            put("data", JsonPrimitive(piece))
                        },
                    )
                }
            },
            "/work/orkes",
            "/work/orkes/big.txt",
        )
        model.load()
        assertEquals(Loaded.Done(text), model.state.value)
    }

    @Test
    fun aBinaryFileSaysSo() = runBlocking {
        val model = FileViewModel(
            session { listOf(Message(id = it.id, error = RpcError(FileErrorCode.BINARY, "binary"))) },
            "/work/orkes",
            "/work/orkes/logo.png",
        )
        model.load()
        assertEquals(Loaded.Failed("This file is not text."), model.state.value)
    }

    @Test
    fun showsADiff() = runBlocking {
        val lines = listOf(DiffLine("removed", "old"), DiffLine("added", "new"))
        val model = DiffViewModel(
            session { listOf(result(it, Diff.serializer(), Diff(lines))) },
            "/work/orkes",
            FileChange("/work/orkes/a.txt", kind = "modified"),
            staged = false,
        )
        model.load()
        assertEquals(Loaded.Done(lines), model.state.value)
    }
}
