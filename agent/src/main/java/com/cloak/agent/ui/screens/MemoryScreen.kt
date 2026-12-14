package com.cloak.agent.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cloak.agent.domain.model.MemoryItem

@Composable
fun MemoryScreen(
    memories: List<MemoryItem>,
    pending: List<MemoryItem>,
    results: List<MemoryItem>?,
    message: String?,
    onSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onPin: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    onAccept: (Long) -> Unit,
    onReject: (Long) -> Unit,
    onForgetAll: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var showForgetDialog by remember { mutableStateOf(false) }
    val shown = results ?: memories

    if (showForgetDialog) {
        AlertDialog(
            onDismissRequest = { showForgetDialog = false },
            title = { Text("Forget all memories?") },
            text = { Text("This deletes every saved memory and pending suggestion. It cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onForgetAll()
                        showForgetDialog = false
                        query = ""
                    },
                ) { Text("Delete all") }
            },
            dismissButton = {
                TextButton(onClick = { showForgetDialog = false }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
    ) {
        item {
            ScreenHeader(
                title = "Memory",
                subtitle = "Local only. Keyword search, not semantic search. Nothing leaves the phone.",
            )
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    if (it.isBlank()) onClearSearch() else onSearch(it)
                },
                label = { Text("Search memories") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }

        message?.let {
            item {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        if (pending.isNotEmpty()) {
            item { SectionTitle("Pending suggestions (${pending.size})") }
            items(pending, key = { "pending-${it.id}" }) { memory ->
                PendingCard(memory, onAccept = { onAccept(memory.id) }, onReject = { onReject(memory.id) })
            }
        }

        item {
            SectionTitle(
                if (results == null) "Saved memories (${memories.size})" else "Search results (${shown.size})",
            )
        }

        if (shown.isEmpty()) {
            item {
                Text(
                    text = if (results == null) {
                        "No memories yet. Say \"remember that...\" or let a task save a fact."
                    } else {
                        "No memory matches that search. Search uses keywords only."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        items(shown, key = { it.id }) { memory ->
            MemoryCard(
                memory = memory,
                onPin = { onPin(memory.id, !memory.pinned) },
                onDelete = { onDelete(memory.id) },
            )
        }

        if (memories.isNotEmpty()) {
            item {
                TextButton(
                    onClick = { showForgetDialog = true },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { Text("Forget all memories") }
            }
        }
    }
}

@Composable
private fun MemoryCard(
    memory: MemoryItem,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${memory.kind.name.lowercase()}${if (memory.pinned) " · pinned" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row {
                    IconButton(onClick = onPin) {
                        Icon(Icons.Filled.PushPin, contentDescription = if (memory.pinned) "Unpin" else "Pin")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete memory")
                    }
                }
            }
            Text(memory.title, style = MaterialTheme.typography.bodyMedium)
            Text(memory.content, style = MaterialTheme.typography.bodySmall)
            Text(
                text = buildString {
                    append("used ${memory.useCount} times")
                    memory.lastUsedAt?.let { append(" · last used ${formatTime(it)}") }
                    append(" · saved ${formatTime(memory.createdAt)}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PendingCard(
    memory: MemoryItem,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Low confidence · ${memory.kind.name.lowercase()}", style = MaterialTheme.typography.labelSmall)
            Text(memory.title, style = MaterialTheme.typography.bodyMedium)
            Text(memory.content, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onAccept) { Text("Accept") }
                TextButton(onClick = onReject) { Text("Reject") }
            }
        }
    }
}
