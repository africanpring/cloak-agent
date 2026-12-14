package com.cloak.agent.tools.device

import android.os.StatFs
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.androidContextOrNull
import com.cloak.agent.tools.emptySchema
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Read-only free-space report for the data partition and the app's own folders.
 * StatFs gives byte counts without reading files, so this stays cheap.
 */
class StorageStatusTool : Tool {

    override val name: String = "get_storage_status"

    override val description: String =
        "Report total, free and available space on internal storage, plus the size of the app's own folders. Read-only."

    override val inputSchema: JsonObject = emptySchema()

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val androidContext = context.androidContextOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Storage information needs an Android context",
            )

        return try {
            val internal = StatFs(androidContext.filesDir.absolutePath)
            val externalDir = androidContext.getExternalFilesDir(null)

            val data = buildJsonObject {
                put("internalTotalBytes", internal.totalBytes)
                put("internalFreeBytes", internal.freeBytes)
                put("internalAvailableBytes", internal.availableBytes)
                put("internalBlockSize", internal.blockSizeLong)
                put("appFilesBytes", directorySize(androidContext.filesDir))
                put("appCacheBytes", directorySize(androidContext.cacheDir))
                put("appExternalFilesBytes", externalDir?.let { directorySize(it) })
                put("externalStorageAvailable", externalDir != null)
                put("appSpecificFilesPath", androidContext.filesDir.absolutePath)
            }

            ToolResult.success(data.toString())
        } catch (error: Exception) {
            ToolResult.failure(
                ToolErrorCode.EXECUTION_FAILED,
                "Could not read storage statistics: ${error.message}",
            )
        }
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }
}
