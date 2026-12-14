package com.cloak.agent.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cloak.agent.data.local.entity.BlockedAppEntity
import com.cloak.agent.data.local.entity.SourceFolderEntity
import com.cloak.agent.di.PermissionStatus
import com.cloak.agent.files.GrantedFolderManager
import com.cloak.agent.files.IndexProgress

@Composable
fun PermissionsScreen(
    statuses: List<PermissionStatus>,
    accessibilityEnabled: Boolean,
    phonePaused: Boolean,
    onPhonePausedChange: (Boolean) -> Unit,
    blockedApps: List<BlockedAppEntity>,
    blockedMessage: String?,
    onBlockApp: (String) -> Unit,
    onUnblockApp: (String) -> Unit,
    folders: List<SourceFolderEntity>,
    indexProgress: IndexProgress,
    folderMessage: String?,
    onRefresh: () -> Unit,
    onAddFolder: (Uri) -> Unit,
    onRemoveFolder: (Long) -> Unit,
    onReindex: (Long, Boolean) -> Unit,
    onCancelIndexing: () -> Unit,
) {
    val context = LocalContext.current
    var packageInput by remember { mutableStateOf("") }
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? -> if (uri != null) onAddFolder(uri) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            ScreenHeader(
                title = "Permissions",
                subtitle = "Only folders you pick are visible to the agent. Every tool checks this first.",
            )
        }

        item {
            ScreenControlCard(
                enabled = accessibilityEnabled,
                onOpenSettings = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                },
            )
        }

        item {
            PauseCard(paused = phonePaused, onChange = onPhonePausedChange)
        }

        item {
            BlockedAppsCard(
                blockedApps = blockedApps,
                message = blockedMessage,
                input = packageInput,
                onInputChange = { packageInput = it },
                onAdd = {
                    onBlockApp(packageInput)
                    packageInput = ""
                },
                onUnblock = onUnblockApp,
            )
        }

        item {
            SectionTitle("File folders")
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { folderPicker.launch(null) },
                    enabled = folders.size < GrantedFolderManager.MAX_FOLDERS,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(text = "Add folder", modifier = Modifier.padding(start = 6.dp))
                }
                OutlinedButton(onClick = onRefresh) { Text("Refresh") }
            }
        }

        item {
            Text(
                text = "${folders.size} of ${GrantedFolderManager.MAX_FOLDERS} folders granted. " +
                    "The agent can read and change files only inside these folders.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        folderMessage?.let { message ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        if (indexProgress.running) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Indexing ${indexProgress.folderName ?: "folder"}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        Text(
                            text = "${indexProgress.indexed} files indexed, ${indexProgress.skipped} unchanged",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        indexProgress.currentPath?.takeIf { it.isNotBlank() }?.let { path ->
                            Text(
                                text = path,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onCancelIndexing) { Text("Stop indexing") }
                    }
                }
            }
        } else if (indexProgress.message != null) {
            item {
                Text(
                    text = indexProgress.message!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }

        items(folders, key = { it.id }) { folder ->
            FolderCard(
                folder = folder,
                onRemove = { onRemoveFolder(folder.id) },
                onReindex = { full -> onReindex(folder.id, full) },
            )
        }

        item {
            SectionTitle("Android access")
        }

        items(statuses, key = { it.permission.name }) { status ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = status.permission.label, style = MaterialTheme.typography.titleSmall)
                        Surface(
                            color = if (status.granted) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(
                                text = if (status.granted) "Allowed" else "Not allowed",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(
                        text = status.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            },
                        )
                    },
                ) { Text("App settings") }
                OutlinedButton(
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                ) { Text("Accessibility") }
            }
        }

        item {
            Text(
                text = "The accessibility service and screenshot consent arrive in phase 3. " +
                    "Until then those tools refuse to run.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun FolderCard(
    folder: SourceFolderEntity,
    onRemove: () -> Unit,
    onReindex: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(text = folder.displayName, style = MaterialTheme.typography.titleSmall)
            Text(
                text = folder.path,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = folder.treeUri,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Granted ${formatTime(folder.grantedAt)} · " +
                    "last indexed ${folder.lastIndexedAt?.let { formatTime(it) } ?: "never"}",
                style = MaterialTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onReindex(false) }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Text("Rescan", modifier = Modifier.padding(start = 4.dp))
                }
                TextButton(onClick = { onReindex(true) }) { Text("Full rescan") }
                TextButton(onClick = onRemove) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Text("Remove", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}
