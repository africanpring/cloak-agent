package com.cloak.agent.tools.file

import com.cloak.agent.tools.PermissionGate
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolRegistry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * These tests use a plain ToolContext, so the file engine is absent on purpose:
 * they prove that schema validation and name safety run before any Android call.
 */
class FileToolsTest {

    private val context = ToolContext()

    private fun registry(): ToolRegistry = ToolRegistry(PermissionGate.ALLOW_ALL).apply {
        register(SearchFilesTool())
        register(ReadFileTool())
        register(CreateFileTool())
        register(RenameFileTool())
        register(MoveFileTool())
        register(CopyFileTool())
        register(DeleteFileTool())
        register(GetFileMetadataTool())
    }

    private fun args(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun searchFilesRejectsUnknownArgument() = runTest {
        val result = registry().invoke("search_files", """{"query":"pdf","oops":1}""", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun searchFilesAcceptsFiltersButNeedsTheFileEngine() = runTest {
        val result = registry().invoke(
            "search_files",
            """{"query":"report","extension":"pdf","minSizeBytes":1,"page":0,"pageSize":10}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun readFileRequiresAUri() = runTest {
        val result = registry().invoke("read_file", "{}", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun readFileValidatesBeforeTheEngine() = runTest {
        val result = registry().invoke("read_file", """{"uri":"content://tree/document/a.txt"}""", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun createFileRejectsDotDotName() = runTest {
        val result = registry().invoke(
            "create_file",
            """{"folderUri":"content://tree/document/root","name":"../evil.txt","content":"x"}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.OUTSIDE_GRANTED_TREE)
    }

    @Test
    fun createFileRejectsNameWithSeparator() = runTest {
        val result = registry().invoke(
            "create_file",
            """{"folderUri":"content://tree/document/root","name":"sub/file.txt"}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.OUTSIDE_GRANTED_TREE)
    }

    @Test
    fun createFileAcceptsAPlainNameThenNeedsTheEngine() = runTest {
        val result = registry().invoke(
            "create_file",
            """{"folderUri":"content://tree/document/root","name":"notes.txt","content":"hello"}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun createFileOverwriteNeedsApprovalButANewFileDoesNot() {
        val tool = CreateFileTool()

        assertTrue(tool.needsApproval(args("""{"folderUri":"u","name":"a.txt","overwrite":true}""")))
        assertFalse(tool.needsApproval(args("""{"folderUri":"u","name":"a.txt","overwrite":false}""")))
        assertFalse(tool.needsApproval(args("""{"folderUri":"u","name":"a.txt"}""")))
    }

    @Test
    fun deleteFileAlwaysNeedsApproval() {
        val tool = DeleteFileTool()

        assertTrue(tool.requiresApproval)
        assertTrue(tool.needsApproval(args("""{"uri":"content://tree/document/a.txt"}""")))
    }

    @Test
    fun deleteFileRejectsAMissingUri() = runTest {
        val result = registry().invoke("delete_file", "{}", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun renameFileRejectsDotDotName() = runTest {
        val result = registry().invoke(
            "rename_file",
            """{"uri":"content://tree/document/a.txt","newName":"../../escape.txt"}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.OUTSIDE_GRANTED_TREE)
    }

    @Test
    fun moveFileRequiresBothUris() = runTest {
        val missing = registry().invoke("move_file", """{"sourceUri":"content://tree/document/a.txt"}""", context)
        assertFalse(missing.ok)
        assertTrue(missing.error?.code == ToolErrorCode.INVALID_ARGUMENTS)

        val valid = registry().invoke(
            "move_file",
            """{"sourceUri":"content://tree/document/a.txt","destinationFolderUri":"content://tree/document/b"}""",
            context,
        )
        assertFalse(valid.ok)
        assertTrue(valid.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun copyFileRequiresBothUris() = runTest {
        val result = registry().invoke("copy_file", """{"sourceUri":"content://tree/document/a.txt"}""", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun metadataRequiresAUri() = runTest {
        val result = registry().invoke("get_file_metadata", "{}", context)

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.INVALID_ARGUMENTS)
    }

    @Test
    fun metadataValidatesBeforeTheEngine() = runTest {
        val result = registry().invoke(
            "get_file_metadata",
            """{"uri":"content://tree/document/a.txt"}""",
            context,
        )

        assertFalse(result.ok)
        assertTrue(result.error?.code == ToolErrorCode.PRECONDITION_FAILED)
    }

    @Test
    fun fileToolsAskForFilePermissions() {
        val fileTools = listOf(
            SearchFilesTool(),
            ReadFileTool(),
            CreateFileTool(),
            RenameFileTool(),
            MoveFileTool(),
            CopyFileTool(),
            DeleteFileTool(),
            GetFileMetadataTool(),
        )

        assertTrue(fileTools.all { it.requiredPermissions.isNotEmpty() })
        assertTrue(fileTools.all { it.description.isNotBlank() })
        assertTrue(fileTools.map { it.name }.distinct().size == 8)
    }

    @Test
    fun writeToolsAreDeniedWithoutTheWriteGrant() = runTest {
        val registry = ToolRegistry(PermissionGate.DENY_ALL).apply {
            register(CreateFileTool())
            register(DeleteFileTool())
        }

        val create = registry.invoke(
            "create_file",
            """{"folderUri":"content://tree/document/root","name":"a.txt"}""",
            context,
        )
        assertTrue(create.error?.code == ToolErrorCode.PERMISSION_DENIED)

        val delete = registry.invoke(
            "delete_file",
            """{"uri":"content://tree/document/a.txt"}""",
            context,
        )
        assertTrue(delete.error?.code == ToolErrorCode.PERMISSION_DENIED)
    }
}
