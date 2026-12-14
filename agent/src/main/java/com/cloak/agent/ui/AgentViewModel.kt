package com.cloak.agent.ui

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cloak.agent.ai.EngineSelector
import com.cloak.agent.ai.llama.LlamaNative
import com.cloak.agent.ai.model.ImportResult
import com.cloak.agent.ai.model.ModelCatalog
import com.cloak.agent.ai.model.ModelDownloader
import com.cloak.agent.ai.model.ModelFile
import com.cloak.agent.data.local.entity.AgentConfigEntity
import com.cloak.agent.data.local.entity.BlockedAppEntity
import com.cloak.agent.domain.model.MemoryItem
import com.cloak.agent.data.local.entity.ConversationEntity
import com.cloak.agent.data.local.entity.SourceFolderEntity
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.data.local.entity.TaskEntity
import com.cloak.agent.data.local.entity.ToolExecutionLogEntity
import com.cloak.agent.di.AppContainer
import com.cloak.agent.di.PermissionStatus
import com.cloak.agent.domain.model.AgentState
import com.cloak.agent.domain.model.MessageRole
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.files.GrantedFolderManager
import com.cloak.agent.files.IndexMode
import com.cloak.agent.files.IndexProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One place for the UI state. All agent work still runs in the orchestrator. */
class AgentViewModel(private val container: AppContainer) : ViewModel() {

    private val repository = container.repository
    private val conversationId = MutableStateFlow<Long?>(null)

    val activeConversationId: StateFlow<Long?> = conversationId.asStateFlow()

    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()

    val agentState: StateFlow<AgentState> = container.orchestrator.state

    val messages: StateFlow<List<MessageEntity>> = conversationId
        .filterNotNull()
        .flatMapLatest { repository.observeMessages(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tasks: StateFlow<List<TaskEntity>> = repository.observeRecentTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val conversations: StateFlow<List<ConversationEntity>> = repository.observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val toolLogs: StateFlow<List<ToolExecutionLogEntity>> = repository.observeToolLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val fileCount: StateFlow<Int> = repository.observeFileCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val config: StateFlow<AgentConfigEntity?> = repository.observeConfig()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val permissions = mutableStateOf(container.permissionGate.statuses())

    val phoneControlActive: StateFlow<Boolean> = container.phoneMonitor.active

    val phoneControlAction: StateFlow<String?> = container.phoneMonitor.lastAction

    val phonePaused: StateFlow<Boolean> = container.phonePreferences.paused

    val blockedApps: StateFlow<List<BlockedAppEntity>> = repository.observeBlockedApps()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _blockedMessage = MutableStateFlow<String?>(null)
    val blockedMessage: StateFlow<String?> = _blockedMessage.asStateFlow()

    val nativeAvailable: Boolean = LlamaNative.isAvailable

    private val _models = MutableStateFlow<List<ModelFile>>(emptyList())
    val models: StateFlow<List<ModelFile>> = _models.asStateFlow()

    private val _modelMessage = MutableStateFlow<String?>(null)
    val modelMessage: StateFlow<String?> = _modelMessage.asStateFlow()

    val downloadState: StateFlow<ModelDownloader.State> = container.modelDownloader.state

    val memories: StateFlow<List<MemoryItem>> = container.memoryRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingMemories: StateFlow<List<MemoryItem>> = container.memoryRepository.observePending()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _memoryResults = MutableStateFlow<List<MemoryItem>?>(null)
    val memoryResults: StateFlow<List<MemoryItem>?> = _memoryResults.asStateFlow()

    private val _memoryMessage = MutableStateFlow<String?>(null)
    val memoryMessage: StateFlow<String?> = _memoryMessage.asStateFlow()

    private val _autoMemoryEnabled = MutableStateFlow(true)
    val autoMemoryEnabled: StateFlow<Boolean> = _autoMemoryEnabled.asStateFlow()

    val folders: StateFlow<List<SourceFolderEntity>> = container.folders.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val indexProgress: StateFlow<IndexProgress> = container.fileIndexer.progress

    private val _folderMessage = MutableStateFlow<String?>(null)
    val folderMessage: StateFlow<String?> = _folderMessage.asStateFlow()

    init {
        viewModelScope.launch {
            val id = repository.ensureConversation("First conversation")
            conversationId.value = id
            repository.ensureConfig(
                engineId = EngineSelector.FAKE_ID,
                engineDisplayName = EngineSelector.displayName(EngineSelector.FAKE_ID),
                limits = container.limits,
            )
            _models.value = container.modelStore.list()
            _autoMemoryEnabled.value = container.memoryRepository.autoMemoryEnabled()
        }
    }

    // --- conversations (phase 5) ---

    fun selectConversation(id: Long) {
        if (agentState.value.status.isActive) return
        conversationId.value = id
        _input.value = ""
    }

    fun newConversation() {
        if (agentState.value.status.isActive) return
        viewModelScope.launch {
            val id = repository.createConversation("New conversation")
            conversationId.value = id
            _input.value = ""
        }
    }

    fun renameConversation(id: Long, title: String) {
        val clean = title.trim()
        if (clean.isBlank()) return
        viewModelScope.launch { repository.renameConversation(id, clean) }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            repository.deleteConversation(id)
            if (conversationId.value == id) {
                conversationId.value = repository.ensureConversation("First conversation")
            }
        }
    }

    // --- memory (phase 5) ---

    fun searchMemories(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            _memoryResults.value = null
            return
        }
        viewModelScope.launch {
            _memoryResults.value = container.memoryRepository.search(clean, limit = 30)
                .map { it.memory }
        }
    }

