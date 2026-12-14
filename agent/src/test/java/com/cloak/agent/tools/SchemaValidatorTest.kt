package com.cloak.agent.tools

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SchemaValidatorTest {

    private val schema = objectSchema {
        string("name", "A name.", minLength = 2, maxLength = 5)
        integer("count", "A count.", minimum = 1, maximum = 10)
        string("mode", "A mode.", enumValues = listOf("fast", "safe"), required = false)
        stringArray("tags", "Tags.", required = false)
    }

    private fun parse(text: String) = Json.parseToJsonElement(text)

    @Test
    fun acceptsValidArguments() {
        val errors = SchemaValidator.validate(schema, parse("""{"name":"abc","count":3,"mode":"fast","tags":["a"]}"""))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun reportsEveryMissingRequiredField() {
        val errors = SchemaValidator.validate(schema, parse("{}"))
        assertEquals(2, errors.size)
        assertTrue(errors.any { it.contains("name is required") })
        assertTrue(errors.any { it.contains("count is required") })
    }

    @Test
    fun reportsTypeMismatch() {
        val errors = SchemaValidator.validate(schema, parse("""{"name":"abc","count":"three"}"""))
        assertEquals(1, errors.size)
        assertTrue(errors.first().contains("count must be of type integer"))
    }

    @Test
    fun reportsLengthAndRangeViolations() {
        val errors = SchemaValidator.validate(schema, parse("""{"name":"a","count":11}"""))
        assertEquals(2, errors.size)
        assertTrue(errors.any { it.contains("at least 2 characters") })
        assertTrue(errors.any { it.contains("must be <= 10.0") })
    }

    @Test
    fun reportsUnknownProperty() {
        val errors = SchemaValidator.validate(schema, parse("""{"name":"abc","count":1,"extra":true}"""))
        assertEquals(1, errors.size)
        assertTrue(errors.first().contains("extra is not allowed"))
    }

    @Test
    fun reportsArrayItemType() {
        val errors = SchemaValidator.validate(schema, parse("""{"name":"abc","count":1,"tags":[1,2]}"""))
        assertEquals(2, errors.size)
    }
}
