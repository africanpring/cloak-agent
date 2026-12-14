package com.cloak.agent.tools.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.androidContextOrNull
import com.cloak.agent.tools.emptySchema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Read-only device facts: model, Android version, CPU, RAM and screen.
 * RAM is read to let phase 4 refuse a model that does not fit.
 */
class DeviceInformationTool : Tool {

    override val name: String = "get_device_information"

    override val description: String =
        "Read the device manufacturer, model, Android version, security patch, CPU architecture, total and free RAM, and screen size. Read-only."

    override val inputSchema: JsonObject = emptySchema()

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val androidContext = context.androidContextOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Device information needs an Android context",
            )

        return try {
            val activityManager = androidContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memoryInfo = ActivityManager.MemoryInfo()
            activityManager?.getMemoryInfo(memoryInfo)
            val metrics = androidContext.resources.displayMetrics

            val data = buildJsonObject {
                put("manufacturer", Build.MANUFACTURER)
                put("brand", Build.BRAND)
                put("model", Build.MODEL)
                put("device", Build.DEVICE)
                put("hardware", Build.HARDWARE)
                put("androidRelease", Build.VERSION.RELEASE)
                put("sdkInt", Build.VERSION.SDK_INT)
                put("securityPatch", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Build.VERSION.SECURITY_PATCH else "unknown")
                put("supportedAbis", Build.SUPPORTED_ABIS.joinToString(","))
                put("cpuCores", Runtime.getRuntime().availableProcessors())
                put("totalRamBytes", if (activityManager != null) memoryInfo.totalMem else null)
                put("availableRamBytes", if (activityManager != null) memoryInfo.availMem else null)
                put("lowMemory", activityManager?.isLowRamDevice)
                put("screenWidthPx", metrics.widthPixels)
                put("screenHeightPx", metrics.heightPixels)
                put("screenDensityDpi", metrics.densityDpi)
                put("isEmulator", isProbablyEmulator())
            }

            ToolResult.success(data.toString())
        } catch (error: Exception) {
            ToolResult.failure(
                ToolErrorCode.EXECUTION_FAILED,
                "Could not read device information: ${error.message}",
            )
        }
    }

    private fun isProbablyEmulator(): Boolean =
        Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.lowercase().contains("vbox") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.PRODUCT.contains("sdk")
}