    fun clearMemorySearch() {
        _memoryResults.value = null
    }

    fun pinMemory(id: Long, pinned: Boolean) {
        viewModelScope.launch {
            container.memoryRepository.setPinned(id, pinned)
            _memoryMessage.value = if (pinned) "Pinned." else "Unpinned."
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            container.memoryRepository.delete(id)
            _memoryMessage.value = "Memory deleted."
        }
    }

    fun acceptMemory(id: Long) {
        viewModelScope.launch {
            container.memoryRepository.accept(id)
            _memoryMessage.value = "Suggestion saved."
        }
    }

    fun rejectMemory(id: Long) {
        viewModelScope.launch {
            container.memoryRepository.reject(id)
            _memoryMessage.value = "Suggestion rejected."
        }
    }

    fun forgetAllMemories() {
        viewModelScope.launch {
            container.memoryRepository.forgetAll()
            _memoryResults.value = null
            _memoryMessage.value = "All memories were deleted."
        }
    }

    fun setAutoMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.memoryRepository.setAutoMemoryEnabled(enabled)
            _autoMemoryEnabled.value = enabled
            _memoryMessage.value = if (enabled) {
                "Automatic memory is on."
            } else {
                "Automatic memory is off. New tasks save no memories."
            }
        }
    }

    fun clearMemoryMessage() {
        _memoryMessage.value = null
    }

    fun refreshModels() {
        viewModelScope.launch { _models.value = container.modelStore.list() }
    }

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            _modelMessage.value = "Importing the model file…"
            when (val result = container.modelStore.import(uri)) {
                is ImportResult.Imported -> {
                    _models.value = container.modelStore.list()
                    _modelMessage.value = buildString {
                        append("Imported \"${result.model.displayName}\" (")
                        append(com.cloak.agent.ai.model.ModelLimits.formatSize(result.model.sizeBytes))
                        append("). Choose \"Use\" to make it active.")
                        result.warning?.let { append(" ").append(it) }
                    }
                }

                is ImportResult.Refused -> _modelMessage.value = result.reason
                is ImportResult.Failed -> _modelMessage.value = result.reason
            }
        }
    }

    /** Downloads a model from the catalog, then makes it the active model. */
    fun downloadModel(entryId: String) {
        val entry = ModelCatalog.byId(entryId) ?: return
        if (downloadState.value.running) return
        viewModelScope.launch {
            val result = container.modelDownloader.download(entry)
            _modelMessage.value = result.message
            if (result.status == ModelDownloader.Status.DONE) {
                val downloaded = container.modelStore.list()
                    .firstOrNull { it.fileName == entry.fileName }
                if (downloaded != null) {
                    container.modelStore.setActive(downloaded)
                    if (nativeAvailable) container.modelStore.setEngine(EngineSelector.LLAMA_ID)
                }
                _models.value = container.modelStore.list()
            }
        }
    }

    fun cancelModelDownload() {
        container.modelDownloader.cancel()
    }

    fun activateModel(path: String) {
        viewModelScope.launch {
            val model = container.modelStore.list().firstOrNull { it.path == path } ?: return@launch
            container.modelStore.setActive(model)
            _modelMessage.value = "\"${model.displayName}\" is now the active model."
        }
    }

    fun deleteModel(path: String) {
        viewModelScope.launch {
            val deleted = container.modelStore.delete(path)
            _models.value = container.modelStore.list()
            _modelMessage.value = if (deleted) {
                "Model file deleted."
            } else {
                "The model file could not be deleted."
            }
        }
    }

    fun setEngine(engineId: String) {
        viewModelScope.launch {
            container.modelStore.setEngine(engineId)
            _modelMessage.value = if (engineId == EngineSelector.LLAMA_ID) {
                if (nativeAvailable) {
                    "llama.cpp is selected. Tasks use the active model."
                } else {
                    "llama.cpp is selected, but this build has no native library. Tasks stay on the fake engine."
                }
            } else {
                "The fake engine is selected. No model is needed."
            }
        }
    }

    fun saveGenerationSettings(
        temperature: Double,
        topP: Double,
        contextSize: Int,
        maxOutputTokens: Int,
    ) {
        viewModelScope.launch {
            val saved = repository.saveGenerationSettings(temperature, topP, contextSize, maxOutputTokens)
            _modelMessage.value = if (saved == null) {
                "Settings not saved: the config row is missing."
            } else {
                "Saved. Temperature ${saved.temperature}, top-p ${saved.topP}, " +
                    "context ${saved.contextSize}, max output ${saved.maxOutputTokens}."
            }
        }
    }

    fun clearModelMessage() {
        _modelMessage.value = null
    }

    fun onInputChange(text: String) {
        _input.value = text
    }

    fun submit() {
        val text = _input.value.trim()
        if (text.isEmpty()) return
        if (agentState.value.status.isActive) return
        _input.value = ""
        viewModelScope.launch {
            val id = conversationId.value ?: repository.ensureConversation("First conversation").also {
                conversationId.value = it
            }
            repository.addMessage(id, MessageRole.USER, text)
            container.orchestrator.start(
                viewModelScope,
                TaskRequest(instruction = text, conversationId = id),
            )
        }
    }

    fun stop() {
        container.orchestrator.cancel()
    }

    fun setPhoneControlPaused(paused: Boolean) {
        viewModelScope.launch {
            container.phonePreferences.setPaused(paused)
            if (paused) container.phoneMonitor.end()
        }
    }

    fun blockApp(packageName: String) {
        val clean = packageName.trim()
        viewModelScope.launch {
            val label = container.appManager.labelOf(clean)
            val added = repository.blockApp(clean, label)
            _blockedMessage.value = if (added) {
                "Blocked \"${label ?: clean}\"."
            } else {
                "\"$clean\" is not a valid package id, for example com.example.notes."
            }
        }
    }

    fun unblockApp(packageName: String) {
        viewModelScope.launch {
            repository.unblockApp(packageName)
            _blockedMessage.value = "Removed $packageName from the block list."
        }
    }

    fun clearBlockedMessage() {
        _blockedMessage.value = null
    }

    fun approve() {
        container.approvalGate.respond(true)
    }

    fun deny() {
        container.approvalGate.respond(false)
    }

    fun refreshPermissions() {
        permissions.value = container.permissionGate.statuses()
    }

    fun addFolder(treeUri: Uri) {
        viewModelScope.launch {
            when (val result = container.folders.add(treeUri)) {
                is GrantedFolderManager.AddResult.Added -> {
                    _folderMessage.value = "Added \"${result.folder.displayName}\". Indexing started."
                    container.fileIndexer.start(viewModelScope, result.folder.id, IndexMode.INCREMENTAL)
                }

                is GrantedFolderManager.AddResult.AlreadyAdded ->
                    _folderMessage.value = "\"${result.folder.displayName}\" is already granted."

                GrantedFolderManager.AddResult.LimitReached ->
                    _folderMessage.value = "You can grant at most ${GrantedFolderManager.MAX_FOLDERS} folders."

                is GrantedFolderManager.AddResult.Invalid ->
                    _folderMessage.value = result.reason
            }
            refreshPermissions()
        }
    }

    fun removeFolder(folderId: Long) {
        viewModelScope.launch {
            container.folders.remove(folderId)
            _folderMessage.value = "Folder removed and its index entries deleted."
            refreshPermissions()
        }
    }

    fun reindexFolder(folderId: Long, full: Boolean) {
        container.fileIndexer.start(
            viewModelScope,
            folderId,
            if (full) IndexMode.FULL else IndexMode.INCREMENTAL,
        )
    }

    fun cancelIndexing() {
        container.fileIndexer.cancel()
    }

    fun clearFolderMessage() {
        _folderMessage.value = null
    }

    fun saveMaxSteps(steps: Int) {
        viewModelScope.launch {
            val saved = repository.saveMaxSteps(steps)
            container.orchestrator.updateLimits(
                container.orchestrator.currentLimits.copy(maxSteps = saved),
            )
        }
    }
}

class AgentViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = AgentViewModel(container) as T
}

/** Small helper for the screens. */
fun PermissionStatus.shortLabel(): String = permission.name.lowercase().replace('_', ' ')
