package com.orkes.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orkes.remote.protocol.ChatEntry
import com.orkes.remote.protocol.ChatSummary
import com.orkes.remote.viewmodels.ChatViewModel

@Composable
internal fun ChatList(chats: List<ChatSummary>, onOpen: (ChatSummary) -> Unit) {
    if (chats.isEmpty()) return Empty(title = "No Chats", text = "Start one with New Chat.")
    LazyColumn(Modifier.fillMaxSize()) {
        items(chats, key = { it.id }) { chat ->
            val kind = if (chat.kind == "orchestrator") "Orchestrator" else "Chat"
            val state = when (chat.state) {
                "waiting" -> " · Waiting for you"
                "working" -> " · Working"
                else -> ""
            }
            ListItem(
                headlineContent = { Text(chat.title.ifEmpty { "Untitled" }, maxLines = 1) },
                supportingContent = { Text(kind + state) },
                modifier = Modifier.clickable { onOpen(chat) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
internal fun ChatScreen(model: ChatViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(model) { model.follow() }
    DisposableEffect(model) { onDispose { model.launch { close() } } }
    LaunchedEffect(state.entries.size) { if (state.entries.isNotEmpty()) list.animateScrollToItem(state.entries.lastIndex) }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        ) {
            itemsIndexed(state.entries) { position, entry ->
                Entry(entry) { option -> model.launch { answer(position, option) } }
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 5)
            if (state.working) TextButton(onClick = { model.launch { stop() } }) { Text("Stop") }
            TextButton(
                enabled = !state.sending && draft.isNotBlank(),
                onClick = {
                    val text = draft
                    model.launch { if (send(text)) draft = "" }
                },
            ) { Text("Send") }
        }
    }
}

@Composable
private fun Entry(entry: ChatEntry, answer: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (entry.kind) {
        "user" -> Text(
            entry.text,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp))
                .padding(10.dp),
        )
        "agent" -> Text(entry.text)
        "tool" -> Text(
            (when (entry.detail) { "done" -> "✓ "; "failed" -> "✗ "; else -> "⋯ " }) + entry.text,
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        "phase" -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider()
            Text(entry.text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            entry.detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = muted) }
        }
        "permission" -> Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(12.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(entry.text, fontWeight = FontWeight.Bold)
            val chosen = entry.chosen
            if (chosen != null) {
                Text("Answered: " + (entry.options?.firstOrNull { it.id == chosen }?.name ?: chosen), color = muted)
            } else {
                for (option in entry.options.orEmpty()) {
                    if (option.kind.startsWith("reject")) {
                        OutlinedButton(onClick = { answer(option.id) }) { Text(option.name) }
                    } else {
                        Button(onClick = { answer(option.id) }) { Text(option.name) }
                    }
                }
            }
        }
        // The agent's reasoning, kept by the desktop but not shown.
        "thought" -> Unit
        else -> Text(entry.text, style = MaterialTheme.typography.bodySmall, color = muted)
    }
}
