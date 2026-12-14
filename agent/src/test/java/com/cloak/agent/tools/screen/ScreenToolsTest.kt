package com.cloak.agent.tools.screen

import com.cloak.agent.tools.PermissionGate
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolPermission
import com.cloak.agent.tools.ToolRegistry
import com.cloak.agent.tools.app.ListInstalledAppsTool
import com.cloak.agent.tools.app.OpenAppTool
import com.cloak.agent.tools.app.OpenUrlTool
import com.cloak.agent.tools.app.ShareFileTool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen and app tools without any Android context: schema checks run first,
 * then the tools refuse cleanly instead of crashing.
 */
class ScreenToolsTest {

    private val context = ToolContext()

    private fun registry(): ToolRegistry = ToolRegistry(PermissionGate.ALLOW_ALL).apply {
        register(InspectScreenTool())
        register(ClickElementTool())
        register(TypeTextTool())
        register(ScrollScreenTool())
        register(CaptureScreenTool())
        register(PerformGestureTool())
        register(ListInstalledAppsTool())
        register(OpenAppTool())
        register(OpenUrlTool())
        register(ShareFileTool())
    }

    private fun args(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun inspectScreenNeedsThePhoneEngine() = runTest {
        val result = registry().invoke("inspect_screen", "{}", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun clickRejectsAnUnknownArgument() = runTest {
        val result = registry().invoke("click_element", """{"nodeId":"abc","colour":"red"}""", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun clickRequiresAKnownShape() = runTest {
        val result = registry().invoke("click_element", """{"nodeId":"abc"}""", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun typeTextRequiresTheTextFieldArgument() = runTest {
        val result = registry().invoke("type_text", "{}", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun scrollRejectsABadDirection() = runTest {
        val result = registry().invoke("scroll_screen", """{"direction":"sideways"}""", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun gestureArgumentsAreValidated() = runTest {
        val bad = registry().invoke("perform_gesture", """{"gesture":"pinch","x":100,"y":100}""", context)
        assertFalse(bad.ok)
        assertTrue(bad.error?.code == ToolErrorCode.INVALID_ARGUMENTS)

        val good = registry().invoke("perform_gesture", """{"gesture":"tap","x":100,"y":100}""", context)
        assertFalse(good.ok)
        assertTrue(good.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun gesturesAlwaysAskForApproval() {
        val tool = PerformGestureTool()

        assertTrue(tool.requiresApproval)
        assertTrue(tool.needsApproval(args("""{"gesture":"tap","x":1,"y":1}""")))
    }

    @Test
    fun screenToolsAskForAccessibility() {
        val tools = listOf(
            InspectScreenTool(),
            ClickElementTool(),
            TypeTextTool(),
            ScrollScreenTool(),
            CaptureScreenTool(),
            PerformGestureTool(),
        )

        assertTrue(tools.all { ToolPermission.ACCESSIBILITY in it.requiredPermissions })
        assertTrue(tools.map { it.name }.distinct().size == 6)
    }

    @Test
    fun appToolsValidateTheirArguments() = runTest {
        val badPackage = registry().invoke("open_app", """{"packageName":"not a package"}""", context)
        assertTrue(badPackage.error?.code == ToolErrorCode.INVALID_ARGUMENTS)

        val badUrl = registry().invoke("open_url", """{"url":"javascript:alert(1)"}""", context)
        assertTrue(badUrl.error?.code == ToolErrorCode.INVALID_ARGUMENTS)

        val goodUrl = registry().invoke("open_url", """{"url":"https://example.com"}""", context)
        assertTrue(goodUrl.error?.code == ToolErrorCode.PRECONDITION_FAILED)

        val list = registry().invoke("list_installed_apps", """{"page":0,"pageSize":10}""", context)
        assertTrue(list.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun shareFileNeedsTheFileEngine() = runTest {
        val result = registry().invoke(
            "share_file",
            """{"uri":"content://tree/document/a.txt"}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }
}
