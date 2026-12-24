package com.orkes.remote.noise

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal class SymmetricState(protocolName: String) {
    var hash: ByteArray
        private set
    private var chainingKey: ByteArray
    private var cipher = CipherState()

    init {
        val name = protocolName.toByteArray()
        hash = if (name.size <= 32) name.copyOf(32) else sha256(name)
        chainingKey = hash.copyOf()
    }

    fun mixHash(data: ByteArray) {
        hash = sha256(hash + data)
    }

    fun mixKey(material: ByteArray) {
        val (chainingKey, key) = hkdf(chainingKey, material, 2)
        this.chainingKey = chainingKey
        cipher = CipherState(key)
    }

    fun mixKeyAndHash(material: ByteArray) {
        val outputs = hkdf(chainingKey, material, 3)
        chainingKey = outputs[0]
        mixHash(outputs[1])
        cipher = CipherState(outputs[2])
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray =
        cipher.encrypt(hash, plaintext).also { mixHash(it) }

    fun decryptAndHash(ciphertext: ByteArray): ByteArray =
        cipher.decrypt(hash, ciphertext).also { mixHash(ciphertext) }

    /** The two transport ciphers, the initiator's sending one first. */
    fun split(): Pair<CipherState, CipherState> {
        val (first, second) = hkdf(chainingKey, ByteArray(0), 2)
        return CipherState(first) to CipherState(second)
    }
}

internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

private fun hkdf(chainingKey: ByteArray, material: ByteArray, count: Int): List<ByteArray> {
    val temp = hmac(chainingKey, material)
    var previous = ByteArray(0)
    return (1..count).map { index ->
        previous = hmac(temp, previous + byteArrayOf(index.toByte()))
        previous
    }
}
