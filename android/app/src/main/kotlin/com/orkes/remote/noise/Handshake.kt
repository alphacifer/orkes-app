package com.orkes.remote.noise

/**
 * The phone's side of the handshakes: it pairs with
 * `Noise_IKpsk2_25519_ChaChaPoly_SHA256`, the QR code's secret the
 * pre-shared key, and connects afterwards with
 * `Noise_IK_25519_ChaChaPoly_SHA256`. It knows the desktop's key from the
 * QR code, so it authenticates the desktop from the first message.
 *
 * `ephemeral` and `prologue` are for tests against published vectors.
 */
class Handshake(
    val mode: Mode,
    private val phone: Identity,
    private val desktopKey: ByteArray,
    secret: ByteArray? = null,
    private val ephemeral: Identity = Identity.generate(),
    prologue: ByteArray = ByteArray(0),
) {
    enum class Mode(val byte: Byte, val protocolName: String) {
        PAIR(1, "Noise_IKpsk2_25519_ChaChaPoly_SHA256"),
        CONNECT(2, "Noise_IK_25519_ChaChaPoly_SHA256"),
    }

    private val psk: ByteArray? = if (mode == Mode.PAIR) secret else null
    private val state = SymmetricState(mode.protocolName)

    init {
        if (desktopKey.size != Identity.KEY_SIZE) throw NoiseException(NoiseException.Reason.INVALID_KEY)
        if (mode == Mode.PAIR && secret?.size != 32) throw NoiseException(NoiseException.Reason.INVALID_KEY)
        state.mixHash(prologue)
        // <- s
        state.mixHash(desktopKey)
    }

    /** The first message, `-> e, es, s, ss`, carrying `payload` encrypted, without the mode's byte. */
    fun writeFirst(payload: ByteArray): ByteArray {
        var message = ephemeral.publicKey
        state.mixHash(ephemeral.publicKey)
        if (psk != null) state.mixKey(ephemeral.publicKey)
        state.mixKey(ephemeral.agree(desktopKey))
        message += state.encryptAndHash(phone.publicKey)
        state.mixKey(phone.agree(desktopKey))
        message += state.encryptAndHash(payload)
        return message
    }

    fun firstFrame(payload: ByteArray): ByteArray = byteArrayOf(mode.byte) + writeFirst(payload)

    /**
     * Reads the desktop's answer, `<- e, ee, se` (and `psk`), ending the
     * handshake: the session and the answer's payload.
     */
    fun readReply(message: ByteArray): Pair<Session, ByteArray> {
        if (message.size < Identity.KEY_SIZE + CipherState.TAG) throw NoiseException(NoiseException.Reason.TRUNCATED)
        val remoteEphemeral = message.copyOfRange(0, Identity.KEY_SIZE)
        state.mixHash(remoteEphemeral)
        if (psk != null) state.mixKey(remoteEphemeral)
        state.mixKey(ephemeral.agree(remoteEphemeral))
        state.mixKey(phone.agree(remoteEphemeral))
        if (psk != null) state.mixKeyAndHash(psk)
        val payload = state.decryptAndHash(message.copyOfRange(Identity.KEY_SIZE, message.size))
        val (send, receive) = state.split()
        return Session(send, receive, state.hash) to payload
    }
}

/**
 * An established session: each message encrypted and authenticated, in
 * order. A changed, replayed, reordered or lost message fails, and the
 * connection ends.
 */
class Session internal constructor(
    private val send: CipherState,
    private val receive: CipherState,
    val handshakeHash: ByteArray,
) {
    fun encrypt(payload: ByteArray): ByteArray {
        if (payload.size > MAX_PAYLOAD) throw NoiseException(NoiseException.Reason.TOO_LARGE)
        return send.encrypt(ByteArray(0), payload)
    }

    fun decrypt(message: ByteArray): ByteArray = receive.decrypt(ByteArray(0), message)

    companion object {
        const val MAX_PAYLOAD = 65_535 - CipherState.TAG
    }
}
