package com.cloak.agent.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Small JSON Schema validator for tool arguments. It supports the subset the
 * tool schemas use: type, properties, required, additionalProperties, enum,
 * minimum, maximum, minLength, maxLength, minItems, maxItems, items.
 *
 * It never throws on bad input. It returns a list of human-readable problems so
 * the caller (and later the model) gets a useful message.
 */
object SchemaValidator {

    fun validate(schema: JsonObject, arguments: JsonElement): List<String> {
        val errors = mutableListOf<String>()
        validateNode(schema, arguments, "arguments", errors)
        return errors
    }

    private fun validateNode(
        schema: JsonObject,
        value: JsonElement,
        path: String,
        errors: MutableList<String>,
    ) {
        val type = (schema["type"] as? JsonPrimitive)?.contentOrNullSafe()
        if (type != null && !matchesType(type, value)) {
            errors += "$path must be of type $type but was ${describe(value)}"
            return
        }

        val enumValues = schema["enum"] as? JsonArray
        if (enumValues != null && enumValues.none { it == value }) {
            errors += "$path must be one of ${enumValues.joinToString { it.toString() }}"
        }

        when (value) {
            is JsonObject -> validateObject(schema, value, path, errors)
            is JsonArray -> validateArray(schema, value, path, errors)
            is JsonPrimitive -> validatePrimitive(schema, value, path, errors)
            JsonNull -> Unit
        }
    }

    private fun validateObject(
        schema: JsonObject,
        value: JsonObject,
        path: String,
        errors: MutableList<String>,
    ) {
        val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())

        (schema["required"] as? JsonArray)?.forEach { element ->
            val name = (element as? JsonPrimitive)?.contentOrNullSafe() ?: return@forEach
            if (!value.containsKey(name)) errors += "$path.$name is required"
        }

        val additionalAllowed = when (val additional = schema["additionalProperties"]) {
            null -> true
            is JsonPrimitive -> additional.booleanOrNull ?: true
            else -> true
        }

        for ((name, child) in value) {
            val childSchema = properties[name] as? JsonObject
            if (childSchema == null) {
                if (!additionalAllowed) errors += "$path.$name is not allowed"
            } else {
                validateNode(childSchema, child, "$path.$name", errors)
            }
        }
    }

    private fun validateArray(
        schema: JsonObject,
        value: JsonArray,
        path: String,
        errors: MutableList<String>,
    ) {
        val minItems = (schema["minItems"] as? JsonPrimitive)?.longOrNull
        if (minItems != null && value.size < minItems) {
            errors += "$path must have at least $minItems items"
        }
        val maxItems = (schema["maxItems"] as? JsonPrimitive)?.longOrNull
        if (maxItems != null && value.size > maxItems) {
            errors += "$path must have at most $maxItems items"
        }
        val itemSchema = schema["items"] as? JsonObject ?: return
        value.forEachIndexed { index, item ->
            validateNode(itemSchema, item, "$path[$index]", errors)
        }
    }

    private fun validatePrimitive(
        schema: JsonObject,
        value: JsonPrimitive,
        path: String,
        errors: MutableList<String>,
    ) {
        val type = (schema["type"] as? JsonPrimitive)?.contentOrNullSafe()

        if (type == "string") {
            val text = value.content
            val minLength = (schema["minLength"] as? JsonPrimitive)?.longOrNull
            if (minLength != null && text.length < minLength) {
                errors += "$path must be at least $minLength characters"
            }
            val maxLength = (schema["maxLength"] as? JsonPrimitive)?.longOrNull
            if (maxLength != null && text.length > maxLength) {
                errors += "$path must be at most $maxLength characters"
            }
        }

        if (type == "integer" || type == "number") {
            val number = value.doubleOrNull
            if (number != null) {
                val minimum = (schema["minimum"] as? JsonPrimitive)?.doubleOrNull
                if (minimum != null && number < minimum) errors += "$path must be >= $minimum"
                val maximum = (schema["maximum"] as? JsonPrimitive)?.doubleOrNull
                if (maximum != null && number > maximum) errors += "$path must be <= $maximum"
            }
        }
    }

    private fun matchesType(type: String, value: JsonElement): Boolean = when (type) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value is JsonPrimitive && value.isString
        "integer" -> value is JsonPrimitive && !value.isString && value.longOrNull != null
        "number" -> value is JsonPrimitive && !value.isString && value.doubleOrNull != null
        "boolean" -> value is JsonPrimitive && value.booleanOrNull != null
        "null" -> value is JsonNull
        else -> false
    }

    private fun describe(value: JsonElement): String = when (value) {
        is JsonObject -> "object"
        is JsonArray -> "array"
        JsonNull -> "null"
        is JsonPrimitive -> if (value.isString) "string" else "number or boolean"
    }

    private fun JsonPrimitive.contentOrNullSafe(): String? =
        if (isString) content else content.takeIf { it in KNOWN_TYPES || it == "null" }

    private val KNOWN_TYPES = setOf("object", "array", "string", "integer", "number", "boolean")
}
