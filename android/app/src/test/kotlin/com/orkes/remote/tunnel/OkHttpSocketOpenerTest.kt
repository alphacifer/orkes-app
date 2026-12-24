package com.orkes.remote.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class OkHttpSocketOpenerTest {
    @Test
    fun thePhoneAddressFollowsTheRelays() {
        assertEquals(
            "wss://orkes-tunnel.tachyon.cyou/v1/phone?desktop=abc",
            phoneUrl(URI("https://orkes-tunnel.tachyon.cyou"), "abc"),
        )
        assertEquals("ws://10.0.2.2:8787/base/v1/phone?desktop=abc", phoneUrl(URI("http://10.0.2.2:8787/base/"), "abc"))
    }

    @Test
    fun theTunnelsAnswersSayWhy() {
        assertTrue(openError(401, null) is ConnectionException.Refused)
        assertTrue(openError(404, null) is ConnectionException.Offline)
        assertTrue(closeError(4410) is ConnectionException.Offline)
        assertTrue(closeError(1000) is ConnectionException.ClosedByDesktop)
        assertEquals("the tunnel answered 429", openError(429, null).message)
    }
}
