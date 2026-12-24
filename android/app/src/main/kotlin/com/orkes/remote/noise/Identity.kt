package com.orkes.remote.noise

import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.SecureRandom

class Identity(privateKey: ByteArray) {
    init {
        if (privateKey.size != KEY_SIZE) throw NoiseException(NoiseException.Reason.INVALID_KEY)
    }

    internal val privateKey: ByteArray = privateKey.copyOf()

    val publicKey: ByteArray = ByteArray(KEY_SIZE).also { X25519.scalarMultBase(this.privateKey, 0, it, 0) }

    /** The shared secret with `remote`; a low-order key, giving all zeros, is refused. */
    internal fun agree(remote: ByteArray): ByteArray {
        if (remote.size != KEY_SIZE) throw NoiseException(NoiseException.Reason.INVALID_KEY)
        val shared = ByteArray(KEY_SIZE)
        if (!X25519.calculateAgreement(privateKey, 0, remote, 0, shared, 0)) {
            throw NoiseException(NoiseException.Reason.REJECTED)
        }
        return shared
    }

    // Never prints the private key.
    override fun toString(): String = "Identity(public=${publicKey.toHex()})"

    companion object {
        const val KEY_SIZE = 32

        fun generate(): Identity = Identity(ByteArray(KEY_SIZE).also { SecureRandom().nextBytes(it) })
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
