package com.cloak.agent.agent

import com.cloak.agent.ai.ChatRole
import com.cloak.agent.ai.ChatTurn
import com.cloak.agent.ai.DecisionRequest
import com.cloak.agent.ai.ModelDecision
import com.cloak.agent.ai.ToolCallingEngine
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.Plan
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskOutcome
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.testutil.EchoTool
import com.cloak.agent.testutil.FlakyTool
import com.cloak.agent.testutil.InMemoryRecorder
import com.cloak.agent.testutil.SensitiveTool
import com.cloak.agent.tools.PermissionGate
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallTaskTest {

    private val recorder = InMemoryRecorder()

    private class ScriptedEngine(
        private val decisions: MutableList<ModelDecision>,
    ) : ToolCallingEngine {
        override val id: String = "scripted"
        override val displayName: String = "Scripted test engine"
        val requests = mutableListOf<DecisionRequest>()

        override fun isReady(): Boolean = true
        override suspend fun load(): EngineLoadResult = EngineLoadResult.Loaded(id)
        override suspend fun unload() = Unit
        override suspend fun plan(request: PlanRequest): Plan = Plan(emptyList())
        override suspend fun judge(request: JudgeRequest): Verdict = Verdict(false, "", "unused")

        override suspend fun decide(request: DecisionRequest, onToken: (String) -> Unit): ModelDecision {
            requests += request
            onToken("{")
            val next = decisions.removeFirstOrNull()
                ?: return ModelDecision.Failure("The test engine ran out of decisions.", "TEST")
            return next
        }
    }

    private fun echoCall(text: String) = ModelDecision.ToolCall(
        name = "echo",
        arguments = buildJsonObject { put("text", text) },
    )

    private fun registryWith(vararg tools: Tool): ToolRegistry {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
        tools.forEach { registry.register(it) }
        return registry
    }

    private fun orchestrator(
        engine: LocalAiEngine,
        provider: suspend () -> LocalAiEngine = { engine },
        registry: ToolRegistry,
        limits: ExecutionLimits = ExecutionLimits(
            maxSteps = 4,
            maxRetries = 1,
            stepTimeoutMs = 1_000,
            taskTimeoutMs = 10_000,
        ),
        approvalGate: ApprovalGate = ApprovalGate.DENY_ALL,
    ) = AgentOrchestrator(
        engine = engine,
        registry = registry,
        recorder = recorder,
        approvalGate = approvalGate,
        limits = limits,
        engineProvider = provider,
    )

    @Test
    fun runsToolThenFinalAnswer() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(EchoTool(calls = calls))
        val scripted = ScriptedEngine(mutableListOf(echoCall("hi"), ModelDecision.FinalAnswer("Done.")))
        // The constructor engine is the fake planner; the provider must win.
        val subject = orchestrator(
            engine = FakeLocalAiEngine(),
            provider = { scripted },
            registry = registry,
        )

        val outcome = subject.runTask(TaskRequest("say hi"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(listOf("hi"), calls)
        assertEquals(1, recorder.steps.size)
        assertEquals(StepStatus.SUCCEEDED, recorder.steps.first().status)
        assertEquals(1, recorder.logs.size)
        assertEquals(TaskStatus.DONE, recorder.finalStatus)
        assertEquals("Done.", recorder.finalAnswer)
        assertEquals("Done.", subject.state.value.finalAnswer)
        assertEquals("", subject.state.value.streamingText)
        assertTrue(scripted.requests.size >= 1)
        assertTrue(scripted.requests[0].tools.any { it.name == "echo" })
    }

    @Test
    fun finalAnswerStopsWithoutTools() = runTest {
        val registry = registryWith(EchoTool())
        val scripted = ScriptedEngine(mutableListOf(ModelDecision.FinalAnswer("No tools needed.")))
        val subject = orchestrator(FakeLocalAiEngine(), { scripted }, registry)

        val outcome = subject.runTask(TaskRequest("hello"))

        assertTrue(outcome is TaskOutcome.Success)
        assertTrue(recorder.steps.isEmpty())
        assertEquals("No tools needed.", recorder.finalAnswer)
    }

    @Test
    fun unknownToolFailsTheStep() = runTest {
        val registry = registryWith(EchoTool())
        val scripted = ScriptedEngine(
            mutableListOf(ModelDecision.ToolCall("hack_the_phone", buildJsonObject { })),
        )
        val subject = orchestrator(FakeLocalAiEngine(), { scripted }, registry)

        val outcome = subject.runTask(TaskRequest("do something"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertTrue((outcome as TaskOutcome.Failure).message.contains("unknown tool"))
        assertEquals(StepStatus.FAILED, recorder.steps.first().status)
    }

    @Test
    fun deniedApprovalStopsTheTask() = runTest {
        val registry = registryWith(SensitiveTool())
        val scripted = ScriptedEngine(
            mutableListOf(
                ModelDecision.ToolCall("sensitive", buildJsonObject { }),
                ModelDecision.FinalAnswer("never"),
            ),
        )
        val subject = orchestrator(FakeLocalAiEngine(), { scripted }, registry)

        val outcome = subject.runTask(TaskRequest("delete it"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertTrue((outcome as TaskOutcome.Failure).message.contains("denied"))
    }

    @Test
    fun toolFailureGoesBackToTheModel() = runTest {
        // The model calls a tool, the tool fails, then the model answers.
        val registry = registryWith(FlakyTool(failuresBeforeSuccess = 1, retryable = false))
        val scripted = ScriptedEngine(
            mutableListOf(
                ModelDecision.ToolCall("flaky", buildJsonObject { }),
                ModelDecision.FinalAnswer("The tool failed, so I stopped."),
            ),
        )
        val subject = orchestrator(FakeLocalAiEngine(), { scripted }, registry)

        val outcome = subject.runTask(TaskRequest("echo"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(1, recorder.steps.size)
        assertEquals(StepStatus.FAILED, recorder.steps.first().status)
    }

    @Test
    fun stepLimitStopsTheLoop() = runTest {
        val registry = registryWith(EchoTool())
        val scripted = ScriptedEngine(mutableListOf(echoCall("one"), echoCall("two"), echoCall("three")))
        val subject = orchestrator(
            engine = FakeLocalAiEngine(),
            provider = { scripted },
            registry = registry,
            limits = ExecutionLimits(maxSteps = 2, stepTimeoutMs = 1_000, taskTimeoutMs = 10_000),
        )

        val outcome = subject.runTask(TaskRequest("loop"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertTrue((outcome as TaskOutcome.Failure).message.contains("step"))
        assertEquals(2, recorder.steps.size)
    }

    @Test
    fun continuesAConversationWithPriorTurnsAndMemory() = runTest {
        val registry = registryWith(EchoTool())
        val scripted = ScriptedEngine(mutableListOf(ModelDecision.FinalAnswer("Welcome back.")))
        val subject = AgentOrchestrator(
            engine = FakeLocalAiEngine(),
            registry = registry,
            recorder = recorder,
            approvalGate = ApprovalGate.DENY_ALL,
            limits = ExecutionLimits(maxSteps = 2, stepTimeoutMs = 1_000, taskTimeoutMs = 10_000),
            engineProvider = { scripted },
            memoryProvider = { "MEMORY BLOCK" },
            historyProvider = {
                listOf(
                    ChatTurn(ChatRole.USER, "earlier question"),
                    ChatTurn(ChatRole.ASSISTANT, "earlier answer"),
                    ChatTurn(ChatRole.USER, "hello"),
                )
            },
        )

        val outcome = subject.runTask(TaskRequest("hello", conversationId = 4))

        assertTrue(outcome is TaskOutcome.Success)
        val request = scripted.requests.first()
        assertEquals(2, request.history.size)
        assertEquals("earlier question", request.history.first().content)
        assertEquals("MEMORY BLOCK", request.memoryBlock)
    }

    @Test
    fun modelFailureStopsWithItsMessage() = runTest {
        val registry = registryWith(EchoTool())
        val scripted = ScriptedEngine(mutableListOf(ModelDecision.Failure("Model is too big.", "OOM")))
        val subject = orchestrator(FakeLocalAiEngine(), { scripted }, registry)

        val outcome = subject.runTask(TaskRequest("go"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertEquals("Model is too big.", (outcome as TaskOutcome.Failure).message)
    }
}
