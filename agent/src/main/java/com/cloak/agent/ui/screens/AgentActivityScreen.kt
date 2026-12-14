package com.cloak.agent.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cloak.agent.domain.model.AgentState
import com.cloak.agent.domain.model.StepState
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskStatus

@Composable
fun AgentActivityScreen(
    state: AgentState,
    phoneControlActive: Boolean,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onStop: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
    ) {
        item {
            ScreenHeader(
                title = "Agent activity",
                subtitle = "The current task, each step and its result.",
            )
        }

        if (phoneControlActive) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    Text(
                        text = "The agent is controlling the phone",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = "Task", style = MaterialTheme.typography.titleSmall)
                        StatusPill(state.status)
                    }
                    Text(
                        text = state.instruction.ifBlank { "No task yet." },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (state.status.isActive) {
                        Button(onClick = onStop, modifier = Modifier.padding(top = 10.dp)) {
                            Text("Stop task")
                        }
                    }
                    state.finalAnswer?.let { answer ->
                        Text(
                            text = answer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }

        val approval = state.pendingApproval
        if (approval != null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(text = "Approval needed", style = MaterialTheme.typography.titleSmall)
                        Text(text = approval.description, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Tool: ${approval.toolName}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = approval.argumentsJson,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(onClick = onApprove) { Text("Approve") }
                            OutlinedButton(onClick = onDeny) { Text("Deny") }
                        }
                    }
                }
            }
        }

        if (state.steps.isEmpty()) {
            item {
                Text(
                    text = "No steps yet. Send an instruction on the Agent screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        items(state.steps, key = { it.index }) { step ->
            StepRow(step)
        }
    }
}

@Composable
private fun StepRow(step: StepState) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "${step.index + 1}. ${step.description}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "tool: ${step.toolName} · ${step.status.label()} · attempt ${step.attempts}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "arguments: ${step.argumentsJson.take(300)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            step.output?.let { output ->
                Text(
                    text = output,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            step.error?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun StepStatus.label(): String = when (this) {
    StepStatus.PENDING -> "pending"
    StepStatus.RUNNING -> "running"
    StepStatus.WAITING_APPROVAL -> "waiting for approval"
    StepStatus.SUCCEEDED -> "succeeded"
    StepStatus.FAILED -> "failed"
    StepStatus.SKIPPED -> "skipped"
    StepStatus.CANCELLED -> "cancelled"
}
