package com.cloak.agent.tools.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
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
 * Read-only battery information. No permission is needed: ACTION_BATTERY_CHANGED
 * is a sticky broadcast that any app may read.
 */
class BatteryStatusTool : Tool {

    override val name: String = "get_battery_status"

    override val description: String =
        "Read battery level as a percentage, charging state, power source, temperature and health. Read-only."

    override val inputSchema: JsonObject = emptySchema()

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val androidContext = context.androidContextOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Battery information needs an Android context",
            )

        val batteryManager = androidContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "BatteryManager is not available on this device",
            )

        val sticky = runCatching {
            androidContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = when {
            level >= 0 && scale > 0 -> (level * 100) / scale
            else -> batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        }
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val temperatureTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val voltageMv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val health = sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1

        val data = buildJsonObject {
            put("levelPercent", percent)
            put("status", batteryStatusName(status))
            put("isCharging", status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                batteryManager.isCharging)
            put("powerSource", powerSourceName(plugged))
            put("temperatureCelsius", if (temperatureTenths >= 0) temperatureTenths / 10.0 else null)
            put("voltageMillivolts", if (voltageMv >= 0) voltageMv else null)
            put("health", batteryHealthName(health))
        }

        return ToolResult.success(data.toString())
    }

    private fun batteryStatusName(status: Int): String = when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
        BatteryManager.BATTERY_STATUS_FULL -> "full"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not_charging"
        else -> "unknown"
    }

    private fun powerSourceName(plugged: Int): String = when (plugged) {
        BatteryManager.BATTERY_PLUGGED_AC -> "ac"
        BatteryManager.BATTERY_PLUGGED_USB -> "usb"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
        else -> "battery"
    }

    private fun batteryHealthName(health: Int): String = when (health) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "good"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
        BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over_voltage"
        BatteryManager.BATTERY_HEALTH_COLD -> "cold"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failure"
        else -> "unknown"
    }
}
