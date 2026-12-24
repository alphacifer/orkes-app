package com.orkes.remote.tunnel

import com.orkes.remote.noise.Session
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull

/**
 * An open session with a paired desktop: requests answered by id, an
 * answer too large for one message joined from its `rpc.part`s, and the
 * desktop's notifications in order. A message the session cannot read ends
 * it, and every request waiting fails.
 */
class DesktopConnection internal constructor(
    private val socket: PhoneSocket,
    private val session: Session,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Mutex()
    private var nextId = 1
    private val waiting = mutableMapOf<Int, CompletableDeferred<JsonElement>>()
    private val parts = mutableMapOf<Int, MutableMap<Int, String>>()
    private var ended: Exception? = null
    private val events = Channel<Message>(Channel.UNLIMITED)

    val notifications: Flow<Message> = events.receiveAsFlow()

    private var reader: Job? = null

    init {
        reader = scope.launch { read() }
    }

    suspend fun call(method: String, params: JsonElement = JsonObject(emptyMap())): JsonElement {
        val answer = CompletableDeferred<JsonElement>()
        val frame = lock.withLock {
            ended?.let { throw it }
            val id = nextId++
            waiting[id] = answer
            session.encrypt(Message.request(id, method, params).encoded())
        }
        try {
            socket.send(frame)
        } catch (error: Exception) {
            end(error)
        }
        return answer.await()
    }

    suspend fun <T> call(method: String, params: JsonElement, serializer: KSerializer<T>): T =
        json.decodeFromJsonElement(serializer, call(method, params))

    suspend fun close() {
        end(ConnectionException.ClosedByDesktop())
        socket.close()
    }

    private suspend fun read() {
        while (true) {
            try {
                val data = socket.receive()
                val message = lock.withLock { Message.decode(session.decrypt(data)) }
                    ?: throw PairingException.Unexpected()
                receive(message)
            } catch (error: Exception) {
                end(error)
                return
            }
        }
    }

    private suspend fun receive(message: Message) {
        if (message.method == "rpc.part") {
            val part = json.decodeFromJsonElement(Part.serializer(), message.params ?: JsonNull)
            val pieces = parts.getOrPut(part.id) { mutableMapOf() }
            pieces[part.index] = part.data
            if (pieces.size < part.count) return
            parts.remove(part.id)
            val text = (0 until part.count).joinToString("") { pieces[it].orEmpty() }
            receive(Message.decode(text.toByteArray()) ?: throw PairingException.Unexpected())
            return
        }
        val id = message.id
        if (id == null || message.method != null) {
            events.send(message)
            return
        }
        val answer = lock.withLock { waiting.remove(id) } ?: return
        val error = message.error
        if (error != null) answer.completeExceptionally(RpcException(error)) else answer.complete(message.result ?: JsonNull)
    }

    private suspend fun end(error: Exception) {
        val pending = lock.withLock {
            if (ended != null) return
            ended = error
            waiting.values.toList().also { waiting.clear() }
        }
        pending.forEach { it.completeExceptionally(error) }
        events.close()
        reader?.cancel()
    }

    @Serializable
    private class Part(val id: Int, val index: Int, val count: Int, val data: String)
}
