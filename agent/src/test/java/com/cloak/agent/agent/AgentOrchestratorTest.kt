package com.cloak.agent.agent

import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.Plan
import com.cloak.agent.domain.model.PlannedStep
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskOutcome
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.testutil.BlockingTool
import com.cloak.agent.testutil.EchoTool
import com.cloak.agent.testutil.FlakyTool
import com.cloak.agent.testutil.InMemoryRecorder
import com.cloak.agent.testutil.SensitiveTool
import com.cloak.agent.testutil.SlowTool
import com.cloak.agent.tools.PermissionGate
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentOrchestratorTest {

    private val recorder = InMemoryRecorder()

    private fun orchestrator(
        engine: LocalAiEngine,
        registry: ToolRegistry,
        limits: ExecutionLimits = ExecutionLimits(
            maxSteps = 8,
            maxRetries = 1,
            stepTimeoutMs = 1_000,
            taskTimeoutMs = 10_000,
        ),
        approvalGate: ApprovalGate = ApprovalGate.DENY_ALL,
    ): AgentOrchestrator = AgentOrchestrator(
        engine = engine,
        registry = registry,
        recorder = recorder,
        approvalGate = approvalGate,
        limits = limits,
    )

    private fun registryWith(vararg tools: Tool): ToolRegistry {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
        tools.forEach { registry.register(it) }
        return registry
    }

    private fun planOf(vararg steps: PlannedStep): Plan = Plan(steps.toList())

    private fun echoStep(text: String): PlannedStep = PlannedStep(
        description = "Say $text",
        toolName = "echo",
        arguments = buildJsonObject { put("text", text) },
    )

    @Test
    fun threeStepsRunInOrderAndSucceed() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(EchoTool(calls = calls))
        val plan = planOf(echoStep("one"), echoStep("two"), echoStep("three"))
        val subject = orchestrator(FakeLocalAiEngine { plan }, registry)

        val outcome = subject.runTask(TaskRequest("say one, two and three", conversationId = 7))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(listOf("one", "two", "three"), calls)
        assertEquals(3, recorder.steps.size)
        assertEquals(3, recorder.logs.size)
        assertTrue(recorder.steps.all { it.status == StepStatus.SUCCEEDED })
        assertEquals(TaskStatus.DONE, recorder.finalStatus)
        assertEquals(TaskStatus.DONE, subject.state.value.status)
        assertTrue(subject.state.value.steps.all { it.status == StepStatus.SUCCEEDED })
        assertTrue(recorder.messages.any { it.second.contains("Finished") })
    }

    @Test
    fun retryableFailureIsRetriedThenSucceeds() = runTest {
        val tool = FlakyTool(failuresBeforeSuccess = 1)
        val registry = registryWith(tool)
        val plan = planOf(PlannedStep("Try the flaky tool", "flaky"))
        val subject = orchestrator(
            FakeLocalAiEngine { plan },
            registry,
            limits = ExecutionLimits(maxRetries = 1, stepTimeoutMs = 1_000, taskTimeoutMs = 10_000),
        )

        val outcome = subject.runTask(TaskRequest("try twice"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(2, tool.attempts)
        assertEquals(StepStatus.SUCCEEDED, recorder.steps.single().status)
        assertEquals(2, recorder.steps.single().attempts)
        assertEquals(2, recorder.logs.size)
    }

    @Test
    fun retriesStopAfterMaxRetries() = runTest {
        val tool = FlakyTool(failuresBeforeSuccess = 99)
        val registry = registryWith(tool)
        val plan = planOf(PlannedStep("Try the flaky tool", "flaky"))
        val subject = orchestrator(
            FakeLocalAiEngine { plan },
            registry,
            limits = ExecutionLimits(maxRetries = 2, stepTimeoutMs = 1_000, taskTimeoutMs = 10_000),
        )

        val outcome = subject.runTask(TaskRequest("try forever"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertEquals(3, tool.attempts)
        assertEquals(TaskStatus.FAILED, subject.state.value.status)
        assertEquals(TaskStatus.FAILED, recorder.finalStatus)
        assertEquals(StepStatus.FAILED, recorder.steps.single().status)
    }

    @Test
    fun nonRetryableFailureIsNotRetried() = runTest {
        val tool = FlakyTool(failuresBeforeSuccess = 99, retryable = false)
        val registry = registryWith(tool)
        val subject = orchestrator(FakeLocalAiEngine { planOf(PlannedStep("Bad call", "flaky")) }, registry)

        val outcome = subject.runTask(TaskRequest("bad"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertEquals(1, tool.attempts)
    }

    @Test
    fun timeoutIsRetriedAndThenFails() = runTest {
        val tool = SlowTool(delayMs = 5_000)
        val registry = registryWith(tool)
        val subject = orchestrator(
            FakeLocalAiEngine { planOf(PlannedStep("Slow call", "slow")) },
            registry,
            limits = ExecutionLimits(maxRetries = 1, stepTimeoutMs = 100, taskTimeoutMs = 10_000),
        )

        val outcome = subject.runTask(TaskRequest("slow"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertEquals(2, recorder.logs.size)
        assertTrue(recorder.logs.all { it.errorCode == "TIMEOUT" })
    }

    @Test
    fun cancelStopsRunningTask() = runTest {
        val registry = registryWith(BlockingTool())
        val subject = orchestrator(
            FakeLocalAiEngine { planOf(PlannedStep("Wait forever", "block")) },
            registry,
        )

        val job = subject.start(this, TaskRequest("wait"))
        subject.state.first { it.status == TaskStatus.RUNNING_STEP }

        subject.cancel()
        job.join()

        assertEquals(TaskStatus.CANCELLED, subject.state.value.status)
        assertEquals(TaskStatus.CANCELLED, recorder.finalStatus)
        assertFalse(subject.state.value.status.isActive)
    }

    @Test
    fun duplicateActionIsSkippedNotRepeated() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(EchoTool(calls = calls))
        val plan = planOf(echoStep("same"), echoStep("same"), echoStep("different"))
        val subject = orchestrator(FakeLocalAiEngine { plan }, registry)

        val outcome = subject.runTask(TaskRequest("repeat"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(listOf("same", "different"), calls)
        assertEquals(StepStatus.SUCCEEDED, recorder.steps[0].status)
        assertEquals(StepStatus.SKIPPED, recorder.steps[1].status)
        assertEquals("DUPLICATE_ACTION", recorder.steps[1].errorCode)
    }

    @Test
    fun unknownToolFailsTheTask() = runTest {
        val registry = registryWith(EchoTool())
        val plan = planOf(PlannedStep("Call a ghost", "ghost_tool"))
        val subject = orchestrator(FakeLocalAiEngine { plan }, registry)

        val outcome = subject.runTask(TaskRequest("ghost"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertTrue((outcome as TaskOutcome.Failure).message.contains("Unknown tool"))
        assertEquals(TaskStatus.FAILED, subject.state.value.status)
    }

    @Test
    fun deniedApprovalDoesNotRunSensitiveTool() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(SensitiveTool(calls))
        val plan = planOf(PlannedStep("Delete something", "sensitive"))
        val subject = orchestrator(FakeLocalAiEngine { plan }, registry, approvalGate = ApprovalGate.DENY_ALL)

        val outcome = subject.runTask(TaskRequest("delete"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertTrue(calls.isEmpty())
        assertEquals("APPROVAL_DENIED", recorder.steps.single().errorCode)
        assertEquals(TaskStatus.FAILED, subject.state.value.status)
    }

    @Test
    fun grantedApprovalRunsSensitiveTool() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(SensitiveTool(calls))
        val plan = planOf(PlannedStep("Delete something", "sensitive"))
        val subject = orchestrator(FakeLocalAiEngine { plan }, registry, approvalGate = ApprovalGate.ALLOW_ALL)

        val outcome = subject.runTask(TaskRequest("delete"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(listOf("sensitive"), calls)
        assertTrue(recorder.steps.single().approved)
    }

    @Test
    fun planIsCutToMaxSteps() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(EchoTool(calls = calls))
        val plan = planOf(echoStep("one"), echoStep("two"), echoStep("three"))
        val subject = orchestrator(
            FakeLocalAiEngine { plan },
            registry,
            limits = ExecutionLimits(maxSteps = 2, stepTimeoutMs = 1_000, taskTimeoutMs = 10_000),
        )

        val outcome = subject.runTask(TaskRequest("three things"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(2, calls.size)
        assertTrue(subject.state.value.planNotes!!.contains("cut to 2 steps"))
    }

    @Test
    fun emptyPlanFailsWithClearMessage() = runTest {
        val subject = orchestrator(
            FakeLocalAiEngine { Plan(emptyList(), notes = "No model, no plan.") },
            registryWith(EchoTool()),
        )

        val outcome = subject.runTask(TaskRequest("nothing"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertEquals("No model, no plan.", (outcome as TaskOutcome.Failure).message)
    }

    @Test
    fun secondTaskIsRejectedWhileOneRuns() = runTest {
        val registry = registryWith(BlockingTool())
        val subject = orchestrator(
            FakeLocalAiEngine { planOf(PlannedStep("Wait", "block")) },
            registry,
        )

        val job = subject.start(this, TaskRequest("first"))
        subject.state.first { it.status == TaskStatus.RUNNING_STEP }

        val second = subject.runTask(TaskRequest("second"))
        assertTrue(second is TaskOutcome.Rejected)

        subject.cancel()
        job.join()
    }

    @Test
    fun everyToolCallIsAudited() = runTest {
        val registry = registryWith(EchoTool())
        val plan = planOf(echoStep("audit"))
        val subject = orchestrator(FakeLocalAiEngine { plan }, registry)

        subject.runTask(TaskRequest("audit me"))

        val log = recorder.logs.single()
        assertEquals("echo", log.toolName)
        assertEquals("SUCCESS", log.outcome.name)
        assertEquals(1L, log.taskId)
        assertEquals(0, log.stepIndex)
    }
}
