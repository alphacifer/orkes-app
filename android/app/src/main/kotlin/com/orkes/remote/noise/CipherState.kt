package com.orkes.remote.noise

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * Noise's CipherState with ChaChaPoly: a key and a counter, the nonce being
 * four zero bytes then the counter, little endian.
 */
internal class CipherState(private val key: ByteArray? = null) {
    private var nonce = 0uL

    fun encrypt(ad: ByteArray, plaintext: ByteArray): ByteArray {
        val key = key ?: return plaintext
        return seal(true, key, ad, plaintext)
    }

    fun decrypt(ad: ByteArray, ciphertext: ByteArray): ByteArray {
        val key = key ?: return ciphertext
        if (ciphertext.size < TAG) throw NoiseException(NoiseException.Reason.TRUNCATED)
        return try {
            seal(false, key, ad, ciphertext)
        } catch (_: InvalidCipherTextException) {
            throw NoiseException(NoiseException.Reason.REJECTED)
        }
    }

    private fun seal(encrypting: Boolean, key: ByteArray, ad: ByteArray, input: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(encrypting, AEADParameters(KeyParameter(key), TAG * 8, nextNonce(), ad))
        val out = ByteArray(cipher.getOutputSize(input.size))
        var length = cipher.processBytes(input, 0, input.size, out, 0)
        length += cipher.doFinal(out, length)
        return out.copyOf(length)
    }

    private fun nextNonce(): ByteArray {
        // 2^64 - 1 is reserved.
        if (nonce == ULong.MAX_VALUE) throw NoiseException(NoiseException.Reason.REJECTED)
        val bytes = ByteArray(12)
        for (index in 0 until 8) bytes[4 + index] = (nonce shr (8 * index)).toByte()
        nonce++
        return bytes
    }

    companion object {
        const val TAG = 16
    }
}
