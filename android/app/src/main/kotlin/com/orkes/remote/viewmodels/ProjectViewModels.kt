package com.orkes.remote.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orkes.remote.protocol.ChangeList
import com.orkes.remote.protocol.Diff
import com.orkes.remote.protocol.DiffLine
import com.orkes.remote.protocol.FileChange
import com.orkes.remote.protocol.FileEntry
import com.orkes.remote.protocol.FileErrorCode
import com.orkes.remote.protocol.FileList
import com.orkes.remote.protocol.FileText
import com.orkes.remote.protocol.RepositoryChanges
import com.orkes.remote.store.PairedDesktop
import com.orkes.remote.tunnel.ConnectionException
import com.orkes.remote.tunnel.DesktopConnection
import com.orkes.remote.tunnel.RemoteLink
import com.orkes.remote.tunnel.RpcException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

class DesktopSession(private val link: RemoteLink, val desktop: PairedDesktop) {
    private val lock = Mutex()
    private var connection: DesktopConnection? = null

    /** Sends `method`; a request on a session that ended is tried once more on a new one. */
    suspend fun <T> call(method: String, params: JsonElement, serializer: KSerializer<T>): T = try {
        open().call(method, params, serializer)
    } catch (error: RpcException) {
        throw error
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        lock.withLock { connection = null }
        open().call(method, params, serializer)
    }

    suspend fun open(): DesktopConnection = lock.withLock {
        connection ?: link.connect(desktop).also { connection = it }
    }

    suspend fun close() {
        lock.withLock { connection.also { connection = null } }?.close()
    }
}

sealed interface Loaded<out T> {
    data object Loading : Loaded<Nothing>

    data class Done<T>(val value: T) : Loaded<T>

    data class Failed(val reason: String) : Loaded<Nothing>
}

internal fun explain(error: Exception): String = when (error) {
    is RpcException -> when (error.error.code) {
        FileErrorCode.BINARY -> "This file is not text."
        FileErrorCode.TOO_LARGE -> "This file is larger than 1 MB."
        FileErrorCode.OUTSIDE -> "This file is outside the project."
        FileErrorCode.NOT_FOUND -> "This file is gone."
        else -> error.error.message
    }
    is ConnectionException.Offline -> "The desktop is offline."
    is ConnectionException.Refused -> "The tunnel refused this phone's token."
    is ConnectionException.ClosedByDesktop -> "The desktop ended the connection."
    is ConnectionException.Failed -> error.message ?: "The connection failed."
    else -> "The desktop could not be reached."
}

abstract class LoadingViewModel<T> : ViewModel() {
    private val _state = MutableStateFlow<Loaded<T>>(Loaded.Loading)
    val state: StateFlow<Loaded<T>> = _state.asStateFlow()

    protected abstract suspend fun fetch(): T

    suspend fun load() {
        _state.value = try {
            Loaded.Done(fetch())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Loaded.Failed(explain(error))
        }
    }

    fun reload() {
        viewModelScope.launch { load() }
    }
}

private fun params(vararg pairs: Pair<String, Any>) = buildJsonObject {
    for ((key, value) in pairs) {
        put(
            key,
            when (value) {
                is Boolean -> JsonPrimitive(value)
                else -> JsonPrimitive(value.toString())
            },
        )
    }
}

/** `path` null is the project's top. */
class FolderViewModel(
    private val session: DesktopSession,
    val project: String,
    val path: String?,
) : LoadingViewModel<List<FileEntry>>() {
    override suspend fun fetch(): List<FileEntry> {
        val params = if (path == null) params("project" to project) else params("project" to project, "path" to path)
        return session.call("files.list", params, FileList.serializer()).entries
    }
}

class FileViewModel(
    private val session: DesktopSession,
    private val project: String,
    private val path: String,
) : LoadingViewModel<String>() {
    override suspend fun fetch(): String =
        session.call("files.read", params("project" to project, "path" to path), FileText.serializer()).text
}

class ChangesViewModel(
    private val session: DesktopSession,
    private val project: String,
) : LoadingViewModel<List<RepositoryChanges>>() {
    override suspend fun fetch(): List<RepositoryChanges> =
        session.call("changes.list", params("project" to project), ChangeList.serializer()).repositories
}

class DiffViewModel(
    private val session: DesktopSession,
    private val project: String,
    val change: FileChange,
    val staged: Boolean,
) : LoadingViewModel<List<DiffLine>>() {
    override suspend fun fetch(): List<DiffLine> = session.call(
        "changes.diff",
        params("project" to project, "path" to change.path, "staged" to staged),
        Diff.serializer(),
    ).lines
}
