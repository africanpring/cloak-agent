package com.cloak.agent.di

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.cloak.agent.tools.PermissionGate
import com.cloak.agent.tools.ToolPermission

/** One row for the Permissions screen. */
data class PermissionStatus(
    val permission: ToolPermission,
    val granted: Boolean,
    val detail: String,
)

/**
 * Maps app-level tool permissions to real Android state. Nothing here can grant
 * a permission: it only reports what the user already allowed.
 */
class AndroidPermissionGate(private val context: Context) : PermissionGate {

    override fun isGranted(permission: ToolPermission): Boolean = when (permission) {
        ToolPermission.FILES_READ -> hasStorageRead() || hasPersistedGrant(write = false)
        ToolPermission.FILES_WRITE -> hasPersistedGrant(write = true)
        ToolPermission.ACCESSIBILITY -> isAccessibilityEnabled()
        // takeScreenshot comes from the accessibility service, not from MediaProjection.
        ToolPermission.SCREEN_CAPTURE -> isAccessibilityEnabled()
        ToolPermission.APP_CONTROL -> true
        ToolPermission.SHARING -> true
        ToolPermission.MEMORY -> true
    }

    fun statuses(): List<PermissionStatus> = listOf(
        PermissionStatus(
            permission = ToolPermission.FILES_READ,
            granted = isGranted(ToolPermission.FILES_READ),
            detail = if (hasPersistedGrant(write = false)) {
                "A folder grant is active."
            } else {
                "Pick a folder in the Permissions screen. Phase 2 adds the folder picker."
            },
        ),
        PermissionStatus(
            permission = ToolPermission.FILES_WRITE,
            granted = isGranted(ToolPermission.FILES_WRITE),
            detail = "Needs a folder grant with write access. Phase 2 adds it.",
        ),
        PermissionStatus(
            permission = ToolPermission.ACCESSIBILITY,
            granted = isAccessibilityEnabled(),
            detail = "Used to read and control the screen. The service arrives in phase 3.",
        ),
        PermissionStatus(
            permission = ToolPermission.SCREEN_CAPTURE,
            granted = isAccessibilityEnabled(),
            detail = "Screenshots use the accessibility service (Android 11 or newer). " +
                "Images stay in app cache.",
        ),
        PermissionStatus(
            permission = ToolPermission.APP_CONTROL,
            granted = true,
            detail = "Opening apps and links needs no runtime permission.",
        ),
        PermissionStatus(
            permission = ToolPermission.SHARING,
            granted = true,
            detail = "Sharing opens the system share sheet. You pick the target app.",
        ),
        PermissionStatus(
            permission = ToolPermission.MEMORY,
            granted = true,
            detail = "Local memory stays in this app's private database.",
        ),
    )

    private fun hasStorageRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasPersistedGrant(write: Boolean): Boolean = runCatching {
        context.contentResolver.persistedUriPermissions.any { grant ->
            if (write) grant.isWritePermission else grant.isReadPermission
        }
    }.getOrDefault(false)

    private fun isAccessibilityEnabled(): Boolean = runCatching {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        enabled.split(':').any { it.startsWith(context.packageName) }
    }.getOrDefault(false)
}
