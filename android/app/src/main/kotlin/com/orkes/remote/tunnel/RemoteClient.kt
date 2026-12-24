package com.orkes.remote.tunnel

import com.orkes.remote.noise.Handshake
import com.orkes.remote.noise.Identity
import com.orkes.remote.noise.Session
import com.orkes.remote.pairing.PairingOffer
import com.orkes.remote.protocol.DesktopHello
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.PhoneIntro
import com.orkes.remote.protocol.RpcError
import com.orkes.remote.protocol.json
import com.orkes.remote.store.PairedDesktop
import kotlinx.serialization.json.JsonObject
import java.net.URI

enum class PairingProgress {
    CONNECTING,

    AWAITING_APPROVAL,
}

sealed class PairingException(message: String) : Exception(message) {
    class Expired : PairingException("the code expired")

    class Rejected : PairingException("pairing was refused")

    class Unexpected : PairingException("the desktop answered something unexpected")
}

class RpcException(val error: RpcError) : Exception(error.message)

interface RemoteLink {
    suspend fun pair(offer: PairingOffer, progress: (PairingProgress) -> Unit): PairedDesktop

    suspend fun hello(desktop: PairedDesktop): DesktopHello

    suspend fun connect(desktop: PairedDesktop): DesktopConnection
}

/** `now` is seconds since the epoch. */
class RemoteClient(
    private val opener: SocketOpener,
    private val identity: Identity,
    private val phoneName: String,
    private val pushToken: () -> String? = { null },
    private val now: () -> Long = { System.currentTimeMillis() / 1_000 },
) : RemoteLink {
    override suspend fun pair(offer: PairingOffer, progress: (PairingProgress) -> Unit): PairedDesktop {
        if (!offer.isOpen(now())) throw PairingException.Expired()
        progress(PairingProgress.CONNECTING)
        val socket = opener.open(offer.relay, offer.token, offer.desktopId)
        try {
            val session = handshake(Handshake.Mode.PAIR, socket, offer.publicKey, offer.secret)
            // Proves the phone knew the code's secret: only then does the desktop ask.
            socket.send(session.encrypt(Message.notification("pairing.ready").encoded()))
            progress(PairingProgress.AWAITING_APPROVAL)
            val answer = receive(session, socket)
            return when (answer.method) {
                "pairing.accepted" -> {
                    socket.send(session.encrypt(Message.notification("pairing.confirmed").encoded()))
                    PairedDesktop.from(offer, now())
                }
                "pairing.rejected" -> throw PairingException.Rejected()
                else -> throw PairingException.Unexpected()
            }
        } finally {
            socket.close()
        }
    }

    override suspend fun hello(desktop: PairedDesktop): DesktopHello {
        val connection = connect(desktop)
        try {
            return connection.call("hello", JsonObject(emptyMap()), DesktopHello.serializer())
        } finally {
            connection.close()
        }
    }

    override suspend fun connect(desktop: PairedDesktop): DesktopConnection {
        val socket = opener.open(URI(desktop.relay), desktop.token, desktop.desktopId)
        try {
            val session = handshake(Handshake.Mode.CONNECT, socket, desktop.publicKeyBytes(), null)
            return DesktopConnection(socket, session)
        } catch (error: Exception) {
            socket.close()
            throw error
        }
    }

    private suspend fun handshake(
        mode: Handshake.Mode,
        socket: PhoneSocket,
        desktopKey: ByteArray,
        secret: ByteArray?,
    ): Session {
        val handshake = Handshake(mode, identity, desktopKey, secret)
        val intro = json.encodeToString(PhoneIntro.serializer(), PhoneIntro(phoneName, pushToken = pushToken())).toByteArray()
        socket.send(handshake.firstFrame(intro))
        return handshake.readReply(socket.receive()).first
    }

    private suspend fun receive(session: Session, socket: PhoneSocket): Message =
        Message.decode(session.decrypt(socket.receive())) ?: throw PairingException.Unexpected()
}
