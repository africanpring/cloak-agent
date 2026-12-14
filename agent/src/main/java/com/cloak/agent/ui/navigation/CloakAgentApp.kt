package com.cloak.agent.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cloak.agent.di.AppContainer
import com.cloak.agent.ui.AgentViewModel
import com.cloak.agent.ui.AgentViewModelFactory
import com.cloak.agent.ui.screens.AgentActivityScreen
import com.cloak.agent.ui.screens.MainScreen
import com.cloak.agent.ui.screens.MemoryScreen
import com.cloak.agent.ui.screens.PermissionsScreen
import com.cloak.agent.ui.screens.SettingsScreen

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    MAIN("main", "Agent", Icons.Filled.SmartToy),
    ACTIVITY("activity", "Activity", Icons.Filled.Checklist),
    PERMISSIONS("permissions", "Access", Icons.Filled.Lock),
    MEMORY("memory", "Memory", Icons.Filled.Memory),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}

@Composable
fun CloakAgentApp(container: AppContainer) {
    val viewModel: AgentViewModel = viewModel(factory = AgentViewModelFactory(container))
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Destination.MAIN.route

    val state by viewModel.agentState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val input by viewModel.input.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val toolLogs by viewModel.toolLogs.collectAsStateWithLifecycle()
    val fileCount by viewModel.fileCount.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val indexProgress by viewModel.indexProgress.collectAsStateWithLifecycle()
    val folderMessage by viewModel.folderMessage.collectAsStateWithLifecycle()
    val phonePaused by viewModel.phonePaused.collectAsStateWithLifecycle()
    val phoneControlActive by viewModel.phoneControlActive.collectAsStateWithLifecycle()
    val blockedApps by viewModel.blockedApps.collectAsStateWithLifecycle()
    val blockedMessage by viewModel.blockedMessage.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val modelMessage by viewModel.modelMessage.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val pendingMemories by viewModel.pendingMemories.collectAsStateWithLifecycle()
    val memoryResults by viewModel.memoryResults.collectAsStateWithLifecycle()
    val memoryMessage by viewModel.memoryMessage.collectAsStateWithLifecycle()
    val autoMemoryEnabled by viewModel.autoMemoryEnabled.collectAsStateWithLifecycle()

    Scaffold(
        bottomBar = {
            NavigationBar {
                Destination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            if (currentRoute != destination.route) {
                                navController.navigate(destination.route) {
                                    popUpTo(Destination.MAIN.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        icon = { Icon(destination.icon, contentDescription = destination.label) },
                        label = { Text(destination.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Destination.MAIN.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(Destination.MAIN.route) {
                MainScreen(
                    state = state,
                    messages = messages,
                    input = input,
                    phoneControlActive = phoneControlActive,
                    conversations = conversations,
                    activeConversationId = activeConversationId,
                    onInputChange = viewModel::onInputChange,
                    onSend = viewModel::submit,
                    onStop = viewModel::stop,
                    onSelectConversation = viewModel::selectConversation,
                    onNewConversation = viewModel::newConversation,
                    onRenameConversation = viewModel::renameConversation,
                    onDeleteConversation = viewModel::deleteConversation,
                )
            }
            composable(Destination.ACTIVITY.route) {
                AgentActivityScreen(
                    state = state,
                    phoneControlActive = phoneControlActive,
                    onApprove = viewModel::approve,
                    onDeny = viewModel::deny,
                    onStop = viewModel::stop,
                )
            }
            composable(Destination.PERMISSIONS.route) {
                PermissionsScreen(
                    statuses = viewModel.permissions.value,
                    accessibilityEnabled = viewModel.permissions.value
                        .firstOrNull { it.permission == com.cloak.agent.tools.ToolPermission.ACCESSIBILITY }
                        ?.granted == true,
                    phonePaused = phonePaused,
                    onPhonePausedChange = viewModel::setPhoneControlPaused,
                    blockedApps = blockedApps,
                    blockedMessage = blockedMessage,
                    onBlockApp = viewModel::blockApp,
                    onUnblockApp = viewModel::unblockApp,
                    folders = folders,
                    indexProgress = indexProgress,
                    folderMessage = folderMessage,
                    onRefresh = viewModel::refreshPermissions,
                    onAddFolder = viewModel::addFolder,
                    onRemoveFolder = viewModel::removeFolder,
                    onReindex = viewModel::reindexFolder,
                    onCancelIndexing = viewModel::cancelIndexing,
                )
            }
            composable(Destination.MEMORY.route) {
                MemoryScreen(
                    memories = memories,
                    pending = pendingMemories,
                    results = memoryResults,
                    message = memoryMessage,
                    onSearch = viewModel::searchMemories,
                    onClearSearch = viewModel::clearMemorySearch,
                    onPin = viewModel::pinMemory,
                    onDelete = viewModel::deleteMemory,
                    onAccept = viewModel::acceptMemory,
                    onReject = viewModel::rejectMemory,
                    onForgetAll = viewModel::forgetAllMemories,
                )
            }
            composable(Destination.SETTINGS.route) {
                SettingsScreen(
                    config = config,
                    models = models,
                    modelMessage = modelMessage,
                    nativeAvailable = viewModel.nativeAvailable,
                    autoMemoryEnabled = autoMemoryEnabled,
                    onAutoMemoryChange = viewModel::setAutoMemoryEnabled,
                    onSaveMaxSteps = viewModel::saveMaxSteps,
                    onImportModel = viewModel::importModel,
                    onActivateModel = viewModel::activateModel,
                    onDeleteModel = viewModel::deleteModel,
                    onSelectEngine = viewModel::setEngine,
                    onSaveGeneration = viewModel::saveGenerationSettings,
                    downloadState = downloadState,
                    onDownloadModel = viewModel::downloadModel,
                    onCancelDownload = viewModel::cancelModelDownload,
                )
            }
        }
    }
}
