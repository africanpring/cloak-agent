package com.cloak.agent.tools.app

import android.net.Uri
import com.cloak.agent.files.FileAccessGuard
import com.cloak.agent.phone.UrlValidator
import com.cloak.agent.tools.RiskLevel
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolPermission
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.fileEnvironmentOrNull
import com.cloak.agent.tools.objectSchema
import com.cloak.agent.tools.phoneEnvironmentOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * APP tools, phase 3. They use PackageManager and Intents only: no reflection
 * into other apps, no hidden APIs.
 */

class ListInstalledAppsTool : Tool {

    override val name: String = "list_installed_apps"

    override val description: String =
        "List installed apps that have a launcher icon, with package id, label and version. Paged."

    override val inputSchema: JsonObject = objectSchema {
        integer("page", "Page number, starting at 0.", required = false, minimum = 0)
        integer("pageSize", "Apps per page.", required = false, minimum = 1, maximum = 100)
        boolean("includeSystemApps", "Include apps that ship with the system image.", required = false)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.APP_CONTROL)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = context.phoneEnvironmentOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Phone control is not available in this context.",
            )

        val page = (arguments["page"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() }) ?: 0
        val pageSize = (arguments["pageSize"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() }) ?: 20
        val includeSystem = (arguments["includeSystemApps"] as? kotlinx.serialization.json.JsonPrimitive)
            ?.let { if (it.isString) null else it.content.toBooleanStrictOrNull() }
            ?: false

        return withContext(Dispatchers.IO) {
            val result = runCatching { env.apps.listLaunchable(page, pageSize, includeSystem) }
                .getOrElse {
                    return@withContext ToolResult.failure(
                        ToolErrorCode.EXECUTION_FAILED,
                        "The app list could not be read: ${it.message}",
                    )
                }

            ToolResult.success(
                buildJsonObject {
                    put("page", result.page)
                    put("pageSize", result.pageSize)
                    put("total", result.total)
                    put("hasMore", result.hasMore)
                    put(
                        "apps",
                        buildJsonArray {
                            result.apps.forEach { app ->
                                add(
                                    buildJsonObject {
                                        put("package", app.packageName)
                                        put("label", app.label)
                                        put("version", app.versionName)
                                        put("system", app.isSystem)
                                    },
                                )
                            }
                        },
                    )
                }.toString(),
            )
        }
    }
}

class OpenAppTool : Tool {

    override val name: String = "open_app"

    override val description: String = "Launch an installed app by package id."

    override val inputSchema: JsonObject = objectSchema {
        string("packageName", "Package id, for example com.example.notes.", minLength = 3, maxLength = 200)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.APP_CONTROL)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val packageName = (arguments["packageName"] as? kotlinx.serialization.json.JsonPrimitive)
            ?.content.orEmpty().trim()

        if (!PACKAGE_PATTERN.matches(packageName)) {
            return ToolResult.failure(
                ToolErrorCode.INVALID_ARGUMENTS,
                "\"$packageName\" is not a valid package id.",
            )
        }

        val env = context.phoneEnvironmentOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Phone control is not available in this context.",
            )

        return withContext(Dispatchers.IO) {
            if (!env.apps.isInstalled(packageName)) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.APP_NOT_FOUND,
                    "No app with package id \"$packageName\" is installed.",
                )
            }
            if (!env.apps.launch(packageName)) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.APP_NOT_FOUND,
                    "\"$packageName\" has no launchable screen.",
                )
            }
            ToolResult.success(
                buildJsonObject {
                    put("launched", packageName)
                    put("label", env.apps.labelOf(packageName))
                }.toString(),
            )
        }
    }

    private companion object {
        val PACKAGE_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    }
}

class OpenUrlTool : Tool {

    override val name: String = "open_url"

    override val description: String = "Open an http or https link in the default browser."

    override val inputSchema: JsonObject = objectSchema {
        string("url", "Absolute http or https URL.", minLength = 8, maxLength = 2048)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.APP_CONTROL)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val raw = (arguments["url"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val url = UrlValidator.validate(raw)
            ?: return ToolResult.failure(
                ToolErrorCode.INVALID_ARGUMENTS,
                "Only http and https links are allowed.",
            )

        val env = context.phoneEnvironmentOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Phone control is not available in this context.",
            )

        return withContext(Dispatchers.IO) {
            if (!env.apps.openUrl(url)) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.APP_NOT_FOUND,
                    "No browser accepted the link.",
                )
            }
            ToolResult.success(buildJsonObject { put("opened", url) }.toString())
        }
    }
}

class ShareFileTool : Tool {

    override val name: String = "share_file"

    override val description: String =
        "Send a file from a granted folder to another app through the system share sheet. The user picks the target app. This needs approval."

    override val inputSchema: JsonObject = objectSchema {
        string("uri", "Content URI of the file to share.", minLength = 1)
        string("mimeType", "MIME type of the file.", required = false, maxLength = 100)
        string("text", "Optional text to send with the file.", required = false, maxLength = 500)
    }

    override val requiredPermissions: Set<ToolPermission> =
        setOf(ToolPermission.SHARING, ToolPermission.FILES_READ)

    override val risk: RiskLevel = RiskLevel.HIGH

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val fileEnv = context.fileEnvironmentOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "The file engine is not available in this context.",
            )
        val phoneEnv = context.phoneEnvironmentOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Phone control is not available in this context.",
            )

        val uriString = (arguments["uri"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val mimeType = (arguments["mimeType"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        val text = (arguments["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content

        return withContext(Dispatchers.IO) {
            val decision = fileEnv.guard.check(uriString, requireWrite = false)
            if (decision is FileAccessGuard.Decision.Denied) {
                val code = when (decision.error) {
                    com.cloak.agent.files.FileError.PERMISSION_DENIED -> ToolErrorCode.PERMISSION_DENIED
                    com.cloak.agent.files.FileError.OUTSIDE_GRANTED_TREE -> ToolErrorCode.OUTSIDE_GRANTED_TREE
                    com.cloak.agent.files.FileError.FILE_NOT_FOUND -> ToolErrorCode.FILE_NOT_FOUND
                    else -> ToolErrorCode.IO_ERROR
                }
                return@withContext ToolResult.failure(code, decision.message)
            }

            val shared = phoneEnv.sharing.share(Uri.parse(uriString), mimeType, text)
            shared.fold(
                onSuccess = { result ->
                    ToolResult.success(
                        buildJsonObject {
                            put("sharedUri", result.contentUri)
                            put("cachedFile", result.cachedFile)
                            put("bytes", result.bytes)
                            put("note", "The user picks the app in the share sheet.")
                        }.toString(),
                    )
                },
                onFailure = { error ->
                    ToolResult.failure(
                        ToolErrorCode.IO_ERROR,
                        "Sharing failed: ${error.message}",
                    )
                },
            )
        }
    }
}
