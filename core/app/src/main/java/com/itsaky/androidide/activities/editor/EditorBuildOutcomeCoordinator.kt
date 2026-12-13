package com.itsaky.androidide.activities.editor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.itsaky.androidide.R
import com.itsaky.androidide.dialogs.AutoFixStateManager
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.ProjectFileUtils
import com.itsaky.androidide.dialogs.ai.ApkShareHelper
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.BrowserAiBridge
import com.itsaky.androidide.dialogs.ai.ExecutionMode
import com.itsaky.androidide.dialogs.ai.HintKey
import com.itsaky.androidide.projects.android.AndroidModule
import com.itsaky.androidide.projects.internal.ProjectManagerImpl
import com.itsaky.androidide.utils.DialogUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class EditorBuildOutcomeCoordinator(
    private val activity: AppCompatActivity,
    private val onCollapseExpandedSplitPanel: () -> Unit,
    private val onUpdateAutoFixIndicator: () -> Unit,
    private val onLaunchAiActivity: (Intent) -> Unit
) {

    companion object {
        private const val TAG = "EditorBuildOutcome"
        private const val BUILD_READY_CHANNEL_ID = "appcoder_build_ready_install"
        private const val BUILD_READY_NOTIFICATION_ID = 4401
    }

    suspend fun findLatestApk(): File? = withContext(Dispatchers.IO) {
        val projectManager = ProjectManagerImpl.getInstance()
        val projectDir = try { projectManager.projectDir } catch (_: Exception) { null } ?: return@withContext null

        val workspace = projectManager.getWorkspace()
        val appModules = workspace?.getSubProjects()
            ?.filterIsInstance<AndroidModule>()
            ?.filter { it.isApplication }

        if (appModules.isNullOrEmpty()) {
            return@withContext searchInDirectory(File(projectDir, "app/build/outputs/apk"))
        }

        for (module in appModules) {
            val foundApk = searchInDirectory(File(module.projectDir, "build/outputs/apk"))
            if (foundApk != null) return@withContext foundApk
        }
        null
    }

    private fun searchInDirectory(directory: File): File? {
        if (!directory.exists() || !directory.isDirectory) return null
        val apks = directory.walk().filter { it.isFile && it.name.endsWith(".apk") }.toList()
        return apks.filter { it.name.contains("debug", ignoreCase = true) }
            .maxByOrNull { it.lastModified() }
            ?: apks.maxByOrNull { it.lastModified() }
    }

    fun showBuildReadyInstallNotification(apkFile: File, alreadyTriggeredOverlay: Boolean) {
        try {
            val nm = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    BUILD_READY_CHANNEL_ID,
                    "AppCoder Build Ready",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Shows an instant install popup when a background build finishes."
                    enableVibration(true)
                }
                nm.createNotificationChannel(channel)
            }

            val appLabel = try {
                ProjectManagerImpl.getInstance().projectDir.name.substringBeforeLast("_v")
            } catch (_: Throwable) {
                apkFile.nameWithoutExtension
            }

            val tapIntent = Intent(activity, activity::class.java).apply {
                putExtra(EditorHandlerActivity.EXTRA_INSTALL_PENDING_APK, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            val pendingIntent = PendingIntent.getActivity(
                activity,
                BUILD_READY_NOTIFICATION_ID,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val contentText = if (alreadyTriggeredOverlay) {
                "Installationsfenster geöffnet — hier tippen, falls es geschlossen wurde."
            } else {
                "Build fertig! Tippen zum sofortigen Installieren (kein neuer Build nötig)."
            }

            val notification = NotificationCompat.Builder(activity, BUILD_READY_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("✅ $appLabel bereit zum Installieren")
                .setContentText(contentText)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(BUILD_READY_NOTIFICATION_ID, notification)
        } catch (e: Throwable) {
            Log.w(TAG, "Could not show build-ready notification: ${e.message}")
        }
    }

    fun cancelBuildReadyInstallNotification() {
        runCatching {
            val nm = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(BUILD_READY_NOTIFICATION_ID)
        }
    }

    fun handleShareableApkReady(exportAppName: String?, exportVersionKey: String?) {
        val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Exception) { null }
        val appName = exportAppName ?: projectDir?.name?.substringBeforeLast("_v") ?: "AppCoderApp"

        activity.lifecycleScope.launch {
            val apkFile = findLatestApk()
            if (apkFile == null) {
                Toast.makeText(activity, "Build succeeded, but no APK file was found.", Toast.LENGTH_LONG).show()
                return@launch
            }

            val cachedApk = withContext(Dispatchers.IO) {
                val saved = ApkShareHelper.cacheShareableApk(
                    builtApk = apkFile,
                    projectsBaseDir = projectDir?.parentFile,
                    appName = appName,
                    versionKey = exportVersionKey
                )
                val settings = AppCoderSettingsStore(activity)
                if (settings.devBuildEnabled && projectDir != null) {
                    ProjectFileUtils.configureDevBridgeInProject(
                        projectDir = projectDir,
                        projectName = appName,
                        enableDevBridge = true,
                        logAppender = {}
                    )
                }
                saved
            }

            ApkShareHelper.showShareReadyDialog(
                context = activity,
                apkFile = cachedApk,
                appName = appName,
                versionKey = exportVersionKey
            )
        }
    }

    fun showPostBuildShareOffer(
        rootView: View,
        verifiedVersionKey: String?,
        onStartCleanApkBuild: (appName: String, versionKey: String?) -> Unit
    ) {
        val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Exception) { null } ?: return
        val appName = projectDir.name.substringBeforeLast("_v")

        Handler(Looper.getMainLooper()).postDelayed({
            if (activity.isFinishing || activity.isDestroyed) return@postDelayed
            Snackbar.make(
                rootView,
                "Build succeeded (${verifiedVersionKey ?: "ready"}). Need a clean APK for a friend?",
                10_000
            )
                .setAction("📤 Share Clean APK") {
                    activity.lifecycleScope.launch(Dispatchers.IO) {
                        ProjectFileUtils.configureDevBridgeInProject(
                            projectDir = projectDir,
                            projectName = appName,
                            enableDevBridge = false,
                            logAppender = {}
                        )
                        BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(activity, "Building clean APK without Dev Tools...", Toast.LENGTH_SHORT).show()
                            onStartCleanApkBuild(appName, verifiedVersionKey)
                        }
                    }
                }
                .show()
        }, 1200L)
    }

    fun showManualBuildFailedDialog(
        capturedLog: String,
        currentProjectName: String?,
        projectsBaseDirPath: String?
    ) {
        val cleanError = ProjectFileUtils
            .extractRelevantCompilerErrors(capturedLog)
            .ifBlank { capturedLog.ifBlank { activity.getString(R.string.build_log_empty) } }

        val appNameForStore = currentProjectName ?: "AppCoder"
        val settings = AppCoderSettingsStore(activity)
        settings.lastAppName = appNameForStore
        settings.markTempFailedVersion(appNameForStore, cleanError)
        val isBrowserMode = settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION

        activity.runOnUiThread {
            onCollapseExpandedSplitPanel()

            if (isBrowserMode) {
                showBrowserModeBuildFailedDialog(
                    settings = settings,
                    appNameForStore = appNameForStore,
                    currentProjectName = currentProjectName,
                    projectsBaseDirPath = projectsBaseDirPath,
                    cleanError = cleanError
                )
            } else {
                DialogUtils.newMaterialDialogBuilder(activity)
                    .setTitle(activity.getString(R.string.title_build_failed))
                    .setMessage(cleanError)
                    .setPositiveButton(activity.getString(R.string.action_retry_build_with_ai)) { d, _ ->
                        d.dismiss()
                        AutoFixStateManager.disableAutoFixMode()
                        onUpdateAutoFixIndicator()
                        if (currentProjectName != null && projectsBaseDirPath != null) {
                            val intent = FileEditorActivity.newIntent(activity, projectsBaseDirPath).apply {
                                putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                                putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, cleanError)
                                putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
                            }
                            onLaunchAiActivity(intent)
                        } else {
                            Toast.makeText(activity, activity.getString(R.string.msg_cannot_open_ai_editor_project_details_missing), Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNeutralButton("Copy Error") { _, _ ->
                        BrowserAiBridge.copyToClipboard(activity, "Build Error", cleanError)
                        Toast.makeText(activity, "Build error copied.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton(android.R.string.cancel) { d, _ ->
                        d.dismiss()
                        AutoFixStateManager.disableAutoFixMode()
                        onUpdateAutoFixIndicator()
                    }
                    .setCancelable(true)
                    .show()
            }
        }
    }

    private fun showBrowserModeBuildFailedDialog(
        settings: AppCoderSettingsStore,
        appNameForStore: String,
        currentProjectName: String?,
        projectsBaseDirPath: String?,
        cleanError: String
    ) {
        val provider = settings.browserProvider
        val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Throwable) { null }
        val pkgName = ProjectFileUtils.findCommonPackageName(projectDir, appNameForStore, emptyList())
        val showGuide = !settings.isHintDismissed(HintKey.BUILD_FAILED_GUIDE.id)

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        var hideGuideCheckbox: CheckBox? = null
        if (showGuide) {
            container.addView(TextView(activity).apply {
                text = "How to fix this build error:\n" +
                        "• '1. Copy Fix & Open ${provider.shortName}': Copies the error in the exact AppCoder format and switches back to ${provider.shortName}. IMPORTANT: Paste it into your EXISTING chat thread (do NOT start a new thread!).\n" +
                        "• '2. Paste Fix in AI Menu': Use this once you copied the model's fixed code—it opens the 'Paste AI Code & Error Fixes' box directly.\n"
                textSize = 13f
                setPadding(0, 0, 0, dp(8))
            })
            hideGuideCheckbox = CheckBox(activity).apply {
                text = "Hide this explanation next time (re-enable in ⚙ Settings)"
                textSize = 12f
                setPadding(dp(4), 0, dp(4), dp(10))
            }
            container.addView(hideGuideCheckbox)
        }

        container.addView(TextView(activity).apply {
            text = cleanError
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
        })

        val scroll = ScrollView(activity).apply { addView(container) }
        fun persistGuidePreference() {
            if (hideGuideCheckbox?.isChecked == true) {
                settings.setHintDismissed(HintKey.BUILD_FAILED_GUIDE.id, true)
            }
        }

        DialogUtils.newMaterialDialogBuilder(activity)
            .setTitle("Build Failed")
            .setView(scroll)
            .setPositiveButton(if (provider.isCopyOnly) "1. Copy Fix Prompt" else "1. Copy Fix & Open ${provider.shortName}") { d, _ ->
                persistGuidePreference()
                d.dismiss()
                AutoFixStateManager.disableAutoFixMode()
                onUpdateAutoFixIndicator()

                val fixPrompt = BrowserAiBridge.buildThreadErrorFixPrompt(
                    appName = appNameForStore,
                    packageName = pkgName,
                    errorLog = cleanError
                )
                BrowserAiBridge.copyToClipboard(activity, "AppCoder Prompt", fixPrompt)
                settings.prepareForErrorFixPaste(appNameForStore, AppCoderSettingsStore.VERSION_TEMP_FAILED)

                if (currentProjectName != null && projectsBaseDirPath != null) {
                    val aiIntent = FileEditorActivity.newIntent(activity, projectsBaseDirPath).apply {
                        putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                        putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, cleanError)
                        putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, true)
                        putExtra(FileEditorActivity.EXTRA_AWAITING_ERROR_FIX, true)
                        putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
                    }
                    onLaunchAiActivity(aiIntent)
                }

                if (!provider.isCopyOnly) {
                    Handler(Looper.getMainLooper()).postDelayed({
                        BrowserAiBridge.copyPromptAndOpenBrowser(
                            context = activity,
                            provider = provider,
                            promptText = fixPrompt,
                            preferExistingThread = true
                        )
                    }, 180L)
                }

                Toast.makeText(
                    activity,
                    "Fix prompt copied! Paste it into your EXISTING ${provider.shortName} thread (do not start a new thread).",
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNeutralButton("2. Paste Fix in AI Menu") { d, _ ->
                persistGuidePreference()
                d.dismiss()
                AutoFixStateManager.disableAutoFixMode()
                onUpdateAutoFixIndicator()
                if (currentProjectName != null && projectsBaseDirPath != null) {
                    val intent = FileEditorActivity.newIntent(activity, projectsBaseDirPath).apply {
                        putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                        putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, cleanError)
                        putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, true)
                        putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
                    }
                    onLaunchAiActivity(intent)
                }
            }
            .setNegativeButton(android.R.string.cancel) { d, _ ->
                persistGuidePreference()
                d.dismiss()
                AutoFixStateManager.disableAutoFixMode()
                onUpdateAutoFixIndicator()
            }
            .setCancelable(true)
            .show()
    }

    fun showApkInstallationFailedDialog(statusCode: Int, statusMessage: String) {
        val projectManager = ProjectManagerImpl.getInstance()
        val currentProjectFile: File? = try { projectManager.projectDir } catch (_: IllegalStateException) { null }
        val currentProjectName: String? = currentProjectFile?.name?.substringBeforeLast("_v")
        val projectsBaseDirPath: String? = currentProjectFile?.parentFile?.absolutePath

        val statusExplanation = when (statusCode) {
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "STATUS_FAILURE_CONFLICT: Another app with the same package name but a different signature is already installed on this phone."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                "STATUS_FAILURE_INVALID: The generated APK or AndroidManifest.xml is invalid or corrupted."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "STATUS_FAILURE_INCOMPATIBLE: The APK's minSdk/targetSdk or native architecture is incompatible with this phone."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "STATUS_FAILURE_STORAGE: Not enough free storage space on the device to install the APK."
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                "STATUS_FAILURE_ABORTED: Installation was cancelled by the user or blocked by Play Protect / Android Settings."
            else -> "STATUS_FAILURE (Code $statusCode)"
        }

        val detailedError = buildString {
            append("The project built an APK, but Android failed to install it on the device.\n\n")
            append("Reason: $statusExplanation\n")
            if (statusMessage.isNotBlank()) append("PackageInstaller Details: $statusMessage\n")
            append("\nPlease check AndroidManifest.xml (exported attributes, authorities, permissions, activities) and build.gradle (applicationId, minSdk, targetSdk) to fix this installation failure.")
        }

        val appNameForStore = currentProjectName ?: "AppCoder"
        val settings = AppCoderSettingsStore(activity)
        settings.lastAppName = appNameForStore
        settings.markTempFailedVersion(appNameForStore, detailedError)

        activity.runOnUiThread {
            onCollapseExpandedSplitPanel()

            val builder = DialogUtils.newMaterialDialogBuilder(activity)
                .setTitle("APK Installation Failed")
                .setMessage(detailedError)
                .setPositiveButton("Open AI Error Box") { dialog, _ ->
                    dialog.dismiss()
                    if (currentProjectName != null && projectsBaseDirPath != null) {
                        val intent = FileEditorActivity.newIntent(activity, projectsBaseDirPath).apply {
                            putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                            putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, detailedError)
                            putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
                        }
                        onLaunchAiActivity(intent)
                    } else {
                        Toast.makeText(activity, activity.getString(R.string.msg_cannot_open_ai_editor_project_details_missing), Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.dismiss() }

            if (statusCode == PackageInstaller.STATUS_FAILURE_CONFLICT && currentProjectFile != null) {
                val pkg = ProjectFileUtils.findCommonPackageName(
                    currentProjectFile,
                    currentProjectName ?: "myapp",
                    emptyList()
                )
                builder.setNeutralButton("Uninstall Old App") { dialog, _ ->
                    dialog.dismiss()
                    activity.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
                }
            } else {
                builder.setNeutralButton("Copy Error") { _, _ ->
                    BrowserAiBridge.copyToClipboard(activity, "Install Error", detailedError)
                    Toast.makeText(activity, "Install error copied to clipboard!", Toast.LENGTH_SHORT).show()
                }
            }

            builder.show()
        }
    }
}