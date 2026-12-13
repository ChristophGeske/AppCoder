package com.itsaky.androidide.activities.editor

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.itsaky.androidide.appcoder.setup.SetupForegroundService
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.lookup.Lookup
import com.itsaky.androidide.preferences.internal.GeneralPreferences
import com.itsaky.androidide.projects.builder.BuildService
import com.itsaky.androidide.projects.internal.ProjectManagerImpl
import com.itsaky.androidide.utils.DialogUtils
import com.itsaky.androidide.utils.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorWarmupCoordinator(
    private val activity: AppCompatActivity
) {
    private var firstAutoBuildDialog: AlertDialog? = null

    fun dismissPopup() {
        activity.runOnUiThread {
            runCatching { firstAutoBuildDialog?.dismiss() }
            firstAutoBuildDialog = null
        }
    }

    fun showFirstAutoBuildPopup(
        onCancelInitAndBuild: () -> Unit
    ) {
        if (firstAutoBuildDialog?.isShowing == true) return
        firstAutoBuildDialog = DialogUtils.newMaterialDialogBuilder(activity)
            .setTitle("⚡ First Automated Build Running")
            .setMessage(
                "This is the first automated build to download and cache Android build tools & dependencies on your phone (this first run can take several minutes — keep an internet connection active).\n\n" +
                        "• Nothing will be installed and the temporary project deletes itself automatically.\n" +
                        "• You can stop it if you want to build your own app first, but we recommend letting this initial build run through to speed up the first build you do yourself.\n" +
                        "• This popup closes automatically when the recommended build is finished."
            )
            .setPositiveButton("Let It Run (Recommended)") { dialog, _ ->
                dialog.dismiss()
                firstAutoBuildDialog = null
            }
            .setNegativeButton("Stop & Build Your Own App") { dialog, _ ->
                dialog.dismiss()
                firstAutoBuildDialog = null
                val settings = AppCoderSettingsStore(activity)
                settings.gradleCacheWarmupCancelledByUser = true
                settings.gradleCacheWarmupDismissed = false
                try {
                    Lookup.getDefault()
                        .lookup(BuildService.KEY_BUILD_SERVICE)
                        ?.cancelCurrentBuild()
                } catch (_: Throwable) {}
                onCancelInitAndBuild()
                activity.startActivity(
                    FileEditorActivity.newIntent(activity, Environment.PROJECTS_DIR.absolutePath)
                )
                activity.finish()
            }
            .setOnDismissListener { firstAutoBuildDialog = null }
            .setCancelable(true)
            .show()
    }

    fun handleWarmupSuccess() {
        dismissPopup()
        SetupForegroundService.completeWithNotification(activity)

        val settings = AppCoderSettingsStore(activity)
        settings.gradleCacheWarmedUp = true
        settings.gradleCacheWarmupDismissed = true
        settings.gradleCacheWarmupCancelledByUser = false
        GeneralPreferences.isFirstBuild = false

        activity.lifecycleScope.launch {
            cleanupWarmupProjectDirNow()
            Toast.makeText(
                activity,
                "⚡ Initial build cache ready! You can now build your first app.",
                Toast.LENGTH_LONG
            ).show()
            activity.startActivity(
                FileEditorActivity.newIntent(activity, Environment.PROJECTS_DIR.absolutePath)
            )
            activity.finish()
        }
    }

    fun handleWarmupCancelledByUser() {
        val settings = AppCoderSettingsStore(activity)
        settings.autoWarmupTriggeredOnce = false
        settings.gradleCacheWarmupCancelledByUser = true
        SetupForegroundService.stop(activity)
        cleanupWarmupProjectDirAsync()
    }

    fun handleWarmupFailed(message: String, openAiHome: Boolean) {
        dismissPopup()
        AppCoderSettingsStore(activity).autoWarmupTriggeredOnce = false
        SetupForegroundService.stop(activity)
        cleanupWarmupProjectDirAsync()
        activity.runOnUiThread {
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            if (openAiHome) {
                activity.startActivity(
                    FileEditorActivity.newIntent(activity, Environment.PROJECTS_DIR.absolutePath)
                )
            }
            activity.finish()
        }
    }

    fun cleanupWarmupProjectDirAsync() {
        activity.lifecycleScope.launch(Dispatchers.IO) {
            cleanupWarmupProjectDirNow()
        }
    }

    suspend fun cleanupWarmupProjectDirNow() = withContext(Dispatchers.IO) {
        try {
            val currentDir = ProjectManagerImpl.getInstance().projectDir
            val parent = currentDir.parentFile
            if (parent != null && parent.name == ".appcoder_warmup") {
                parent.deleteRecursively()
            }
        } catch (_: Throwable) {}
    }
}