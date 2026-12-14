package com.cloak.agent.tools

import java.util.concurrent.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The only door between the agent and the phone.
 *
 * Every call goes through four checks in this order:
 * 1. the tool name must be registered,
 * 2. arguments must be a JSON object that matches the tool schema,
 * 3. every required permission must be granted,
 * 4. the tool runs and any exception becomes a structured failure.
 *
 * Approval for sensitive tools is not checked here: the orchestrator asks the
 * user before it calls [invoke], so a denial never reaches a tool at all.
 */
class ToolRegistry(
    private val permissionGate: PermissionGate = PermissionGate.DENY_ALL,
) {

    private val tools = LinkedHashMap<String, Tool>()

    @Synchronized
    fun register(tool: Tool): ToolRegistry {
        require(NAME_PATTERN.matches(tool.name)) {
            "Tool name '${tool.name}' must match ${NAME_PATTERN.pattern}"
        }
        require(tool.description.isNotBlank()) { "Tool '${tool.name}' needs a description" }
        require(!tools.containsKey(tool.name)) { "Tool '${tool.name}' is already registered" }
        tools[tool.name] = tool
        return this
    }

    fun registerAll(vararg tools: Tool): ToolRegistry {
        tools.forEach { register(it) }
        return this
    }

    fun get(name: String): Tool? = tools[name]

    fun isRegistered(name: String): Boolean = tools.containsKey(name)

    @Synchronized
    fun all(): List<Tool> = tools.values.toList()

    fun names(): List<String> = all().map { it.name }

    fun descriptors(): List<ToolDescriptor> = all().map { it.descriptor() }

    /** Schema problems for [tool] and [arguments]; empty means valid. */
    fun validateArguments(tool: Tool, arguments: JsonElement): List<String> =
        SchemaValidator.validate(tool.inputSchema, arguments)

    suspend fun invoke(toolName: String, argumentsJson: String, context: ToolContext): ToolResult {
        val text = argumentsJson.trim().ifEmpty { "{}" }
        val element = try {
            json.parseToJsonElement(text)
        } catch (error: Exception) {
            return ToolResult.failure(
                ToolErrorCode.INVALID_ARGUMENTS,
                "Arguments for '$toolName' are not valid JSON: ${error.message}",
            )
        }
        return invoke(toolName, element, context)
    }

    suspend fun invoke(toolName: String, arguments: JsonElement, context: ToolContext): ToolResult {
        val tool = tools[toolName] ?: return ToolResult.failure(
            ToolErrorCode.UNKNOWN_TOOL,
            "Unknown tool '$toolName'. Registered tools: ${names().joinToString(", ")}",
        )

        if (arguments !is JsonObject) {
            return ToolResult.failure(
                ToolErrorCode.INVALID_ARGUMENTS,
                "Arguments for '$toolName' must be a JSON object",
            )
        }

        val problems = validateArguments(tool, arguments)
        if (problems.isNotEmpty()) {
            return ToolResult.failure(
                ToolErrorCode.INVALID_ARGUMENTS,
                "Invalid arguments for '$toolName': ${problems.joinToString("; ")}",
            )
        }

        val denied = tool.requiredPermissions.filterNot { permissionGate.isGranted(it) }
        if (denied.isNotEmpty()) {
            return ToolResult.failure(
                ToolErrorCode.PERMISSION_DENIED,
                "Permission needed for '$toolName': " +
                    denied.joinToString(", ") { "${it.name} (${it.label})" },
            )
        }

        return try {
            tool.execute(context, arguments)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ToolResult.failure(
                ToolErrorCode.EXECUTION_FAILED,
                "Tool '$toolName' failed: ${error::class.simpleName}: ${error.message}",
            )
        }
    }

    private companion object {
        val NAME_PATTERN = Regex("^[a-z][a-z0-9_]*$")
        val json = Json { ignoreUnknownKeys = false }
    }
}
