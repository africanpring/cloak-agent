package com.cloak.agent.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cloak.agent.ai.EngineSelector
import com.cloak.agent.ai.model.ModelCatalog
import com.cloak.agent.ai.model.ModelDownloader
import com.cloak.agent.ai.model.ModelFile
import com.cloak.agent.ai.model.ModelLimits
import com.cloak.agent.data.local.entity.AgentConfigEntity

@Composable
fun SettingsScreen(
    config: AgentConfigEntity?,
    models: List<ModelFile>,
    modelMessage: String?,
    nativeAvailable: Boolean,
    autoMemoryEnabled: Boolean,
    onAutoMemoryChange: (Boolean) -> Unit,
    onSaveMaxSteps: (Int) -> Unit,
    onImportModel: (android.net.Uri) -> Unit,
    onActivateModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onSelectEngine: (String) -> Unit,
    onSaveGeneration: (Double, Double, Int, Int) -> Unit,
    downloadState: ModelDownloader.State,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: () -> Unit,
) {
    var maxStepsText by remember(config?.maxSteps) { mutableStateOf(config?.maxSteps?.toString() ?: "") }
    var temperatureText by remember(config?.temperature) { mutableStateOf(config?.temperature?.toString() ?: "0.2") }
    var topPText by remember(config?.topP) { mutableStateOf(config?.topP?.toString() ?: "0.9") }
    var contextText by remember(config?.contextSize) { mutableStateOf(config?.contextSize?.toString() ?: "4096") }
    var outputText by remember(config?.maxOutputTokens) { mutableStateOf(config?.maxOutputTokens?.toString() ?: "512") }
    var message by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportModel(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        ScreenHeader(
            title = "Settings",
            subtitle = "Model, limits and memory. All settings stay on this phone.",
        )

        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SectionTitle("Model")
                KeyValueRow("Selected engine", EngineSelector.displayName(config?.modelId ?: EngineSelector.FAKE_ID))
                KeyValueRow("Active model", config?.modelDisplayName ?: "none")
                KeyValueRow("Model path", config?.modelPath ?: "none (no model file)")
                KeyValueRow("Native llama.cpp", if (nativeAvailable) "Available" else "Not in this build")

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onSelectEngine(EngineSelector.FAKE_ID) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Fake engine") }
                    OutlinedButton(
                        onClick = { onSelectEngine(EngineSelector.LLAMA_ID) },
                        modifier = Modifier.weight(1f),
                    ) { Text("llama.cpp") }
                }

                Button(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.padding(top = 10.dp),
                ) { Text("Import a .gguf model") }

                Text(
                    text = "The app copies the file you pick into its private storage. You can also " +
                        "download a model below. The size limit is " +
                        "${ModelLimits.formatSize(ModelLimits.MAX_BYTES)}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )

                modelMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                if (models.isEmpty()) {
                    Text(
                        text = "No model files yet. Import a .gguf file, for example a 1-3B " +
                            "instruct model at Q4_K_M.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else {
                    models.forEach { model ->
                        ModelRow(
                            model = model,
                            active = config?.modelPath == model.path,
                            onActivate = { onActivateModel(model.path) },
                            onDelete = { onDeleteModel(model.path) },
                        )
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SectionTitle("Download a model")
                Text(
                    text = "The app downloads one file from Hugging Face. It checks the size and " +
                        "the SHA-256 value before it uses the file. A stopped download continues " +
                        "from the same place next time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )

                ModelCatalog.entries.forEach { entry ->
                    val downloaded = models.any { it.fileName == entry.fileName }
                    val busy = downloadState.running && downloadState.entryId == entry.id
                    Column(modifier = Modifier.padding(top = 12.dp)) {
                        Text(
                            text = entry.displayName + if (downloaded) "  · downloaded" else "",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "${entry.sizeLabel} · Q4_K_M · ${entry.fileName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = entry.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { onDownloadModel(entry.id) },
                                enabled = !downloadState.running,
                            ) { Text(if (downloaded) "Download again" else "Download") }
                            if (busy) {
                                TextButton(onClick = onCancelDownload) { Text("Stop") }
                            }
                        }
                    }
                }

                if (downloadState.entryId != null) {
                    LinearProgressIndicator(
                        progress = { downloadState.percent / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                    Text(
                        text = "${downloadState.percent}% · " +
                            "${ModelLimits.formatSize(downloadState.bytesDone)} of " +
                            "${ModelLimits.formatSize(downloadState.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    downloadState.message?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SectionTitle("Generation")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NumberField("Temperature", temperatureText, Modifier.weight(1f)) { temperatureText = it }
                    NumberField("Top-p", topPText, Modifier.weight(1f)) { topPText = it }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NumberField("Context", contextText, Modifier.weight(1f)) { contextText = it }
                    NumberField("Max output", outputText, Modifier.weight(1f)) { outputText = it }
                }
                Button(
                    onClick = {
                        val temperature = temperatureText.toDoubleOrNull()
                        val topP = topPText.toDoubleOrNull()
                        val context = contextText.toIntOrNull()
                        val output = outputText.toIntOrNull()
                        if (temperature == null || topP == null || context == null || output == null) {
                            message = "Enter numbers: temperature 0-2, top-p 0.1-1, context 512-16384, output 64-4096."
                        } else {
                            onSaveGeneration(temperature, topP, context, output)
                            message = "Saved. The values are clamped to safe ranges."
                        }
                    },
                    modifier = Modifier.padding(top = 10.dp),
                ) { Text("Save generation") }
                message?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    text = "Defaults: temperature 0.2, top-p 0.9, context 4096, max output 512. " +
                        "Smaller context uses less RAM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SectionTitle("Execution limits")
                KeyValueRow("Max retries per step", config?.maxRetries?.toString() ?: "—")
                KeyValueRow("Step timeout", "${config?.stepTimeoutMs ?: 0} ms")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = maxStepsText,
                        onValueChange = { maxStepsText = it.filter { char -> char.isDigit() }.take(2) },
                        label = { Text("Max steps per task") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val steps = maxStepsText.toIntOrNull()
                            if (steps == null || steps !in 1..50) {
                                message = "Enter a number from 1 to 50."
                            } else {
                                onSaveMaxSteps(steps)
                                message = "Saved. New tasks use at most $steps steps."
                            }
                        },
                    ) { Text("Save") }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SectionTitle("Memory")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.padding(end = 12.dp)) {
                        Text("Automatic memory", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "After a successful task, save clear facts and preferences. " +
                                "Low-confidence guesses wait in the Memory screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = autoMemoryEnabled, onCheckedChange = onAutoMemoryChange)
                }
                Text(
                    text = "Memories stay in the app database on this phone. Search is keyword " +
                        "based, not semantic. The app never sends memories anywhere.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                SectionTitle("Safety")
                KeyValueRow(
                    "Approval for sensitive actions",
                    if (config?.requireApprovalForSensitive == true) "Always" else "Off",
                )
                KeyValueRow("Local memory", if (config?.memoryEnabled == true) "On" else "Off")
                Text(
                    text = "Delete, share, messaging and payment actions always ask first. " +
                        "The agent cannot bypass Android permissions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ModelRow(
    model: ModelFile,
    active: Boolean,
    onActivate: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = model.displayName, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = buildString {
                    append(model.fileName)
                    append(" · ")
                    append(ModelLimits.formatSize(model.sizeBytes))
                    model.quantization?.let { append(" · ").append(it) }
                    model.gguf?.version?.let { append(" · GGUF v").append(it) }
                    if (active) append(" · active")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onActivate, enabled = !active) { Text("Use") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    modifier: Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { text ->
            onChange(text.filter { char -> char.isDigit() || char == '.' }.take(8))
        },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier,
    )
}
