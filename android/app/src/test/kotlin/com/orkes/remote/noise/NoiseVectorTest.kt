package com.orkes.remote.noise

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * The published Noise vectors (cacophony), the same file the desktop's and
 * the iPhone app's tests replay, here as the phone: every message, both
 * ways, must match byte for byte.
 */
class NoiseVectorTest {
    private fun vector(name: String): JsonObject {
        val text = javaClass.getResource("/noise-vectors.json")!!.readText()
        return Json.parseToJsonElement(text).jsonObject["vectors"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["protocol_name"]!!.jsonPrimitive.content == name }
    }

    private fun JsonObject.bytes(key: String): ByteArray = this[key]!!.jsonPrimitive.content.hex()

    private fun replay(mode: Handshake.Mode) {
        val vector = vector(mode.protocolName)
        val messages = vector["messages"]!!.jsonArray.map { it.jsonObject }
        val handshake = Handshake(
            mode = mode,
            phone = Identity(vector.bytes("init_static")),
            desktopKey = vector.bytes("init_remote_static"),
            secret = vector["init_psks"]?.jsonArray?.first()?.jsonPrimitive?.content?.hex(),
            ephemeral = Identity(vector.bytes("init_ephemeral")),
            prologue = vector.bytes("init_prologue"),
        )

        assertArrayEquals(messages[0].bytes("ciphertext"), handshake.writeFirst(messages[0].bytes("payload")))
        val (session, payload) = handshake.readReply(messages[1].bytes("ciphertext"))
        assertArrayEquals(messages[1].bytes("payload"), payload)
        assertArrayEquals(vector.bytes("handshake_hash"), session.handshakeHash)

        messages.drop(2).forEachIndexed { index, message ->
            if (index % 2 == 0) {
                assertArrayEquals(message.bytes("ciphertext"), session.encrypt(message.bytes("payload")))
            } else {
                assertArrayEquals(message.bytes("payload"), session.decrypt(message.bytes("ciphertext")))
            }
        }
    }

    @Test
    fun replaysThePairingVector() = replay(Handshake.Mode.PAIR)

    @Test
    fun replaysTheConnectVector() = replay(Handshake.Mode.CONNECT)
}

private fun String.hex(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
