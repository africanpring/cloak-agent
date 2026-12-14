package com.cloak.agent.di

import android.content.Context
import com.cloak.agent.agent.AgentOrchestrator
import com.cloak.agent.agent.FakeLocalAiEngine
import com.cloak.agent.agent.LocalAiEngine
import com.cloak.agent.ai.EngineSelector
import com.cloak.agent.ai.llama.LlamaCppEngine
import com.cloak.agent.ai.llama.LlamaNative
import com.cloak.agent.ai.llama.LlamaSettings
import com.cloak.agent.ai.HeuristicTokenCounter
import com.cloak.agent.ai.model.ModelDownloader
import com.cloak.agent.ai.model.ModelStore
import com.cloak.agent.memory.ConversationHistory
import com.cloak.agent.memory.MemoryBlock
import com.cloak.agent.memory.MemoryExtractor
import com.cloak.agent.memory.MemoryRepository
import com.cloak.agent.agent.RoomExecutionRecorder
import com.cloak.agent.agent.UiApprovalGate
import com.cloak.agent.data.local.AgentDatabase
import com.cloak.agent.data.repository.AgentRepository
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.files.DocumentReader
import com.cloak.agent.files.FileAccessGuard
import com.cloak.agent.files.FileEnvironment
import com.cloak.agent.files.FileIndexer
import com.cloak.agent.files.FileSearch
import com.cloak.agent.files.GrantedFolderManager
import com.cloak.agent.files.SafDocuments
import com.cloak.agent.files.TrashStore
import com.cloak.agent.phone.AppManager
import com.cloak.agent.phone.PhoneControlMonitor
import com.cloak.agent.phone.PhoneControlPreferences
import com.cloak.agent.phone.PhoneEnvironment
import com.cloak.agent.phone.ScreenActionGuard
import com.cloak.agent.phone.ScreenshotStore
import com.cloak.agent.phone.ShareService
import com.cloak.agent.tools.AndroidToolContext
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolRegistry
import com.cloak.agent.tools.app.ListInstalledAppsTool
import com.cloak.agent.tools.app.OpenAppTool
import com.cloak.agent.tools.app.OpenUrlTool
import com.cloak.agent.tools.app.ShareFileTool
import com.cloak.agent.tools.device.BatteryStatusTool
import com.cloak.agent.tools.device.DeviceInformationTool
import com.cloak.agent.tools.device.NetworkStatusTool
import com.cloak.agent.tools.device.StorageStatusTool
import com.cloak.agent.tools.file.CopyFileTool
import com.cloak.agent.tools.file.CreateFileTool
import com.cloak.agent.tools.file.DeleteFileTool
import com.cloak.agent.tools.file.GetFileMetadataTool
import com.cloak.agent.tools.file.MoveFileTool
import com.cloak.agent.tools.file.ReadFileTool
import com.cloak.agent.tools.file.RenameFileTool
import com.cloak.agent.tools.file.SearchFilesTool
import com.cloak.agent.tools.memory.GetTaskHistoryTool
import com.cloak.agent.tools.memory.SaveMemoryTool
import com.cloak.agent.tools.memory.SearchMemoryTool
import com.cloak.agent.tools.screen.CaptureScreenTool
import com.cloak.agent.tools.screen.ClickElementTool
import com.cloak.agent.tools.screen.InspectScreenTool
import com.cloak.agent.tools.screen.PerformGestureTool
import com.cloak.agent.tools.screen.ScrollScreenTool
import com.cloak.agent.tools.screen.TypeTextTool
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency injection. One container per process, no framework, and all
 * wiring lives in one readable file.
 */
class AppContainer(private val context: Context) {

    val database: AgentDatabase by lazy { AgentDatabase.build(context) }

    val permissionGate: AndroidPermissionGate by lazy { AndroidPermissionGate(context) }

    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    val docs: SafDocuments by lazy { SafDocuments(context) }

    val folders: GrantedFolderManager by lazy {
        GrantedFolderManager(
            context = context,
            folderDao = database.sourceFolderDao(),
            fileDao = database.fileIndexDao(),
            docs = docs,
        )
    }

    val fileIndexer: FileIndexer by lazy {
        FileIndexer(
            docs = docs,
            folderDao = database.sourceFolderDao(),
            fileDao = database.fileIndexDao(),
        )
    }

    val fileSearch: FileSearch by lazy { FileSearch(database.fileIndexDao()) }

    val documentReader: DocumentReader by lazy { DocumentReader(docs) }

    val trashStore: TrashStore by lazy { TrashStore(File(context.filesDir, "trash"), docs) }

    val phoneMonitor: PhoneControlMonitor by lazy { PhoneControlMonitor() }

    val screenActionGuard: ScreenActionGuard by lazy { ScreenActionGuard() }

    val phonePreferences: PhoneControlPreferences by lazy {
        PhoneControlPreferences(database.preferenceDao())
    }

    val appManager: AppManager by lazy { AppManager(context) }

    val shareService: ShareService by lazy { ShareService(context, docs) }

    val screenshotStore: ScreenshotStore by lazy { ScreenshotStore(context.cacheDir) }

    val phoneEnvironment: PhoneEnvironment by lazy {
        PhoneEnvironment(
            context = context.applicationContext,
            ownPackage = context.packageName,
            monitor = phoneMonitor,
            guard = screenActionGuard,
            preferences = phonePreferences,
            blockedApps = database.blockedAppDao(),
            apps = appManager,
            sharing = shareService,
            screenshots = screenshotStore,
        )
    }

