package com.orkes.remote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orkes.remote.protocol.Project
import com.orkes.remote.tunnel.RemoteLink
import com.orkes.remote.viewmodels.ChangesViewModel
import com.orkes.remote.viewmodels.ChatViewModel
import com.orkes.remote.viewmodels.ChatsViewModel
import com.orkes.remote.viewmodels.DesktopSession
import com.orkes.remote.viewmodels.DiffViewModel
import com.orkes.remote.viewmodels.FileViewModel
import com.orkes.remote.viewmodels.FolderViewModel
import com.orkes.remote.viewmodels.DesktopRow
import com.orkes.remote.viewmodels.DesktopStatus
import com.orkes.remote.viewmodels.DesktopsViewModel
import com.orkes.remote.viewmodels.PairingViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesktopsScreen(
    model: DesktopsViewModel,
    link: RemoteLink,
    opened: Pair<String, String>? = null,
    onOpened: () -> Unit = {},
) {
    val rows by model.rows.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    // Each pairing gets a view model of its own, by this count.
    var pairing by remember { mutableIntStateOf(0) }
    var pairingOpen by remember { mutableStateOf(false) }
    val places = remember { mutableStateListOf<Place>() }
    val sessions = remember { mutableMapOf<String, DesktopSession>() }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { model.refresh() }
    LaunchedEffect(opened) {
        val (desktop, chat) = opened ?: return@LaunchedEffect
        pairingOpen = false
        places.clear()
        places += Place.Desktop(desktop)
        places += Place.Chat(desktop, "", chat, "Chat")
        onOpened()
    }

    if (pairingOpen) {
        val pairingModel = viewModel(key = "pairing-$pairing") { PairingViewModel(link, model) }
        PairingScreen(pairingModel, onClose = {
            pairingOpen = false
            model.refreshNow()
        })
        return
    }

    val place = places.lastOrNull()
    val row = place?.let { open -> rows.firstOrNull { it.desktop.desktopId == open.desktop } }
    if (place != null && row != null) {
        val back: () -> Unit = { places.removeAt(places.lastIndex) }
        BackHandler(onBack = back)
        val session = sessions.getOrPut(row.desktop.desktopId) { DesktopSession(link, row.desktop) }
        val key = places.size.toString() + place.toString()
        when (place) {
            is Place.Desktop -> DesktopScreen(row, onProject = { places += Place.Project(place.desktop, it) }, onBack = back)
            is Place.Project -> ProjectPage(
                place.project.name,
                onChats = { places += Place.Chats(place.desktop, place.project.id) },
                onFiles = { places += Place.Folder(place.desktop, place.project.id, null, place.project.name) },
                onChanges = { places += Place.Changes(place.desktop, place.project.id) },
                onBack = back,
            )
            is Place.Folder -> Page(place.title, back) {
                Loading(viewModel(key = key) { FolderViewModel(session, place.project, place.path) }) { entries ->
                    FolderList(entries) { entry ->
                        places += if (entry.folder) {
                            Place.Folder(place.desktop, place.project, entry.path, entry.name)
                        } else {
                            Place.File(place.desktop, place.project, entry.path, entry.name)
                        }
                    }
                }
            }
            is Place.Chats -> Page("Chats", back) {
                Column {
                    Row {
                        TextButton(onClick = { places += Place.Chat(place.desktop, place.project, null, "New Chat") }) { Text("New Chat") }
                        TextButton(onClick = {
                            places += Place.Chat(place.desktop, place.project, null, "New Session", kind = "orchestrator")
                        }) { Text("New Orchestrator Session") }
                    }
                    Loading(viewModel(key = key) { ChatsViewModel(session, place.project) }) { chats ->
                        ChatList(chats) { places += Place.Chat(place.desktop, place.project, it.id, it.title, it.kind) }
                    }
                }
            }
            is Place.Chat -> Page(place.title.ifEmpty { "Untitled" }, back) {
                ChatScreen(viewModel(key = key) { ChatViewModel(session, place.project, place.chat, place.kind) })
            }
            is Place.File -> Page(place.title, back) {
                Loading(viewModel(key = key) { FileViewModel(session, place.project, place.path) }) { FileText(it) }
            }
            is Place.Changes -> Page("Source Control", back) {
                Loading(viewModel(key = key) { ChangesViewModel(session, place.project) }) { repositories ->
                    ChangeLists(repositories) { change, staged -> places += Place.Diff(place.desktop, place.project, change, staged) }
                }
            }
            is Place.Diff -> Page(place.change.path.substringAfterLast('/'), back) {
                Loading(viewModel(key = key) { DiffViewModel(session, place.project, place.change, place.staged) }) { DiffLines(it) }
            }
        }
        return
    }
    if (places.isEmpty()) {
        LaunchedEffect(Unit) {
            sessions.values.forEach { it.close() }
            sessions.clear()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Desktops") },
                actions = {
                    TextButton(onClick = {
                        pairing += 1
                        pairingOpen = true
                    }) { Text("Pair") }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    model.refresh()
                    refreshing = false
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            if (rows.isEmpty()) {
                Empty(
                    title = "No Desktops",
                    text = "In Orkes, open Orchestrator Settings, choose Show QR Code, and scan it.",
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) } }
                items(rows, key = { it.desktop.desktopId }) { row ->
                    Row(row, onOpen = { places += Place.Desktop(row.desktop.desktopId) }, onRemove = { model.remove(row.desktop.desktopId) })
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun Row(row: DesktopRow, onOpen: () -> Unit, onRemove: () -> Unit) {
    val (text, color) = statusText(row.status)
    ListItem(
        headlineContent = { Text(row.desktop.name) },
        supportingContent = { Text(text, color = color) },
        trailingContent = { TextButton(onClick = onRemove) { Text("Remove") } },
        modifier = Modifier.clickable(onClick = onOpen),
    )
}

@Composable
private fun statusText(status: DesktopStatus): Pair<String, Color> {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val warning = MaterialTheme.colorScheme.error
    return when (status) {
        DesktopStatus.Checking -> "Checking…" to muted
        is DesktopStatus.Online -> {
            val count = status.projects.size
            "Online · $count project${if (count == 1) "" else "s"}" to MaterialTheme.colorScheme.primary
        }
        DesktopStatus.Offline -> "Offline" to muted
        DesktopStatus.NotPaired -> "Removed in Orkes: pair again or remove it" to warning
        is DesktopStatus.Failed -> status.reason to warning
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesktopScreen(row: DesktopRow, onProject: (Project) -> Unit, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(row.desktop.name) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        when (val status = row.status) {
            is DesktopStatus.Online -> LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                item { Text("Projects", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp)) }
                items(status.projects, key = { it.id }) { project ->
                    ListItem(headlineContent = { Text(project.name) }, modifier = Modifier.clickable { onProject(project) })
                }
            }
            else -> Box(Modifier.padding(padding)) { Row(row, onOpen = {}, onRemove = {}) }
        }
    }
}

private sealed interface Place {
    val desktop: String

    data class Desktop(override val desktop: String) : Place

    data class Project(override val desktop: String, val project: com.orkes.remote.protocol.Project) : Place

    data class Folder(override val desktop: String, val project: String, val path: String?, val title: String) : Place

    data class File(override val desktop: String, val project: String, val path: String, val title: String) : Place

    data class Changes(override val desktop: String, val project: String) : Place

    data class Chats(override val desktop: String, val project: String) : Place

    data class Chat(
        override val desktop: String,
        val project: String,
        val chat: String?,
        val title: String,
        val kind: String = "chat",
    ) : Place

    data class Diff(
        override val desktop: String,
        val project: String,
        val change: com.orkes.remote.protocol.FileChange,
        val staged: Boolean,
    ) : Place
}

@Composable
internal fun Empty(title: String, text: String, action: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action()
    }
}
