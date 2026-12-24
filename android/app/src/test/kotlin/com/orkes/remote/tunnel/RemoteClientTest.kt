package com.orkes.remote.tunnel

import com.orkes.remote.noise.Identity
import com.orkes.remote.noise.NoiseException
import com.orkes.remote.protocol.DesktopHello
import com.orkes.remote.protocol.Message
import com.orkes.remote.protocol.PhoneIntro
import com.orkes.remote.protocol.Project
import com.orkes.remote.protocol.json
import com.orkes.remote.store.PairedDesktop
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteClientTest {
    private val desktop = FakeDesktop()

    private fun client(tunnel: FakeTunnel) = RemoteClient(FakeOpener(tunnel), Identity.generate(), "Lily's Pixel", now = { 1_000 })

    private val pairs: (Message?) -> List<Message> = { message ->
        if (message == null) listOf(Message.notification("pairing.accepted")) else emptyList()
    }

    private val hello = DesktopHello("Mac", "0.1.3", 1, listOf(Project("p", "orkes")))

    private val answersHello: (Message?) -> List<Message> = { message ->
        if (message?.method == "hello" && message.id != null) {
            listOf(
                Message.notification("chat.updated"),
                Message(id = message.id, result = json.encodeToJsonElement(DesktopHello.serializer(), hello)),
            )
        } else {
            emptyList()
        }
    }

    @Test
    fun pairsWhenTheDesktopAllows() = runTest {
        val tunnel = FakeTunnel(desktop, script = pairs)
        val progress = mutableListOf<PairingProgress>()
        val paired = client(tunnel).pair(desktop.offer) { progress += it }
        assertEquals("abcdefghijklmnopqrstuvwxyz", paired.desktopId)
        assertEquals(PhoneIntro("Lily's Pixel"), tunnel.intro)
        assertEquals(listOf("pairing.ready", "pairing.confirmed"), tunnel.heard.map { it.method })
        assertEquals(listOf(PairingProgress.CONNECTING, PairingProgress.AWAITING_APPROVAL), progress)
    }

    @Test
    fun aDeniedPairingThrows() {
        val tunnel = FakeTunnel(desktop) { message ->
            if (message == null) listOf(Message.notification("pairing.rejected")) else emptyList()
        }
        assertThrows(PairingException.Rejected::class.java) { runBlocking { client(tunnel).pair(desktop.offer) {} } }
    }

    @Test
    fun anExpiredCodeIsNotTried() {
        val tunnel = FakeTunnel(desktop, script = pairs)
        val late = RemoteClient(FakeOpener(tunnel), Identity.generate(), "Pixel", now = { 4_000_000_000 })
        assertThrows(PairingException.Expired::class.java) { runBlocking { late.pair(desktop.offer) {} } }
        assertTrue(tunnel.heard.isEmpty())
    }

    @Test
    fun saysHello() = runTest {
        val tunnel = FakeTunnel(desktop, script = answersHello)
        assertEquals(hello, client(tunnel).hello(PairedDesktop.from(desktop.offer, 0)))
    }

    @Test
    fun aHostileTunnelPairsNothing() {
        for (hostility in listOf(Hostility.OTHER_KEY, Hostility.CHANGE)) {
            val tunnel = FakeTunnel(desktop, hostility, pairs)
            assertThrows(hostility.name, NoiseException::class.java) { runBlocking { client(tunnel).pair(desktop.offer) {} } }
            assertTrue(hostility.name, tunnel.heard.none { it.method == "pairing.confirmed" })
        }
    }

    @Test
    fun aHostileTunnelEndsTheSession() {
        for (hostility in Hostility.entries - Hostility.NONE) {
            val tunnel = FakeTunnel(desktop, hostility, answersHello)
            assertThrows(hostility.name, NoiseException::class.java) {
                runBlocking { client(tunnel).hello(PairedDesktop.from(desktop.offer, 0)) }
            }
        }
    }
}
