package com.orkes.remote.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orkes.remote.noise.NoiseException
import com.orkes.remote.protocol.Project
import com.orkes.remote.store.DesktopStore
import com.orkes.remote.store.PairedDesktop
import com.orkes.remote.tunnel.ConnectionException
import com.orkes.remote.tunnel.RemoteLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface DesktopStatus {
    data object Checking : DesktopStatus

    data class Online(val projects: List<Project>) : DesktopStatus

    data object Offline : DesktopStatus

    data object NotPaired : DesktopStatus

    data class Failed(val reason: String) : DesktopStatus
}

data class DesktopRow(val desktop: PairedDesktop, val status: DesktopStatus)

class DesktopsViewModel(private val link: RemoteLink, private val store: DesktopStore) : ViewModel() {
    private val _rows = MutableStateFlow<List<DesktopRow>>(emptyList())
    val rows: StateFlow<List<DesktopRow>> = _rows.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        try {
            _rows.value = store.load().map { DesktopRow(it, DesktopStatus.Checking) }
        } catch (_: Exception) {
            _error.value = "The paired desktops could not be read."
        }
    }

    suspend fun refresh() = coroutineScope {
        _rows.update { rows -> rows.map { it.copy(status = DesktopStatus.Checking) } }
        for (row in _rows.value) {
            launch {
                val status = status(row.desktop)
                _rows.update { rows ->
                    rows.map { if (it.desktop.desktopId == row.desktop.desktopId) it.copy(status = status) else it }
                }
            }
        }
    }

    fun refreshNow() {
        viewModelScope.launch { refresh() }
    }

    fun add(desktop: PairedDesktop) {
        _rows.update { rows ->
            rows.filter { it.desktop.desktopId != desktop.desktopId } + DesktopRow(desktop, DesktopStatus.Checking)
        }
        save()
    }

    fun remove(desktopId: String) {
        _rows.update { rows -> rows.filter { it.desktop.desktopId != desktopId } }
        save()
    }

    private fun save() {
        try {
            store.save(_rows.value.map { it.desktop })
            _error.value = null
        } catch (_: Exception) {
            _error.value = "The paired desktops could not be saved."
        }
    }

    private suspend fun status(desktop: PairedDesktop): DesktopStatus = try {
        DesktopStatus.Online(link.hello(desktop).projects)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ConnectionException.Offline) {
        DesktopStatus.Offline
    } catch (_: ConnectionException.ClosedByDesktop) {
        DesktopStatus.NotPaired
    } catch (error: NoiseException) {
        if (error.reason == NoiseException.Reason.REJECTED) DesktopStatus.NotPaired else DesktopStatus.Failed(describe(error))
    } catch (error: Exception) {
        DesktopStatus.Failed(describe(error))
    }
}
