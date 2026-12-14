package com.cloak.agent.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallParserTest {

    @Test
    fun parsesACleanToolCall() {
        val reply = ToolCallParser.parse(
            """{"tool_call":{"name":"echo","arguments":{"text":"hi"}}}""",
        )

        assertTrue(reply is ParsedReply.ToolCall)
        reply as ParsedReply.ToolCall
        assertEquals("echo", reply.name)
        assertEquals("hi", reply.arguments["text"].toString().trim('"'))
    }

    @Test
    fun parsesFencedJsonWithProse() {
        val reply = ToolCallParser.parse(
            """
            Sure, I will check the battery.
            ```json
            {"tool_call": {"name": "get_battery_status", "arguments": {}}}
            ```
            """.trimIndent(),
        )

        assertTrue(reply is ParsedReply.ToolCall)
        assertEquals("get_battery_status", (reply as ParsedReply.ToolCall).name)
    }

    @Test
    fun repairsTrailingCommas() {
        val reply = ToolCallParser.parse(
            """{"tool_call":{"name":"echo","arguments":{"text":"hi",},},}""",
        )

        assertTrue(reply is ParsedReply.ToolCall)
        assertEquals("echo", (reply as ParsedReply.ToolCall).name)
    }

    @Test
    fun acceptsStringEncodedArguments() {
        val reply = ToolCallParser.parse(
            """{"tool_call":{"name":"echo","arguments":"{\"text\":\"hi\"}"}}""",
        )

        assertTrue(reply is ParsedReply.ToolCall)
        assertEquals("hi", (reply as ParsedReply.ToolCall).arguments["text"].toString().trim('"'))
    }

    @Test
    fun acceptsTopLevelNameAndArguments() {
        val reply = ToolCallParser.parse("""{"name":"echo","arguments":{"text":"hi"}}""")

        assertTrue(reply is ParsedReply.ToolCall)
        assertEquals("echo", (reply as ParsedReply.ToolCall).name)
    }

    @Test
    fun readsFinalAnswer() {
        val reply = ToolCallParser.parse("""{"final_answer":"Your battery is at 80%."}""")

        assertTrue(reply is ParsedReply.FinalAnswer)
        assertEquals("Your battery is at 80%.", (reply as ParsedReply.FinalAnswer).text)
    }

    @Test
    fun ignoresWhitespaceAndFencesForFinalAnswer() {
        val reply = ToolCallParser.parse("```\n{\"final_answer\": \"Done.\"}\n```")

        assertTrue(reply is ParsedReply.FinalAnswer)
        assertEquals("Done.", (reply as ParsedReply.FinalAnswer).text)
    }

    @Test
    fun rejectsPlainProse() {
        val reply = ToolCallParser.parse("I cannot help with that.")

        assertTrue(reply is ParsedReply.Invalid)
    }

    @Test
    fun rejectsJunkAndEmpty() {
        assertTrue(ToolCallParser.parse("") is ParsedReply.Invalid)
        assertTrue(ToolCallParser.parse("!!!") is ParsedReply.Invalid)
        assertTrue(ToolCallParser.parse("{not json") is ParsedReply.Invalid)
    }

    @Test
    fun rejectsJsonWithoutACall() {
        assertTrue(ToolCallParser.parse("""{"hello":"world"}""") is ParsedReply.Invalid)
        assertTrue(ToolCallParser.parse("""{"arguments":{"text":"hi"}}""") is ParsedReply.Invalid)
    }

    @Test
    fun firstObjectWinsInProseWithTwoObjects() {
        val reply = ToolCallParser.parse(
            """Thinking {"final_answer":"one"} and then {"final_answer":"two"}""",
        )

        assertTrue(reply is ParsedReply.FinalAnswer)
        assertEquals("one", (reply as ParsedReply.FinalAnswer).text)
    }

    @Test
    fun balancedExtractionHandlesBracesInStrings() {
        val reply = ToolCallParser.parse("""{"tool_call":{"name":"echo","arguments":{"text":"a } brace"}}}""")

        assertTrue(reply is ParsedReply.ToolCall)
        assertEquals("a } brace", (reply as ParsedReply.ToolCall).arguments["text"].toString().trim('"'))
    }
}
