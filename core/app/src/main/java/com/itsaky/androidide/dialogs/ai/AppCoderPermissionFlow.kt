package com.itsaky.androidide.dialogs.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

enum class StartupPermissionStep(
    val id: String,
    val isRequired: Boolean
) {
    NOTIFICATIONS(id = "notifications", isRequired = false),
    INSTALL_APKS(id = "install_apks", isRequired = true),
    STORAGE(id = "storage", isRequired = true)
}

data class PermissionSnapshot(
    val sdkInt: Int,
    val hasStorage: Boolean,
    val hasInstallUnknownApps: Boolean,
    val hasNotifications: Boolean,
    val hasOverlay: Boolean = false
) {
    fun hasAllRequiredPermissions(): Boolean {
        val installOk = sdkInt < Build.VERSION_CODES.O || hasInstallUnknownApps
        return hasStorage && installOk
    }

    fun hasAllPermissionsIncludingOptional(): Boolean {
        val notificationsOk = sdkInt < Build.VERSION_CODES.TIRAMISU || hasNotifications
        return hasAllRequiredPermissions() && notificationsOk
    }
}

object StartupPermissionPlanner {

    /**
     * All permissions (2 required + 1 optional 1-tap Notifications) are handled directly
     * from the unified checklist on PermissionsFragment — no unsolicited popups on startup.
     */
    @Suppress("UNUSED_PARAMETER")
    fun nextStep(
        snapshot: PermissionSnapshot,
        dismissedOptional: Set<String>
    ): StartupPermissionStep? = null

    fun captureSnapshot(context: Context): PermissionSnapshot {
        val hasStorage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
        val hasInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else true
        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        val hasOverlay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        } else true

        return PermissionSnapshot(
            sdkInt = Build.VERSION.SDK_INT,
            hasStorage = hasStorage,
            hasInstallUnknownApps = hasInstall,
            hasNotifications = hasNotifications,
            hasOverlay = hasOverlay
        )
    }
}

class AppCoderPermissionFlow(
    private val activity: AppCompatActivity,
    private val settings: AppCoderSettingsStore,
    private val runtimePermissionLauncher: ActivityResultLauncher<String>,
    private val onStateChanged: () -> Unit
) {
    private var waitingForRuntimeCallback = false

    val isPromptInProgress: Boolean
        get() = waitingForRuntimeCallback

    fun dismissedOptionalIds(): Set<String> {
        return StartupPermissionStep.entries
            .filter { !it.isRequired && settings.isPermissionPrompted(it.id) }
            .map { it.id }
            .toSet()
    }

    fun onRuntimePermissionResult() {
        waitingForRuntimeCallback = false
        settings.markPermissionPrompted(StartupPermissionStep.NOTIFICATIONS.id)
        onStateChanged()
    }

    fun promptStep(step: StartupPermissionStep) {
        if (activity.isFinishing || activity.isDestroyed || isPromptInProgress) return
        if (step == StartupPermissionStep.NOTIFICATIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            waitingForRuntimeCallback = true
            runtimePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}