    val fileEnvironment: FileEnvironment by lazy {
        FileEnvironment(
            docs = docs,
            folders = folders,
            guard = FileAccessGuard(folders),
            indexer = fileIndexer,
            search = fileSearch,
            reader = documentReader,
            trash = trashStore,
            indexDao = database.fileIndexDao(),
        )
    }

    val registry: ToolRegistry by lazy { buildToolRegistry(permissionGate) }

    val modelStore: ModelStore by lazy {
        ModelStore(context.applicationContext, database.agentConfigDao())
    }

    val modelDownloader: ModelDownloader by lazy {
        ModelDownloader(context.applicationContext)
    }

    val fakeEngine: FakeLocalAiEngine by lazy { FakeLocalAiEngine() }

    val llamaEngine: LlamaCppEngine by lazy {
        LlamaCppEngine(
            settingsProvider = {
                val config = repository.config()
                LlamaSettings(
                    modelPath = config?.modelPath,
                    contextSize = config?.contextSize ?: 4096,
                    maxOutputTokens = config?.maxOutputTokens ?: 512,
                    temperature = config?.temperature ?: 0.2,
                    topP = config?.topP ?: 0.9,
                )
            },
        )
    }

    /** Default engine before a task picks one from the config. */
    val engine: LocalAiEngine get() = fakeEngine

    val approvalGate: UiApprovalGate by lazy { UiApprovalGate() }

    val recorder: RoomExecutionRecorder by lazy { RoomExecutionRecorder(database) }

    val repository: AgentRepository by lazy { AgentRepository(database) }

    val memoryRepository: MemoryRepository by lazy {
        MemoryRepository(
            dao = database.memoryDao(),
            taskDao = database.taskDao(),
            stepDao = database.taskStepDao(),
            logDao = database.toolLogDao(),
            preferences = database.preferenceDao(),
            logger = { line -> android.util.Log.i("CloakMemory", line) },
        )
    }

    private val memoryExtractor: MemoryExtractor by lazy { MemoryExtractor() }

    val limits: ExecutionLimits = ExecutionLimits()

    val orchestrator: AgentOrchestrator by lazy {
        AgentOrchestrator(
            engine = engine,
            registry = registry,
            recorder = recorder,
            approvalGate = approvalGate,
            limits = limits,
            engineProvider = {
                val config = repository.config()
                val path = config?.modelPath
                val exists = path != null && File(path).isFile
                val choice = EngineSelector.choose(config?.modelId, path, exists, LlamaNative.isAvailable)
                if (choice.engineId == EngineSelector.LLAMA_ID) llamaEngine else fakeEngine
            },
            memoryProvider = { request ->
                memoryRepository.promptBlock(
                    request = request,
                    tokenBudget = MemoryBlock.DEFAULT_TOKEN_BUDGET,
                    counter = HeuristicTokenCounter,
                )
            },
            historyProvider = { conversationId ->
                if (conversationId == null) {
                    emptyList()
                } else {
                    ConversationHistory.build(repository.messagesFor(conversationId), maxTurns = 12)
                }
            },
            taskMemoryHook = { request, answer, taskId ->
                if (memoryRepository.autoMemoryEnabled()) {
                    val candidates = memoryExtractor.extract(request.instruction, answer)
                    memoryRepository.rememberExtraction(candidates, taskId, request.conversationId)
                }
            },
            engineSettings = {
                val config = repository.config()
                buildString {
                    append("{")
                    append("\"temperature\":").append(config?.temperature ?: 0.2).append(',')
                    append("\"topP\":").append(config?.topP ?: 0.9).append(',')
                    append("\"contextSize\":").append(config?.contextSize ?: 4096).append(',')
                    append("\"maxOutputTokens\":").append(config?.maxOutputTokens ?: 512)
                    append("}")
                }
            },
            taskCleanup = {
                // Screenshots are only useful during the task that took them.
                runCatching { screenshotStore.clear() }
            },
            toolContextFactory = { taskId ->
                AndroidToolContext(
                    context = context.applicationContext,
                    files = fileEnvironment,
                    phone = phoneEnvironment,
                    memory = memoryRepository,
                    taskId = taskId,
                )
            },
        )
    }

    companion object {

        /** All 25 tools named in the master spec, in spec order. */
        fun allTools(): List<Tool> = listOf(
            // FILE (phase 2)
            SearchFilesTool(),
            ReadFileTool(),
            CreateFileTool(),
            RenameFileTool(),
            MoveFileTool(),
            CopyFileTool(),
            DeleteFileTool(),
            GetFileMetadataTool(),
            // SCREEN (phase 3)
            InspectScreenTool(),
            ClickElementTool(),
            TypeTextTool(),
            ScrollScreenTool(),
            PerformGestureTool(),
            CaptureScreenTool(),
            // APP (phase 3)
            ListInstalledAppsTool(),
            OpenAppTool(),
            OpenUrlTool(),
            ShareFileTool(),
            // DEVICE (phase 1, implemented)
            BatteryStatusTool(),
            StorageStatusTool(),
            DeviceInformationTool(),
            NetworkStatusTool(),
            // MEMORY (phase 5)
            SaveMemoryTool(),
            SearchMemoryTool(),
            GetTaskHistoryTool(),
        )

        fun buildToolRegistry(permissionGate: com.cloak.agent.tools.PermissionGate): ToolRegistry =
            ToolRegistry(permissionGate).apply { allTools().forEach { register(it) } }
    }
}
