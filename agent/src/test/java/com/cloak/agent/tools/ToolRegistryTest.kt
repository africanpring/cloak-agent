package com.cloak.agent.tools

import com.cloak.agent.di.AppContainer
import com.cloak.agent.testutil.EchoTool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {

    private val calls = mutableListOf<String>()
    private val context = ToolContext()

    @Test
    fun validArgumentsRunTheTool() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("echo", """{"text":"hello"}""", context)

        assertTrue(result.ok)
        assertEquals("""{"echo":"hello"}""", result.data)
        assertEquals(listOf("hello"), calls)
    }

    @Test
    fun unknownToolIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("no_such_tool", "{}", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.UNKNOWN_TOOL, result.error?.code)
        assertTrue(result.error?.message!!.contains("no_such_tool"))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun missingRequiredArgumentIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("echo", "{}", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
        assertTrue(result.error?.message!!.contains("text is required"))
        assertTrue("Tool must not run on bad input", calls.isEmpty())
    }

    @Test
    fun wrongArgumentTypeIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("echo", """{"text":42}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun unexpectedArgumentIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("echo", """{"text":"hi","surprise":true}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun outOfRangeNumberIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("echo", """{"text":"hi","repeat":9}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun enumViolationIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
            .register(com.cloak.agent.tools.screen.ScrollScreenTool())

        val result = registry.invoke("scroll_screen", """{"direction":"sideways"}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
        assertTrue(result.error?.message!!.contains("must be one of"))
    }

    @Test
    fun invalidJsonIsRejected() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(calls = calls))
        val result = registry.invoke("echo", "{not json", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun permissionDenialStopsTheTool() = runTest {
        val registry = ToolRegistry(PermissionGate.DENY_ALL)
            .register(EchoTool(calls = calls, requiredPermissions = setOf(ToolPermission.FILES_READ)))

        val result = registry.invoke("echo", """{"text":"hello"}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.PERMISSION_DENIED, result.error?.code)
        assertTrue("A denied tool must not run", calls.isEmpty())
    }

    @Test
    fun permissionIsCheckedPerCall() = runTest {
        var granted = false
        val registry = ToolRegistry { granted }
            .register(EchoTool(calls = calls, requiredPermissions = setOf(ToolPermission.MEMORY)))

        val denied = registry.invoke("echo", """{"text":"one"}""", context)
        assertEquals(ToolErrorCode.PERMISSION_DENIED, denied.error?.code)

        granted = true
        val allowed = registry.invoke("echo", """{"text":"two"}""", context)
        assertTrue(allowed.ok)
        assertEquals(listOf("two"), calls)
    }

    @Test
    fun duplicateRegistrationThrows() {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool())
        val error = runCatching { registry.register(EchoTool()) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("already registered"))
    }

    @Test
    fun invalidToolNameIsRejected() {
        val error = runCatching { ToolRegistry(PermissionGate.ALLOW_ALL).register(EchoTool(name = "Bad Name")) }
            .exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun schemaIsEnforcedBeforeExecutionForRealSpecTool() = runTest {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
            .register(com.cloak.agent.tools.file.CreateFileTool())

        val result = registry.invoke("create_file", """{"folderUri":"content://x"}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.INVALID_ARGUMENTS, result.error?.code)
    }

    @Test
    fun everyToolIsRealNow() = runTest {
        // Phase 5 made the last stub tool real. Outside Android it must fail
        // cleanly, never with NOT_IMPLEMENTED.
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
            .register(com.cloak.agent.tools.memory.SaveMemoryTool())

        val result = registry.invoke("save_memory", """{"content":"a fact"}""", context)

        assertFalse(result.ok)
        assertEquals(ToolErrorCode.PRECONDITION_FAILED, result.error?.code)
    }

    @Test
    fun allTwentyFiveSpecToolsAreRegistered() {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL).apply {
            AppContainer.allTools().forEach { register(it) }
        }

        assertEquals(25, registry.names().size)
        assertEquals(25, registry.names().distinct().size)

        val expected = setOf(
            "search_files", "read_file", "create_file", "rename_file", "move_file",
            "copy_file", "delete_file", "get_file_metadata",
            "inspect_screen", "click_element", "type_text", "scroll_screen",
            "perform_gesture", "capture_screen",
            "list_installed_apps", "open_app", "open_url", "share_file",
            "get_battery_status", "get_storage_status", "get_device_information",
            "get_network_status",
            "save_memory", "search_memory", "get_task_history",
        )
        assertEquals(expected, registry.names().toSet())
    }
}

private fun registryOf(vararg tools: Tool): ToolRegistry {
    val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
    tools.forEach { registry.register(it) }
    return registry
}
