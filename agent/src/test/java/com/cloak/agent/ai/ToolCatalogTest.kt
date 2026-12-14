package com.cloak.agent.ai

import com.cloak.agent.testutil.EchoTool
import com.cloak.agent.testutil.SensitiveTool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCatalogTest {

    private val catalog = ToolCatalog(listOf(EchoTool(), SensitiveTool()))

    @Test
    fun buildsTheCatalogFromRealSchemas() {
        assertEquals(listOf("echo", "sensitive"), catalog.names())

        val echo = catalog.spec("echo")
        assertNotNull(echo)
        assertEquals("echo", echo!!.name)
        assertTrue(echo.schema.containsKey("properties"))
        assertTrue(echo.schemaText.contains("\"text\""))
    }

    @Test
    fun promptBlockListsEveryToolWithItsSchema() {
        val block = catalog.block()

        assertTrue(block.contains("echo"))
        assertTrue(block.contains("sensitive"))
        assertTrue(block.contains("\"repeat\""))
        assertTrue(block.lines().size >= 3)
    }

    @Test
    fun validatesKnownAndUnknownTools() = runTest {
        val good = Json.parseToJsonElement("""{"text":"hi"}""") as JsonObject
        assertEquals(ToolValidation.Ok, catalog.validate("echo", good))

        val missing = Json.parseToJsonElement("{}") as JsonObject
        val bad = catalog.validate("echo", missing)
        assertTrue(bad is ToolValidation.BadArguments)
        assertTrue((bad as ToolValidation.BadArguments).errors.any { it.contains("text") })

        val unknown = catalog.validate("delete_everything", good)
        assertTrue(unknown is ToolValidation.UnknownTool)
        assertTrue(ToolCatalog.describeError("delete_everything", unknown).contains("Unknown tool"))
    }

    @Test
    fun extraArgumentsAreRejected() = runTest {
        val extra = Json.parseToJsonElement("""{"text":"hi","colour":"red"}""") as JsonObject
        assertTrue(catalog.validate("echo", extra) is ToolValidation.BadArguments)
    }

    @Test
    fun rejectsNonObjectArguments() = runTest {
        val list = Json.parseToJsonElement("""[1,2]""")
        assertTrue(catalog.validate("echo", list) is ToolValidation.BadArguments)
    }

    @Test
    fun unknownSpecIsNull() {
        assertNull(catalog.spec("nope"))
    }
}
