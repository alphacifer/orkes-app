package com.orkes.remote.pairing

import java.net.URI
import java.net.URLDecoder
import java.util.Base64

class PairingOffer private constructor(
    val relay: URI,
    val token: String,
    val name: String,
    val desktopId: String,
    val publicKey: ByteArray,
    val secret: ByteArray,
    val expiresAt: Long,
) {
    fun isOpen(nowSeconds: Long): Boolean = nowSeconds < expiresAt

    // Never prints the token or the secret.
    override fun toString(): String = "PairingOffer(relay=$relay, desktopId=$desktopId, expiresAt=$expiresAt)"

    companion object {
        fun parse(link: String): PairingOffer? {
            val uri = runCatching { URI(link) }.getOrNull() ?: return null
            if (uri.scheme != "orkes" || uri.host != "pair") return null
            val fields = uri.rawQuery.orEmpty().split("&").mapNotNull { pair ->
                val parts = pair.split("=", limit = 2)
                if (parts.size != 2) null else parts[0] to URLDecoder.decode(parts[1], Charsets.UTF_8)
            }.toMap()
            if (fields["v"] != "1") return null
            return PairingOffer(
                relay = fields["relay"]?.let { runCatching { URI(it) }.getOrNull() } ?: return null,
                token = fields["token"] ?: return null,
                name = fields["name"] ?: return null,
                desktopId = fields["desktop"] ?: return null,
                publicKey = fields["key"]?.base64Url()?.takeIf { it.size == 32 } ?: return null,
                secret = fields["secret"]?.base64Url()?.takeIf { it.size == 32 } ?: return null,
                expiresAt = fields["expires"]?.toLongOrNull() ?: return null,
            )
        }
    }
}

private fun String.base64Url(): ByteArray? = runCatching { Base64.getUrlDecoder().decode(this) }.getOrNull()
