package com.orkes.remote.tunnel

import java.net.URI

interface PhoneSocket {
    suspend fun send(data: ByteArray)

    suspend fun receive(): ByteArray

    fun close()
}

fun interface SocketOpener {
    suspend fun open(relay: URI, token: String, desktopId: String): PhoneSocket
}

sealed class ConnectionException(message: String) : Exception(message) {
    class Offline : ConnectionException("the desktop is offline")

    class Refused : ConnectionException("the tunnel refused the token")

    /**
     * The desktop ended the connection: it does not know this phone, or the
     * pairing code was used or expired.
     */
    class ClosedByDesktop : ConnectionException("the desktop closed the connection")

    class Failed(reason: String) : ConnectionException(reason)
}
