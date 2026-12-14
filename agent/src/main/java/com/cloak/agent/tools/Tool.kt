package com.cloak.agent.tools

import android.content.Context
import kotlinx.serialization.json.JsonObject

/**
 * App-level permission a tool needs before it may run. These are not Android
 * permissions: the permission gate maps each one to the real Android check.
 */
enum class ToolPermission(val label: String) {
    FILES_READ("Read folders you granted"),
    FILES_WRITE("Change files in granted folders"),
    ACCESSIBILITY("Observe and control the screen"),
    SCREEN_CAPTURE("Take screenshots"),
    APP_CONTROL("Open apps and links"),
    SHARING("Share files through other apps"),
    MEMORY("Read and write local memory"),
}

/** How dangerous a tool is. HIGH risk always needs explicit user approval. */
enum class RiskLevel { LOW, MEDIUM, HIGH }

/** Stable error codes. The orchestrator retries only retryable codes. */
enum class ToolErrorCode {
    INVALID_ARGUMENTS,
    UNKNOWN_TOOL,
    PERMISSION_DENIED,
    APPROVAL_DENIED,
    NOT_IMPLEMENTED,
    TIMEOUT,
    CANCELLED,
    EXECUTION_FAILED,
    PRECONDITION_FAILED,
    DUPLICATE_ACTION,
    LIMIT_EXCEEDED,
    FILE_NOT_FOUND,
    FILE_EXISTS,
    OUTSIDE_GRANTED_TREE,
    UNSUPPORTED_TYPE,
    TOO_LARGE,
    IO_ERROR,
    SERVICE_DISABLED,
    PHONE_CONTROL_PAUSED,
    APP_BLOCKED,
    TARGET_NOT_FOUND,
    AMBIGUOUS_TARGET,
    APP_NOT_FOUND,
}

data class ToolError(val code: ToolErrorCode, val message: String) {
    val retryable: Boolean
        get() = code == ToolErrorCode.TIMEOUT || code == ToolErrorCode.EXECUTION_FAILED
}

/**
 * Structured tool result. [data] is a JSON text on success, so it can be stored,
 * shown and fed back to a model without guessing.
 */
data class ToolResult(
    val ok: Boolean,
    val data: String? = null,
    val error: ToolError? = null,
) {
    companion object {
        fun success(data: String = "{}"): ToolResult = ToolResult(ok = true, data = data)

        fun failure(code: ToolErrorCode, message: String): ToolResult =
            ToolResult(ok = false, error = ToolError(code, message))
    }
}

/**
 * What a tool may use. Unit tests pass a plain ToolContext; Android tools demand
 * an AndroidToolContext and fail cleanly when they do not get one.
 */
open class ToolContext(
    val now: Long = System.currentTimeMillis(),
    val taskId: Long? = null,
)

class AndroidToolContext(
    val context: Context,
    now: Long = System.currentTimeMillis(),
    val files: com.cloak.agent.files.FileEnvironment? = null,
    val phone: com.cloak.agent.phone.PhoneEnvironment? = null,
    val memory: com.cloak.agent.memory.MemoryRepository? = null,
    taskId: Long? = null,
) : ToolContext(now, taskId)

fun ToolContext.androidContextOrNull(): Context? = (this as? AndroidToolContext)?.context

fun ToolContext.fileEnvironmentOrNull(): com.cloak.agent.files.FileEnvironment? =
    (this as? AndroidToolContext)?.files

fun ToolContext.phoneEnvironmentOrNull(): com.cloak.agent.phone.PhoneEnvironment? =
    (this as? AndroidToolContext)?.phone

fun ToolContext.memoryRepositoryOrNull(): com.cloak.agent.memory.MemoryRepository? =
    (this as? AndroidToolContext)?.memory

/** Answers "may this tool run now?" before every call. */
fun interface PermissionGate {
    fun isGranted(permission: ToolPermission): Boolean

    companion object {
        val ALLOW_ALL: PermissionGate = PermissionGate { true }
        val DENY_ALL: PermissionGate = PermissionGate { false }
    }
}

/**
 * A registered capability. There is no other way for the agent to act on the
 * phone: the model can only name a tool and give arguments.
 */
interface Tool {
    val name: String
    val description: String
    val inputSchema: JsonObject
    val requiredPermissions: Set<ToolPermission> get() = emptySet()
    val risk: RiskLevel get() = RiskLevel.LOW
    val requiresApproval: Boolean get() = risk == RiskLevel.HIGH

    /**
     * Approval can depend on the arguments, for example an overwrite.
     * The orchestrator calls this before it runs the tool.
     */
    fun needsApproval(arguments: JsonObject): Boolean = requiresApproval

    /**
     * Approval that may depend on live state, for example the app on screen.
     * The orchestrator calls this suspend version before every step.
     */
    suspend fun approvalRequired(arguments: JsonObject): Boolean = needsApproval(arguments)

    suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult
}

/** Model-facing description of a tool. Sent to the planner later (phase 4). */
data class ToolDescriptor(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val requiredPermissions: Set<ToolPermission>,
    val risk: RiskLevel,
    val requiresApproval: Boolean,
)

fun Tool.descriptor(): ToolDescriptor = ToolDescriptor(
    name = name,
    description = description,
    inputSchema = inputSchema,
    requiredPermissions = requiredPermissions,
    risk = risk,
    requiresApproval = requiresApproval,
)
