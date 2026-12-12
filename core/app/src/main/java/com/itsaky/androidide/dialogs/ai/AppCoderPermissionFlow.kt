package com.itsaky.androidide.dialogs.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

enum class StartupPermissionStep(
    val id: String,
    val title: String,
    val body: String,
    val isRuntimeDialog: Boolean,
    val isRequired: Boolean
) {
    STORAGE(
        id = "storage",
        title = "Allow Project Storage Access",
        body = "Final required permission so AppCoder can create and build your projects.\n\nTap 'Open Setting', switch the toggle ON, then press Back — AppCoder will start the toolchain setup automatically.",
        isRuntimeDialog = false,
        isRequired = true
    ),
    INSTALL_APKS(
        id = "install_apks",
        title = "Allow Installing Your Built Apps",
        body = "Required so AppCoder can install the Android apps it builds onto your phone.\n\nTap 'Open Setting', switch 'Allow from this source' ON, then press Back.",
        isRuntimeDialog = false,
        isRequired = true
    ),
    NOTIFICATIONS(
        id = "notifications",
        title = "Allow Build & Crash Notifications",
        body = "Lets AppCoder notify you when a background build finishes or a generated app crashes.",
        isRuntimeDialog = true,
        isRequired = false
    ),
    OVERLAY(
        id = "overlay",
        title = "Allow Install Popup Over Other Apps (Optional)",
        body = "Optional: lets completed background builds pop up the installer immediately even if you switched to another app.\n\nTap 'Open Setting' to enable, or 'Skip' if you prefer a notification instead.",
        isRuntimeDialog = false,
        isRequired = false
    )
}

data class PermissionSnapshot(
    val sdkInt: Int,
    val hasStorage: Boolean,
    val hasInstallUnknownApps: Boolean,
    val hasNotifications: Boolean,
    val hasOverlay: Boolean
) {
    fun hasAllRequiredPermissions(): Boolean {
        val installOk = sdkInt < Build.VERSION_CODES.O || hasInstallUnknownApps
        return hasStorage && installOk
    }
}

object StartupPermissionPlanner {

    fun nextStep(
        snapshot: PermissionSnapshot,
        dismissedOptional: Set<String>
    ): StartupPermissionStep? {
        if (snapshot.sdkInt >= Build.VERSION_CODES.TIRAMISU &&
            !snapshot.hasNotifications &&
            StartupPermissionStep.NOTIFICATIONS.id !in dismissedOptional
        ) {
            return StartupPermissionStep.NOTIFICATIONS
        }
        if (snapshot.sdkInt >= Build.VERSION_CODES.M &&
            !snapshot.hasOverlay &&
            StartupPermissionStep.OVERLAY.id !in dismissedOptional
        ) {
            return StartupPermissionStep.OVERLAY
        }
        // Required permissions are NEVER skipped by dismissedOptional
        if (snapshot.sdkInt >= Build.VERSION_CODES.O && !snapshot.hasInstallUnknownApps) {
            return StartupPermissionStep.INSTALL_APKS
        }
        if (!snapshot.hasStorage) {
            return StartupPermissionStep.STORAGE
        }
        return null
    }

    fun stepIndexAndTotal(snapshot: PermissionSnapshot, step: StartupPermissionStep): Pair<Int, Int> {
        val applicable = buildList {
            if (snapshot.sdkInt >= Build.VERSION_CODES.TIRAMISU) add(StartupPermissionStep.NOTIFICATIONS)
            if (snapshot.sdkInt >= Build.VERSION_CODES.M) add(StartupPermissionStep.OVERLAY)
            if (snapshot.sdkInt >= Build.VERSION_CODES.O) add(StartupPermissionStep.INSTALL_APKS)
            add(StartupPermissionStep.STORAGE)
        }
        val index = (applicable.indexOf(step) + 1).coerceAtLeast(1)
        return index to applicable.size
    }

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
    private var activeDialog: AlertDialog? = null
    private var activeRuntimeStep: StartupPermissionStep? = null
    private var waitingForRuntimeCallback = false
    private var waitingForSettingsReturn = false

    var userPausedRequiredPrompt: Boolean = false
        private set

    val isPromptInProgress: Boolean
        get() = waitingForRuntimeCallback || waitingForSettingsReturn || activeDialog?.isShowing == true

    fun dismissedOptionalIds(): Set<String> {
        return StartupPermissionStep.entries
            .filter { !it.isRequired && settings.isPermissionPrompted(it.id) }
            .map { it.id }
            .toSet()
    }

    fun onActivityResumed() {
        waitingForSettingsReturn = false
    }

    fun onRuntimePermissionResult(isGranted: Boolean) {
        val finishedStep = activeRuntimeStep
        activeRuntimeStep = null
        waitingForRuntimeCallback = false

        if (finishedStep != null) {
            if (!finishedStep.isRequired) {
                settings.markPermissionPrompted(finishedStep.id)
            } else if (!isGranted) {
                userPausedRequiredPrompt = true
            }
        }
        onStateChanged()
    }

    fun dismiss() {
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
        waitingForSettingsReturn = false
    }

    fun promptStep(step: StartupPermissionStep, snapshot: PermissionSnapshot) {
        if (activity.isFinishing || activity.isDestroyed || isPromptInProgress) return

        // Direct 1-tap system dialog for runtime permissions (mark dismissed ONLY after callback)
        if (step == StartupPermissionStep.NOTIFICATIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activeRuntimeStep = step
            waitingForRuntimeCallback = true
            runtimePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (step == StartupPermissionStep.STORAGE && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            activeRuntimeStep = step
            waitingForRuntimeCallback = true
            runtimePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }

        val (stepNum, total) = StartupPermissionPlanner.stepIndexAndTotal(snapshot, step)
        val negativeLabel = if (step.isRequired) "Not Now" else "Skip"

        activeDialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Setup Permission ($stepNum/$total): ${step.title}")
            .setMessage(step.body)
            .setCancelable(false)
            .setPositiveButton("Open Setting") { dialog, _ ->
                dialog.dismiss()
                activeDialog = null
                if (!step.isRequired) {
                    settings.markPermissionPrompted(step.id)
                }
                waitingForSettingsReturn = true
                if (!openDirectSettingsScreen(step)) {
                    waitingForSettingsReturn = false
                    if (step.isRequired) {
                        userPausedRequiredPrompt = true
                    }
                    onStateChanged()
                }
            }
            .setNegativeButton(negativeLabel) { dialog, _ ->
                dialog.dismiss()
                activeDialog = null
                if (step.isRequired) {
                    userPausedRequiredPrompt = true
                } else {
                    settings.markPermissionPrompted(step.id)
                }
                onStateChanged()
            }
            .show()
    }

    private fun openDirectSettingsScreen(step: StartupPermissionStep): Boolean {
        val pkgUri = Uri.parse("package:${activity.packageName}")
        val primaryIntent: Intent? = when (step) {
            StartupPermissionStep.STORAGE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
            } else null
            StartupPermissionStep.INSTALL_APKS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri)
            } else null
            StartupPermissionStep.OVERLAY -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
            } else null
            StartupPermissionStep.NOTIFICATIONS -> null
        }

        val fallbackIntent = when (step) {
            StartupPermissionStep.STORAGE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            } else null
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        }

        val launched = primaryIntent?.let { runCatching { activity.startActivity(it); true }.getOrDefault(false) } ?: false
        if (launched) return true
        return fallbackIntent?.let { runCatching { activity.startActivity(it); true }.getOrDefault(false) } ?: false
    }
}