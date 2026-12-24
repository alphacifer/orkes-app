package com.orkes.remote.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageTest {
    @Test
    fun aRequestReadsBackAsItWasSent() {
        val request = Message.request(1, "hello")
        assertEquals("""{"jsonrpc":"2.0","id":1,"method":"hello","params":{}}""", request.encoded().decodeToString())
        assertEquals(request, Message.decode(request.encoded()))
    }

    @Test
    fun readsTheDesktopsHello() {
        val answer = Message.decode(
            """{"jsonrpc":"2.0","id":1,"result":{"name":"Mac","version":"0.1.3","protocol":1,"projects":[{"id":"p","name":"orkes"}]}}"""
                .toByteArray(),
        )!!
        val hello = json.decodeFromJsonElement(DesktopHello.serializer(), answer.result!!)
        assertEquals(DesktopHello("Mac", "0.1.3", 1, listOf(Project("p", "orkes"))), hello)
    }

    @Test
    fun anythingButJsonRpcTwoIsNoMessage() {
        assertNull(Message.decode("""{"jsonrpc":"1.0","method":"hello"}""".toByteArray()))
        assertNull(Message.decode("not json".toByteArray()))
    }

    @Test
    fun thePhoneSaysItIsAnAndroidPhone() {
        assertEquals(
            """{"name":"Pixel","platform":"android"}""",
            json.encodeToString(PhoneIntro.serializer(), PhoneIntro("Pixel")),
        )
    }
}
