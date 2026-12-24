package com.orkes.remote.store

import com.orkes.remote.pairing.PairingOffer
import kotlinx.serialization.Serializable
import java.util.Base64

/** `pairedAt` is seconds since the epoch. */
@Serializable
data class PairedDesktop(
    val desktopId: String,
    val name: String,
    val relay: String,
    val token: String,
    /** Its static public key, base64. */
    val publicKey: String,
    val pairedAt: Long,
) {
    fun publicKeyBytes(): ByteArray = Base64.getDecoder().decode(publicKey)

    // Never prints the token.
    override fun toString(): String = "PairedDesktop(desktopId=$desktopId, name=$name, relay=$relay)"

    companion object {
        fun from(offer: PairingOffer, pairedAt: Long) = PairedDesktop(
            desktopId = offer.desktopId,
            name = offer.name,
            relay = offer.relay.toString(),
            token = offer.token,
            publicKey = Base64.getEncoder().encodeToString(offer.publicKey),
            pairedAt = pairedAt,
        )
    }
}

interface DesktopStore {
    fun load(): List<PairedDesktop>

    fun save(desktops: List<PairedDesktop>)
}
