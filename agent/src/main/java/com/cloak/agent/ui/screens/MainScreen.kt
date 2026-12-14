package com.cloak.agent.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cloak.agent.data.local.entity.ConversationEntity
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.domain.model.AgentState
import com.cloak.agent.domain.model.MessageRole
import com.cloak.agent.domain.model.TaskStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: AgentState,
    messages: List<MessageEntity>,
    input: String,
    phoneControlActive: Boolean,
    conversations: List<ConversationEntity>,
    activeConversationId: Long?,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onSelectConversation: (Long) -> Unit,
    onNewConversation: () -> Unit,
    onRenameConversation: (Long, String) -> Unit,
    onDeleteConversation: (Long) -> Unit,
) {
    var showConversations by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState()

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename conversation") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Title") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renameTarget?.let { onRenameConversation(it.id, renameText) }
                        renameTarget = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    if (showConversations) {
        ModalBottomSheet(
            onDismissRequest = { showConversations = false },
            sheetState = sheetState,
        ) {
            ConversationList(
                conversations = conversations,
                activeId = activeConversationId,
                onNew = {
                    onNewConversation()
                    showConversations = false
                },
                onSelect = { id ->
                    onSelectConversation(id)
                    showConversations = false
                },
                onRename = { conversation ->
                    renameTarget = conversation
                    renameText = conversation.title
                },
                onDelete = onDeleteConversation,
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        ScreenHeader(
            title = "Cloak Agent",
            subtitle = "An on-device agent. It plans, runs tools and checks each result.",
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = conversations.firstOrNull { it.id == activeConversationId }?.title
                    ?: "Conversation",
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { showConversations = true }) {
                Text("Conversations (${conversations.size})")
            }
        }

        if (phoneControlActive) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "The agent is controlling the phone",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        text = "Ask for something, for example: \"check my battery and storage\". " +
                            "Phase 1 answers with read-only device tools.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(messages, key = { it.id }) { message ->
                MessageBubble(message)
            }
        }

        if (state.status != TaskStatus.IDLE) {
            ExecutionStatusCard(state = state, onStop = onStop)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Give the agent an instruction") },
                maxLines = 4,
            )
            FilledIconButton(
                onClick = onSend,
                enabled = input.isNotBlank() && !state.status.isActive,
            ) {
                Icon(Icons.Filled.Send, contentDescription = "Send instruction")
            }
        }
    }
}

@Composable
private fun ConversationList(
    conversations: List<ConversationEntity>,
    activeId: Long?,
    onNew: () -> Unit,
    onSelect: (Long) -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onDelete: (Long) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        item {
            Button(onClick = onNew, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text("New conversation")
            }
        }
        items(conversations, key = { it.id }) { conversation ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (conversation.id == activeId) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(conversation.title, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = buildString {
                            conversation.engineName?.let { append("$it · ") }
                            append("updated ${formatTime(conversation.updatedAt)}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onSelect(conversation.id) }) { Text("Open") }
                        TextButton(onClick = { onRename(conversation) }) { Text("Rename") }
                        TextButton(onClick = { onDelete(conversation.id) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: MessageEntity) {
    val isUser = message.role == MessageRole.USER
    val alignment: Alignment.Horizontal = if (isUser) Alignment.End else Alignment.Start
    val container = when (message.role) {
        MessageRole.USER -> MaterialTheme.colorScheme.primaryContainer
        MessageRole.TOOL -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Surface(color = container, shape = MaterialTheme.shapes.medium) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    text = when (message.role) {
                        MessageRole.USER -> "You"
                        MessageRole.ASSISTANT -> "Agent"
                        MessageRole.TOOL -> "Tool: ${message.toolName ?: "unknown"}"
                        MessageRole.SYSTEM -> "System"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(text = message.content, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = formatTime(message.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ExecutionStatusCard(state: AgentState, onStop: () -> Unit) {
    val step = state.activeStep
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "Execution", style = MaterialTheme.typography.titleSmall)
                StatusPill(state.status)
            }

            if (state.status.isActive) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            }

            if (step != null) {
                Text(
                    text = "Step ${step.index + 1} of ${state.steps.size} · tool: ${step.toolName}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    text = step.description,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (state.streamingText.isNotBlank()) {
                Text(
                    text = state.streamingText.takeLast(600),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            state.planNotes?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            state.error?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            if (state.status.isActive) {
                Button(onClick = onStop, modifier = Modifier.padding(top = 10.dp)) {
                    Icon(Icons.Filled.Stop, contentDescription = null)
                    Text(text = "Stop task", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}
