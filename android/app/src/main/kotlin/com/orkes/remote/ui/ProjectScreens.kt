package com.orkes.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orkes.remote.protocol.DiffLine
import com.orkes.remote.protocol.FileChange
import com.orkes.remote.protocol.FileEntry
import com.orkes.remote.protocol.RepositoryChanges
import com.orkes.remote.viewmodels.Loaded
import com.orkes.remote.viewmodels.LoadingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding -> Box(Modifier.padding(padding).fillMaxSize()) { content() } }
}

@Composable
internal fun <T> Loading(model: LoadingViewModel<T>, content: @Composable (T) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.load() }
    when (val current = state) {
        Loaded.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Loaded.Done -> content(current.value)
        is Loaded.Failed -> Empty(title = "Not Available", text = current.reason) {
            TextButton(onClick = model::reload) { Text("Try Again") }
        }
    }
}

@Composable
internal fun ProjectPage(name: String, onChats: () -> Unit, onFiles: () -> Unit, onChanges: () -> Unit, onBack: () -> Unit) {
    Page(name, onBack) {
        Column {
            ListItem(headlineContent = { Text("Chats") }, modifier = Modifier.clickable(onClick = onChats))
            HorizontalDivider()
            ListItem(headlineContent = { Text("Files") }, modifier = Modifier.clickable(onClick = onFiles))
            HorizontalDivider()
            ListItem(headlineContent = { Text("Source Control") }, modifier = Modifier.clickable(onClick = onChanges))
        }
    }
}

@Composable
internal fun FolderList(entries: List<FileEntry>, onOpen: (FileEntry) -> Unit) {
    if (entries.isEmpty()) return Empty(title = "Empty Folder", text = "")
    LazyColumn(Modifier.fillMaxSize()) {
        items(entries, key = { it.path }) { entry ->
            ListItem(
                headlineContent = { Text(entry.name) },
                supportingContent = if (entry.folder) ({ Text("Folder") }) else null,
                modifier = Modifier.clickable { onOpen(entry) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
internal fun FileText(text: String) {
    SelectionContainer {
        Text(
            text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(16.dp),
        )
    }
}

@Composable
internal fun ChangeLists(repositories: List<RepositoryChanges>, onOpen: (FileChange, Boolean) -> Unit) {
    if (repositories.isEmpty()) return Empty(title = "No Repository", text = "The project's folders are in no git repository.")
    LazyColumn(Modifier.fillMaxSize()) {
        for (repository in repositories) {
            item(key = repository.root) {
                Text(
                    "${repository.name} · ${repository.branch}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(16.dp),
                )
            }
            group("Staged", repository.staged, staged = true, onOpen)
            group("Changes", repository.unstaged, staged = false, onOpen)
            group("Conflicts", repository.conflicts, staged = false, onOpen)
            if (repository.staged.isEmpty() && repository.unstaged.isEmpty() && repository.conflicts.isEmpty()) {
                item { Text("No changes", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.group(
    title: String,
    changes: List<FileChange>,
    staged: Boolean,
    onOpen: (FileChange, Boolean) -> Unit,
) {
    if (changes.isEmpty()) return
    item { Text(title, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp)) }
    items(changes) { change ->
        ListItem(
            headlineContent = { Text(change.path.substringAfterLast('/')) },
            supportingContent = { Text(change.kind.replace('_', ' ')) },
            modifier = Modifier.clickable { onOpen(change, staged) },
        )
    }
}

@Composable
internal fun DiffLines(lines: List<DiffLine>) {
    if (lines.isEmpty()) return Empty(title = "No Differences", text = "")
    val added = Color(0x2600A000)
    val removed = Color(0x26E00000)
    LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
        items(lines) { line ->
            val (prefix, color) = when (line.kind) {
                "added" -> "+ " to added
                "removed" -> "- " to removed
                "gap" -> "⋯ " to Color.Transparent
                else -> "  " to Color.Transparent
            }
            Text(
                prefix + line.text,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().background(color).padding(horizontal = 16.dp),
            )
        }
    }
}
