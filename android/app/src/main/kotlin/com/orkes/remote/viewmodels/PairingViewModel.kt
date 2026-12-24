package com.orkes.remote.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orkes.remote.pairing.PairingOffer
import com.orkes.remote.tunnel.ConnectionException
import com.orkes.remote.tunnel.PairingException
import com.orkes.remote.tunnel.PairingProgress
import com.orkes.remote.tunnel.RemoteLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface PairingState {
    data object Scanning : PairingState

    data object Connecting : PairingState

    data class AwaitingApproval(val desktop: String) : PairingState

    data class Paired(val desktop: String) : PairingState

    data class Failed(val message: String) : PairingState
}

class PairingViewModel(private val link: RemoteLink, private val desktops: DesktopsViewModel) : ViewModel() {
    private val _state = MutableStateFlow<PairingState>(PairingState.Scanning)
    val state: StateFlow<PairingState> = _state.asStateFlow()

    /** Codes read while not scanning are ignored. */
    suspend fun scanned(text: String) {
        if (_state.value != PairingState.Scanning) return
        val offer = PairingOffer.parse(text)
        if (offer == null) {
            _state.value = PairingState.Failed("This QR code is not an Orkes pairing code.")
            return
        }
        _state.value = PairingState.Connecting
        try {
            val desktop = link.pair(offer) { progress ->
                if (progress == PairingProgress.AWAITING_APPROVAL && _state.value == PairingState.Connecting) {
                    _state.value = PairingState.AwaitingApproval(offer.name)
                }
            }
            desktops.add(desktop)
            _state.value = PairingState.Paired(desktop.name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _state.value = PairingState.Failed(describe(error))
        }
    }

    fun onScanned(text: String) {
        viewModelScope.launch { scanned(text) }
    }

    fun scanAgain() {
        _state.value = PairingState.Scanning
    }
}

internal fun describe(error: Exception): String = when (error) {
    is PairingException.Expired, is ConnectionException.ClosedByDesktop ->
        "The code expired or was already used. Show a new one in Orkes."
    is PairingException.Rejected -> "Pairing was refused in Orkes."
    is ConnectionException.Offline -> "The desktop is not connected to its tunnel."
    is ConnectionException.Refused -> "The tunnel refused the code's token."
    is ConnectionException.Failed -> "Pairing failed: ${error.message}"
    else -> "Pairing failed."
}
