package com.orkes.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orkes.remote.protocol.ChatChoices
import com.orkes.remote.protocol.ChatEntry
import com.orkes.remote.protocol.ChatSummary
import com.orkes.remote.protocol.ChoiceOption
import com.orkes.remote.protocol.ChoicePicker
import com.orkes.remote.viewmodels.ChatViewModel

@Composable
internal fun ChatList(chats: List<ChatSummary>, onOpen: (ChatSummary) -> Unit) {
    if (chats.isEmpty()) return Empty(title = "No Chats", text = "Start one with New Chat or New Orchestrator Session.")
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
    // Follows a reply as it grows, unless scrolled up to read.
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }
            .collect { (scrolling, more) -> if (scrolling) following = !more }
    }
    LaunchedEffect(state.pending.size) { if (state.pending.isNotEmpty()) following = true }
    LaunchedEffect(state.entries, state.pending, state.activity) {
        val count = list.layoutInfo.totalItemsCount
        if (following && count > 0) list.scrollToItem(count - 1)
    }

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
            items(state.pending) { text -> Box(Modifier.alpha(0.6f)) { Entry(ChatEntry("user", text)) {} } }
            state.activity?.let { activity ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            activity,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // The end, to scroll to.
            item { Box(Modifier.size(1.dp)) }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        state.choices?.let { Choices(it, model) }
        if (state.choices == null && state.desktopTooOld && state.error == null) {
            Text(
                "Update Orkes on the computer to choose the model here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 5)
            if (state.working) TextButton(onClick = { model.launch { stop() } }) { Text("Stop") }
            TextButton(
                enabled = state.canSend && draft.isNotBlank(),
                onClick = {
                    val text = draft
                    draft = ""
                    model.launch { if (!send(text) && draft.isEmpty()) draft = text }
                },
            ) { Text("Send") }
        }
    }
}

@Composable
private fun Choices(choices: ChatChoices, model: ChatViewModel) {
    Column(Modifier.padding(horizontal = 12.dp)) {
        choices.next?.let { next ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((role, label) in listOf("planning" to "Plan", "execution" to "Execute")) {
                    FilterChip(
                        selected = next == role,
                        onClick = { model.launch { sendNextTo(role) } },
                        label = { Text(label) },
                    )
                }
            }
        }
        if (choices.reading) {
            Text(
                "Reading models…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (picker in choices.pickers) {
                val title = when (picker.role) {
                    "planning" -> "Plan · ${picker.label}"
                    "execution" -> "Execute · ${picker.label}"
                    "review" -> "Review · ${picker.label}"
                    else -> picker.label
                }
                ChoiceMenu(title, picker.options, picker, model)
                picker.effort?.let { ChoiceMenu(it, picker.efforts, picker, model) }
            }
        }
    }
}

@Composable
private fun ChoiceMenu(title: String, options: List<ChoiceOption>, picker: ChoicePicker, model: ChatViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(title, maxLines = 1) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { position, option ->
                if (option.group != null && option.group != options.getOrNull(position - 1)?.group) {
                    Text(
                        option.group,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon = { if (option.chosen) Text("✓") },
                    onClick = {
                        open = false
                        model.launch { choose(option, picker) }
                    },
                )
            }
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
