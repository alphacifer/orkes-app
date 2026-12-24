package com.orkes.remote.pairing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PairingOfferTest {
    private val key = ByteArray(32) { 7 }
    private val secret = ByteArray(32) { 9 }

    private fun link(version: String = "1", key: ByteArray = this.key): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return "orkes://pair?v=$version&relay=https%3A%2F%2Forkes-tunnel.tachyon.cyou&token=ork_abc" +
            "&name=Lily%27s%20Mac&desktop=abcdefghijklmnopqrstuvwxyz" +
            "&key=${encoder.encodeToString(key)}&secret=${encoder.encodeToString(secret)}&expires=4000000000"
    }

    @Test
    fun readsTheDesktopsLink() {
        val offer = PairingOffer.parse(link())!!
        assertEquals("https://orkes-tunnel.tachyon.cyou", offer.relay.toString())
        assertEquals("ork_abc", offer.token)
        assertEquals("Lily's Mac", offer.name)
        assertEquals("abcdefghijklmnopqrstuvwxyz", offer.desktopId)
        assertArrayEquals(key, offer.publicKey)
        assertArrayEquals(secret, offer.secret)
        assertTrue(offer.isOpen(3_999_999_999))
        assertFalse(offer.isOpen(4_000_000_000))
    }

    @Test
    fun otherLinksAreNotOffers() {
        assertNull(PairingOffer.parse("https://example.com"))
        assertNull(PairingOffer.parse("orkes://pair?v=2"))
        assertNull(PairingOffer.parse(link(version = "2")))
        assertNull(PairingOffer.parse(link(key = ByteArray(31))))
        assertNull(PairingOffer.parse("not a link at all"))
    }

    @Test
    fun neverPrintsItsSecrets() {
        val text = PairingOffer.parse(link()).toString()
        assertFalse(text.contains("ork_abc"))
        assertFalse(text.contains(Base64.getUrlEncoder().withoutPadding().encodeToString(secret)))
    }
}
