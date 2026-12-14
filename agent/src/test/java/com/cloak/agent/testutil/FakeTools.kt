package com.cloak.agent.testutil

import com.cloak.agent.agent.ExecutionRecorder
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.MessageRole
import com.cloak.agent.domain.model.StepRecord
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.domain.model.ToolLogEntry
import com.cloak.agent.tools.RiskLevel
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolPermission
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.objectSchema
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Returns the text it was given, and records that it ran. */
class EchoTool(
    override val name: String = "echo",
    override val requiredPermissions: Set<ToolPermission> = emptySet(),
    override val risk: RiskLevel = RiskLevel.LOW,
    private val calls: MutableList<String>? = null,
) : Tool {

    override val description: String = "Return the given text."

    override val inputSchema: JsonObject = objectSchema {
        string("text", "Text to return.", minLength = 1)
        integer("repeat", "How often to repeat the text.", required = false, minimum = 1, maximum = 5)
    }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val text = arguments["text"]?.jsonPrimitive?.content ?: ""
        calls?.add(text)
        val repeat = arguments["repeat"]?.jsonPrimitive?.content?.toIntOrNull() ?: 1
        return ToolResult.success(
            buildJsonObject { put("echo", text.repeat(repeat)) }.toString(),
        )
    }
}

/** Fails with a retryable error [failuresBeforeSuccess] times, then succeeds. */
class FlakyTool(
    private val failuresBeforeSuccess: Int,
    private val retryable: Boolean = true,
) : Tool {

    override val name: String = "flaky"
    override val description: String = "Fails on purpose a fixed number of times."
    override val inputSchema: JsonObject = objectSchema {
        string("tag", "A label for this attempt.", required = false)
    }

    var attempts: Int = 0
        private set

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        attempts++
        if (attempts <= failuresBeforeSuccess) {
            val code = if (retryable) ToolErrorCode.EXECUTION_FAILED else ToolErrorCode.INVALID_ARGUMENTS
            return ToolResult.failure(code, "Planned failure number $attempts")
        }
        return ToolResult.success("""{"attempts":$attempts}""")
    }
}

/** Never returns. Used to test cancellation. */
class BlockingTool : Tool {
    override val name: String = "block"
    override val description: String = "Waits until the task is cancelled."
    override val inputSchema: JsonObject = objectSchema { }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        awaitCancellation()
    }
}

/** Sleeps longer than the step timeout. Used to test timeouts. */
class SlowTool(private val delayMs: Long) : Tool {
    override val name: String = "slow"
    override val description: String = "Takes too long on purpose."
    override val inputSchema: JsonObject = objectSchema { }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        kotlinx.coroutines.delay(delayMs)
        return ToolResult.success("""{"slept":$delayMs}""")
    }
}

/** High risk tool: the orchestrator must ask the user first. */
class SensitiveTool(private val calls: MutableList<String>? = null) : Tool {
    override val name: String = "sensitive"
    override val description: String = "A high risk action."
    override val inputSchema: JsonObject = objectSchema { }
    override val risk: RiskLevel = RiskLevel.HIGH
    override val requiresApproval: Boolean = true

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        calls?.add(name)
        return ToolResult.success("""{"ran":true}""")
    }
}

/** Test recorder: keeps every write in memory. */
class InMemoryRecorder : ExecutionRecorder {

    var nextTaskId: Long = 1L
    var taskStatus: TaskStatus? = null
    var finalStatus: TaskStatus? = null
    var finalAnswer: String? = null
    var finalError: String? = null
    var startedTasks: Int = 0

    val steps: MutableList<StepRecord> = mutableListOf()
    val logs: MutableList<ToolLogEntry> = mutableListOf()
    val messages: MutableList<Pair<MessageRole, String>> = mutableListOf()

    override suspend fun startTask(
        request: TaskRequest,
        limits: ExecutionLimits,
        now: Long,
    ): Long {
        startedTasks++
        return nextTaskId++
    }

    override suspend fun updateTaskStatus(
        taskId: Long,
        status: TaskStatus,
        stepIndex: Int,
        error: String?,
        now: Long,
    ) {
        taskStatus = status
    }

    override suspend fun recordStep(record: StepRecord) {
        steps.removeAll { it.taskId == record.taskId && it.stepIndex == record.stepIndex }
        steps.add(record)
    }

    override suspend fun logToolCall(entry: ToolLogEntry) {
        logs.add(entry)
    }

    override suspend fun appendMessage(
        conversationId: Long?,
        taskId: Long?,
        role: MessageRole,
        content: String,
        toolName: String?,
        now: Long,
    ) {
        messages.add(role to content)
    }

    override suspend fun finishTask(
        taskId: Long,
        status: TaskStatus,
        answer: String?,
        error: String?,
        now: Long,
    ) {
        finalStatus = status
        finalAnswer = answer
        finalError = error
        if (answer != null) messages.add(MessageRole.ASSISTANT to answer)
    }
}
