package com.cloak.agent.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Tiny builder for the JSON Schema subset in [SchemaValidator]. It keeps the
 * 25 tool schemas short and consistent.
 */
class ObjectSchemaBuilder {
    private val properties = LinkedHashMap<String, JsonObject>()
    private val required = mutableListOf<String>()

    fun string(
        name: String,
        description: String,
        required: Boolean = true,
        enumValues: List<String>? = null,
        minLength: Int? = null,
        maxLength: Int? = null,
    ) {
        properties[name] = buildJsonObject {
            put("type", "string")
            put("description", description)
            if (enumValues != null) {
                put("enum", buildJsonArray { enumValues.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            }
            if (minLength != null) put("minLength", minLength)
            if (maxLength != null) put("maxLength", maxLength)
        }
        if (required) this.required += name
    }

    fun integer(
        name: String,
        description: String,
        required: Boolean = true,
        minimum: Int? = null,
        maximum: Int? = null,
    ) {
        properties[name] = buildJsonObject {
            put("type", "integer")
            put("description", description)
            if (minimum != null) put("minimum", minimum)
            if (maximum != null) put("maximum", maximum)
        }
        if (required) this.required += name
    }

    fun number(
        name: String,
        description: String,
        required: Boolean = true,
    ) {
        properties[name] = buildJsonObject {
            put("type", "number")
            put("description", description)
        }
        if (required) this.required += name
    }

    fun boolean(name: String, description: String, required: Boolean = false) {
        properties[name] = buildJsonObject {
            put("type", "boolean")
            put("description", description)
        }
        if (required) this.required += name
    }

    fun objectValue(name: String, description: String, schema: JsonObject, required: Boolean = false) {
        properties[name] = buildJsonObject {
            put("type", "object")
            put("description", description)
            put("properties", schema["properties"] ?: buildJsonObject {})
            if (schema.containsKey("required")) put("required", schema["required"]!!)
        }
        if (required) this.required += name
    }

    fun stringArray(name: String, description: String, required: Boolean = false) {
        properties[name] = buildJsonObject {
            put("type", "array")
            put("description", description)
            put("items", buildJsonObject { put("type", "string") })
        }
        if (required) this.required += name
    }

    fun build(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(properties))
        put("required", buildJsonArray { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        put("additionalProperties", false)
    }
}

fun objectSchema(block: ObjectSchemaBuilder.() -> Unit): JsonObject =
    ObjectSchemaBuilder().apply(block).build()

/** Schema for a tool that takes no arguments. */
fun emptySchema(): JsonObject = objectSchema { }
