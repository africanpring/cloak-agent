package com.cloak.agent.ai.llama

import com.cloak.agent.ai.DecisionRequest
import com.cloak.agent.ai.ModelDecision
import com.cloak.agent.ai.ToolSpec
import com.cloak.agent.agent.EngineLoadResult
import com.cloak.agent.tools.objectSchema
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaCppEngineTest {

    private class FakeBridge(
        var replies: MutableList<String> = mutableListOf(),
        override val isAvailable: Boolean = true,
    ) : LlamaBridgeApi {
        val prompts = mutableListOf<String>()
        var stopped = false
        var loadCalls = 0

        override fun loadModel(path: String, contextSize: Int, threads: Int): Long {
            loadCalls++
            return 1L
        }

        override fun freeModel(handle: Long) = Unit

        override fun tokenCount(handle: Long, text: String): Int = (text.length / 4) + 1

        override fun generate(
            handle: Long,
            prompt: String,
            maxTokens: Int,
            temperature: Float,
            topP: Float,
            sink: TokenSink,
        ): String {
            prompts += prompt
            val reply = if (replies.isEmpty()) "" else replies.removeAt(0)
            reply.chunked(8).forEach { piece ->
                if (!sink.onToken(piece)) return reply
            }
            return reply
        }

        override fun stop(handle: Long) {
            stopped = true
        }
    }

    private val tempModel: File = File.createTempFile("model", ".gguf").apply {
        writeBytes(ByteArray(4096))
        deleteOnExit()
    }

    @After
    fun cleanUp() {
        tempModel.delete()
    }

    private fun settings(path: String? = tempModel.absolutePath) = LlamaSettings(
        modelPath = path,
        contextSize = 4096,
        maxOutputTokens = 512,
        generationTimeoutMs = 5_000,
    )

    private fun engine(bridge: FakeBridge, path: String? = tempModel.absolutePath) =
        LlamaCppEngine(settingsProvider = { settings(path) }, bridge = bridge)

    private val echoTool = ToolSpec(
        name = "echo",
        description = "Echo text.",
        schema = objectSchema {
            string("text", "Text to echo.", minLength = 1)
            integer("repeat", "Times.", required = false, minimum = 1, maximum = 5)
        },
    )

    private fun request() = DecisionRequest(
        instruction = "say hi",
        tools = listOf(echoTool),
        contextSize = 4096,
        maxOutputTokens = 512,
    )

    @Test
    fun parsesAValidToolCall() = runBlocking {
        val bridge = FakeBridge(
            replies = mutableListOf("""{"tool_call":{"name":"echo","arguments":{"text":"hi"}}}"""),
        )
        val engine = engine(bridge)

        val decision = engine.decide(request())

        assertTrue(decision is ModelDecision.ToolCall)
        assertEquals("echo", (decision as ModelDecision.ToolCall).name)
        assertEquals(1, bridge.prompts.size)
        assertTrue(bridge.prompts.first().contains("Registered tools"))
        assertTrue(bridge.prompts.first().contains("say hi"))
    }

    @Test
    fun streamsPiecesToTheCallback() = runBlocking {
        val bridge = FakeBridge(replies = mutableListOf("""{"final_answer":"all good"}"""))
        val engine = engine(bridge)
        val pieces = mutableListOf<String>()

        val decision = engine.decide(request(), onToken = { pieces += it })

        assertTrue(decision is ModelDecision.FinalAnswer)
        assertTrue(pieces.isNotEmpty())
        assertEquals("""{"final_answer":"all good"}""", pieces.joinToString(""))
    }

    @Test
    fun repairsOneBadReply() = runBlocking {
        val bridge = FakeBridge(
            replies = mutableListOf(
                """{"tool_call":{"name":"no_such_tool","arguments":{}}}""",
                """{"tool_call":{"name":"echo","arguments":{"text":"hi"}}}""",
            ),
        )
        val engine = engine(bridge)

        val decision = engine.decide(request())

        assertTrue(decision is ModelDecision.ToolCall)
        assertEquals("echo", (decision as ModelDecision.ToolCall).name)
        assertEquals(2, bridge.prompts.size)
        assertTrue(bridge.prompts[1].contains("Previous reply", ignoreCase = true) ||
            bridge.prompts[1].contains("could not be used", ignoreCase = true))
    }

    @Test
    fun repairsBadArgumentsOnce() = runBlocking {
        val bridge = FakeBridge(
            replies = mutableListOf(
                """{"tool_call":{"name":"echo","arguments":{}}}""",
                """{"tool_call":{"name":"echo","arguments":{"text":"hi"}}}""",
            ),
        )

        val decision = engine(bridge).decide(request())

        assertTrue(decision is ModelDecision.ToolCall)
        assertEquals(2, bridge.prompts.size)
    }

    @Test
    fun failsAfterOneRepair() = runBlocking {
        val bridge = FakeBridge(
            replies = mutableListOf(
                "not json at all",
                "still not json",
            ),
        )

        val decision = engine(bridge).decide(request())

        assertTrue(decision is ModelDecision.Failure)
        assertEquals("BAD_TOOL_CALL", (decision as ModelDecision.Failure).code)
        assertEquals(2, bridge.prompts.size)
    }

    @Test
    fun reportsMissingNativeLibrary() = runBlocking {
        val bridge = FakeBridge(isAvailable = false)

        val decision = engine(bridge).decide(request())

        assertTrue(decision is ModelDecision.Failure)
        assertEquals("NATIVE_UNAVAILABLE", (decision as ModelDecision.Failure).code)
        assertTrue(bridge.prompts.isEmpty())
    }

    @Test
    fun reportsMissingModelFile() = runBlocking {
        val bridge = FakeBridge(replies = mutableListOf("""{"final_answer":"x"}"""))
        val engine = engine(bridge, path = null)

        val decision = engine.decide(request())

        assertTrue(decision is ModelDecision.Failure)
        assertEquals("MODEL_LOAD_FAILED", (decision as ModelDecision.Failure).code)
    }

    @Test
    fun loadReportsFailureWithoutAModel() = runBlocking {
        val bridge = FakeBridge()
        val result = engine(bridge, path = null).load()

        assertTrue(result is EngineLoadResult.Failed)
        assertFalse((result as EngineLoadResult.Failed).reason.isBlank())
    }

    @Test
    fun cancelGenerationStopsTheNativeRun() = runBlocking {
        val bridge = FakeBridge(replies = mutableListOf("""{"final_answer":"x"}"""))
        val engine = engine(bridge)
        engine.load()

        engine.cancelGeneration()

        assertTrue(bridge.stopped)
    }

    @Test
    fun unloadFreesTheModel() = runBlocking {
        val bridge = FakeBridge()
        val engine = engine(bridge)
        engine.load()
        assertTrue(engine.isReady())

        engine.unload()

        assertFalse(engine.isReady())
    }

    @Test
    fun emptyGenerationIsNotAnAnswer() = runBlocking {
        val bridge = FakeBridge(replies = mutableListOf("", ""))
        val decision = engine(bridge).decide(request())

        assertTrue(decision is ModelDecision.Failure)
    }
}
