package com.orkes.remote.tunnel

import com.orkes.remote.noise.Handshake
import com.orkes.remote.noise.Identity
import com.orkes.remote.noise.NoiseException
import com.orkes.remote.noise.Session
import com.orkes.remote.noise.SymmetricState
import com.orkes.remote.pairing.PairingOffer
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.PhoneIntro
import com.orkes.remote.protocol.json
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import java.net.URI
import java.security.SecureRandom
import java.util.Base64

class FakeDesktop {
    val key: Identity = Identity.generate()
    val secret: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    val offer: PairingOffer
        get() {
            val encoder = Base64.getUrlEncoder().withoutPadding()
            return PairingOffer.parse(
                "orkes://pair?v=1&relay=https%3A%2F%2Ftunnel.test&token=ork_abc&name=Mac&desktop=abcdefghijklmnopqrstuvwxyz" +
                    "&key=${encoder.encodeToString(key.publicKey)}&secret=${encoder.encodeToString(secret)}&expires=4000000000",
            )!!
        }

    class Answer(val session: Session, val intro: ByteArray, val reply: ByteArray)

    fun answer(frame: ByteArray): Answer {
        val mode = Handshake.Mode.entries.firstOrNull { it.byte == frame.firstOrNull() }
            ?: throw NoiseException(NoiseException.Reason.REJECTED)
        val psk = if (mode == Handshake.Mode.PAIR) secret else null
        val message = frame.copyOfRange(1, frame.size)
        if (message.size < 32 + 48 + 16) throw NoiseException(NoiseException.Reason.TRUNCATED)
        val state = SymmetricState(mode.protocolName)
        state.mixHash(ByteArray(0))
        state.mixHash(key.publicKey)

        // -> e, es, s, ss
        val remoteEphemeral = message.copyOfRange(0, 32)
        state.mixHash(remoteEphemeral)
        if (psk != null) state.mixKey(remoteEphemeral)
        state.mixKey(key.agree(remoteEphemeral))
        val remoteStatic = state.decryptAndHash(message.copyOfRange(32, 80))
        state.mixKey(key.agree(remoteStatic))
        val intro = state.decryptAndHash(message.copyOfRange(80, message.size))

        // <- e, ee, se (, psk)
        val ephemeral = Identity.generate()
        var reply = ephemeral.publicKey
        state.mixHash(reply)
        if (psk != null) state.mixKey(reply)
        state.mixKey(ephemeral.agree(remoteEphemeral))
        state.mixKey(ephemeral.agree(remoteStatic))
        if (psk != null) state.mixKeyAndHash(psk)
        reply += state.encryptAndHash(ByteArray(0))
        val (phoneSends, desktopSends) = state.split()
        return Answer(Session(desktopSends, phoneSends, state.hash), intro, reply)
    }
}

enum class Hostility {
    NONE,

    OTHER_KEY,

    CHANGE,

    REPLAY,

    REORDER,

    DROP,
}

/**
 * The tunnel with `desktop` behind it, as the phone's socket. `script` is
 * what the desktop sends once the handshake ends (given null) and after
 * each message it reads.
 */
class FakeTunnel(
    private val desktop: FakeDesktop,
    private val hostility: Hostility = Hostility.NONE,
    private val script: (Message?) -> List<Message>,
) : PhoneSocket {
    private var session: Session? = null
    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    var intro: PhoneIntro? = null
        private set
    val heard = mutableListOf<Message>()

    override suspend fun send(data: ByteArray) {
        val session = session
        if (session == null) {
            if (hostility == Hostility.OTHER_KEY) {
                inbox.trySend(Identity.generate().publicKey + ByteArray(16) { 1 })
                return
            }
            val answer = desktop.answer(data)
            this.session = answer.session
            intro = json.decodeFromString(PhoneIntro.serializer(), answer.intro.decodeToString())
            inbox.trySend(answer.reply)
            deliver(script(null))
            return
        }
        val message = Message.decode(session.decrypt(data)) ?: throw NoiseException(NoiseException.Reason.REJECTED)
        heard += message
        deliver(script(message))
    }

    override suspend fun receive(): ByteArray = try {
        inbox.receive()
    } catch (_: ClosedReceiveChannelException) {
        throw ConnectionException.ClosedByDesktop()
    }

    override fun close() {
        inbox.close()
    }

    private fun deliver(messages: List<Message>) {
        val frames = messages.map { session!!.encrypt(it.encoded()) }.toMutableList()
        when (hostility) {
            Hostility.NONE, Hostility.OTHER_KEY -> Unit
            Hostility.CHANGE -> frames.lastOrNull()?.let { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            Hostility.REPLAY -> frames.firstOrNull()?.let { frames.add(1, it) }
            Hostility.REORDER -> frames.reverse()
            Hostility.DROP -> frames.removeFirstOrNull()
        }
        frames.forEach { inbox.trySend(it) }
    }
}

class FakeOpener(private val tunnel: FakeTunnel) : SocketOpener {
    override suspend fun open(relay: URI, token: String, desktopId: String): PhoneSocket = tunnel
}
