package com.cloak.agent.ai

import com.cloak.agent.tools.SchemaValidator
import com.cloak.agent.tools.Tool
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** One tool as the model sees it: name, description and the real JSON schema. */
data class ToolSpec(
    val name: String,
    val description: String,
    val schema: JsonObject,
) {
    /** Compact one-line schema, used in the prompt. */
    val schemaText: String get() = schema.toString()
}

sealed interface ToolValidation {
    data object Ok : ToolValidation
    data class UnknownTool(val name: String) : ToolValidation
    data class BadArguments(val errors: List<String>) : ToolValidation
}

/**
 * The single source of tool truth for the model. The catalog is built from the
 * live registry, so the prompt can never name a tool the app does not have.
 */
class ToolCatalog(tools: List<Tool>) {

    val specs: List<ToolSpec> = tools.map { ToolSpec(it.name, it.description, it.inputSchema) }

    private val byName: Map<String, ToolSpec> = specs.associateBy { it.name }

    fun names(): List<String> = specs.map { it.name }

    fun spec(name: String): ToolSpec? = byName[name]

    /** Prompt block. Generated from the real schemas, never hand written. */
    fun block(): String = buildString {
        appendLine("Registered tools (name | description | arguments schema):")
        specs.forEach { spec ->
            append("- ")
            append(spec.name)
            append(" | ")
            append(spec.description)
            append(" | ")
            appendLine(spec.schemaText)
        }
    }

    fun validate(name: String, arguments: JsonElement): ToolValidation {
        val spec = byName[name] ?: return ToolValidation.UnknownTool(name)
        if (arguments !is JsonObject) {
            return ToolValidation.BadArguments(listOf("arguments must be a JSON object"))
        }
        val errors = SchemaValidator.validate(spec.schema, arguments)
        return if (errors.isEmpty()) ToolValidation.Ok else ToolValidation.BadArguments(errors)
    }

    companion object {
        fun describeError(name: String, validation: ToolValidation): String = when (validation) {
            ToolValidation.Ok -> "no problem"
            is ToolValidation.UnknownTool ->
                "Unknown tool '${validation.name}'. Use only these names: " +
                    "the ones listed in the tool catalog."
            is ToolValidation.BadArguments ->
                "Invalid arguments for '$name': " + validation.errors.joinToString("; ")
        }
    }
}
