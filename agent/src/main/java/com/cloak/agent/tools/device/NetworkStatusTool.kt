package com.cloak.agent.tools.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
 * Read-only connectivity report. The agent needs it to tell the user when
 * offline mode is forced or when a model download is impossible.
 *
 * Uses ACCESS_NETWORK_STATE (a normal permission, granted at install).
 */
class NetworkStatusTool : Tool {

    override val name: String = "get_network_status"

    override val description: String =
        "Report whether the phone is online, the transport type (Wi-Fi, cellular, ethernet, VPN), metered state and link speed. Read-only."

    override val inputSchema: JsonObject = emptySchema()

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val androidContext = context.androidContextOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Network status needs an Android context",
            )

        val connectivityManager =
            androidContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return ToolResult.failure(
                    ToolErrorCode.PRECONDITION_FAILED,
                    "ConnectivityManager is not available on this device",
                )

        return try {
            val network = connectivityManager.activeNetwork
            val capabilities = network?.let { connectivityManager.getNetworkCapabilities(it) }

            val transports = buildList {
                if (capabilities != null) {
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("wifi")
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("cellular")
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("vpn")
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) add("bluetooth")
                }
            }

            val data = buildJsonObject {
                put("connected", network != null && capabilities != null)
                put("transport", transports.firstOrNull() ?: "none")
                put("transports", transports.joinToString(","))
                put("internetCapable", capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: false)
                put("validated", capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false)
                put("metered", connectivityManager.isActiveNetworkMetered)
                put("downstreamKbps", capabilities?.linkDownstreamBandwidthKbps)
                put("upstreamKbps", capabilities?.linkUpstreamBandwidthKbps)
            }

            ToolResult.success(data.toString())
        } catch (error: Exception) {
            ToolResult.failure(
                ToolErrorCode.EXECUTION_FAILED,
                "Could not read network status: ${error.message}",
            )
        }
    }
}
