package com.orkes.remote.tunnel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class OkHttpSocketOpener(
    private val client: OkHttpClient = OkHttpClient.Builder().pingInterval(30, TimeUnit.SECONDS).build(),
) : SocketOpener {
    override suspend fun open(relay: URI, token: String, desktopId: String): PhoneSocket {
        val request = Request.Builder()
            .url(phoneUrl(relay, desktopId))
            .header("Authorization", "Bearer $token")
            .build()
        val socket = OkHttpPhoneSocket()
        val webSocket = client.newWebSocket(request, socket.listener)
        socket.webSocket = webSocket
        try {
            socket.opened.await()
        } catch (cancelled: CancellationException) {
            webSocket.cancel()
            throw cancelled
        }
        return socket
    }
}

internal fun phoneUrl(relay: URI, desktopId: String): String {
    val scheme = if (relay.scheme == "http") "ws" else "wss"
    val port = if (relay.port == -1) "" else ":${relay.port}"
    val path = relay.rawPath.orEmpty().trimEnd('/') + "/v1/phone"
    return "$scheme://${relay.host}$port$path?desktop=${URLEncoder.encode(desktopId, Charsets.UTF_8)}"
}

internal fun closeError(code: Int): ConnectionException = when (code) {
    1000 -> ConnectionException.ClosedByDesktop()
    4410 -> ConnectionException.Offline()
    else -> ConnectionException.Failed("the connection closed ($code)")
}

internal fun openError(status: Int?, reason: String?): ConnectionException = when (status) {
    401 -> ConnectionException.Refused()
    404 -> ConnectionException.Offline()
    null -> ConnectionException.Failed(reason ?: "the network failed")
    else -> ConnectionException.Failed("the tunnel answered $status")
}

private class OkHttpPhoneSocket : PhoneSocket {
    lateinit var webSocket: WebSocket
    val opened = CompletableDeferred<Unit>()
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            incoming.trySend(bytes.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
            end(closeError(code))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            end(closeError(code))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            end(openError(response?.code, t.message))
        }
    }

    private fun end(error: ConnectionException) {
        opened.completeExceptionally(error)
        // Messages already received stay readable; then `receive` throws `error`.
        incoming.close(error)
    }

    override suspend fun send(data: ByteArray) {
        if (!webSocket.send(data.toByteString())) {
            throw ConnectionException.Failed("the connection closed")
        }
    }

    override suspend fun receive(): ByteArray = try {
        incoming.receive()
    } catch (_: ClosedReceiveChannelException) {
        throw ConnectionException.ClosedByDesktop()
    }

    override fun close() {
        webSocket.close(1000, null)
    }
}
