package com.orkes.remote.viewmodels

import com.orkes.remote.pairing.PairingOffer
import com.orkes.remote.protocol.DesktopHello
import com.orkes.remote.protocol.Project
import com.orkes.remote.store.DesktopStore
import com.orkes.remote.store.PairedDesktop
import com.orkes.remote.tunnel.ConnectionException
import com.orkes.remote.tunnel.DesktopConnection
import com.orkes.remote.tunnel.PairingException
import com.orkes.remote.tunnel.PairingProgress
import com.orkes.remote.tunnel.RemoteLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

private fun link(desktop: String = "abcdefghijklmnopqrstuvwxyz"): String {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    return "orkes://pair?v=1&relay=https%3A%2F%2Forkes-tunnel.tachyon.cyou&token=ork_abc&name=Lily%27s%20Mac" +
        "&desktop=$desktop&key=${encoder.encodeToString(ByteArray(32) { 7 })}" +
        "&secret=${encoder.encodeToString(ByteArray(32) { 9 })}&expires=4000000000"
}

private fun desktop(id: String) = PairedDesktop.from(PairingOffer.parse(link(id))!!, 0)

private class MemoryStore(var desktops: List<PairedDesktop> = emptyList()) : DesktopStore {
    override fun load() = desktops

    override fun save(desktops: List<PairedDesktop>) {
        this.desktops = desktops
    }
}

private class FakeLink(
    val pairing: (PairingOffer) -> PairedDesktop = { PairedDesktop.from(it, 0) },
    val hellos: Map<String, Result<DesktopHello>> = emptyMap(),
) : RemoteLink {
    override suspend fun pair(offer: PairingOffer, progress: (PairingProgress) -> Unit): PairedDesktop {
        progress(PairingProgress.CONNECTING)
        progress(PairingProgress.AWAITING_APPROVAL)
        return pairing(offer)
    }

    override suspend fun hello(desktop: PairedDesktop): DesktopHello =
        (hellos[desktop.desktopId] ?: Result.failure(ConnectionException.Offline())).getOrThrow()

    override suspend fun connect(desktop: PairedDesktop): DesktopConnection = throw ConnectionException.Offline()
}

class PairingViewModelTest {
    @Test
    fun pairingKeepsTheDesktop() = runTest {
        val store = MemoryStore()
        val desktops = DesktopsViewModel(FakeLink(), store)
        val pairing = PairingViewModel(FakeLink(), desktops)

        pairing.scanned(link())

        assertEquals(PairingState.Paired("Lily's Mac"), pairing.state.value)
        assertEquals(listOf("abcdefghijklmnopqrstuvwxyz"), store.desktops.map { it.desktopId })
        assertEquals(1, desktops.rows.value.size)
    }

    @Test
    fun aRefusedPairingKeepsNothing() = runTest {
        val store = MemoryStore()
        val refusing = FakeLink(pairing = { throw PairingException.Rejected() })
        val pairing = PairingViewModel(refusing, DesktopsViewModel(refusing, store))

        pairing.scanned(link())

        assertEquals(PairingState.Failed("Pairing was refused in Orkes."), pairing.state.value)
        assertTrue(store.desktops.isEmpty())
        pairing.scanAgain()
        assertEquals(PairingState.Scanning, pairing.state.value)
    }

    @Test
    fun anExpiredOrUsedCodeSaysSo() = runTest {
        val closing = FakeLink(pairing = { throw ConnectionException.ClosedByDesktop() })
        val pairing = PairingViewModel(closing, DesktopsViewModel(closing, MemoryStore()))
        pairing.scanned(link())
        assertEquals(
            PairingState.Failed("The code expired or was already used. Show a new one in Orkes."),
            pairing.state.value,
        )
    }

    @Test
    fun anotherQrCodeIsNotPaired() = runTest {
        val pairing = PairingViewModel(FakeLink(), DesktopsViewModel(FakeLink(), MemoryStore()))
        pairing.scanned("https://example.com")
        assertEquals(PairingState.Failed("This QR code is not an Orkes pairing code."), pairing.state.value)
    }
}

class DesktopsViewModelTest {
    @Test
    fun eachDesktopShowsWhetherItIsOnline() = runTest {
        val hello = DesktopHello("Mac", "0.1.3", 1, listOf(Project("p", "orkes")))
        val link = FakeLink(
            hellos = mapOf(
                "online" to Result.success(hello),
                "removed" to Result.failure(ConnectionException.ClosedByDesktop()),
            ),
        )
        val model = DesktopsViewModel(link, MemoryStore(listOf(desktop("online"), desktop("offline"), desktop("removed"))))

        model.refresh()

        assertEquals(
            listOf(DesktopStatus.Online(hello.projects), DesktopStatus.Offline, DesktopStatus.NotPaired),
            model.rows.value.map { it.status },
        )
    }

    @Test
    fun removingADesktopForgetsIt() {
        val store = MemoryStore(listOf(desktop("one"), desktop("two")))
        DesktopsViewModel(FakeLink(), store).remove("one")
        assertEquals(listOf("two"), store.desktops.map { it.desktopId })
    }
}
