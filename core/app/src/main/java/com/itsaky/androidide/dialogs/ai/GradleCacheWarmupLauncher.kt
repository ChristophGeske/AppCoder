package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.content.Intent
import com.itsaky.androidide.activities.editor.EditorActivityKt
import com.itsaky.androidide.activities.editor.EditorHandlerActivity
import com.itsaky.androidide.dialogs.AiWorkflowState
import com.itsaky.androidide.dialogs.ProjectOperationsHandler
import com.itsaky.androidide.dialogs.ViewModelFileEditorBridge
import com.itsaky.androidide.projects.IProjectManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object GradleCacheWarmupLauncher {

    private const val MIN_WARMED_CACHE_ARTIFACT_GROUPS = 20

    fun resolveDefaultGradleCacheDir(androidHome: File?): File? {
        val homeDir = androidHome?.parentFile ?: return null
        return File(homeDir, ".gradle/caches/modules-2/files-2.1")
    }

    fun hasPopulatedGradleCache(gradleCacheDir: File?): Boolean {
        if (gradleCacheDir == null || !gradleCacheDir.isDirectory) return false
        val entries = gradleCacheDir.listFiles() ?: return false
        return entries.size >= MIN_WARMED_CACHE_ARTIFACT_GROUPS
    }

    fun shouldAutoStartWarmup(
        settings: AppCoderSettingsStore,
        projectsBaseDir: File?,
        hasStoragePermission: Boolean,
        gradleCacheDir: File? = null
    ): Boolean {
        if (!hasStoragePermission) return false
        if (settings.gradleCacheWarmedUp || settings.gradleCacheWarmupDismissed || settings.autoWarmupTriggeredOnce) {
            return false
        }
        if (hasPopulatedGradleCache(gradleCacheDir)) {
            settings.gradleCacheWarmedUp = true
            return false
        }
        return true
    }

    fun prepareWarmupProjectSync(context: Context, projectsBaseDir: File): File {
        val appCtx = context.applicationContext
        val warmupRoot = File(projectsBaseDir, ".appcoder_warmup")
        if (warmupRoot.exists()) warmupRoot.deleteRecursively()
        warmupRoot.mkdirs()

        val bridge = object : ViewModelFileEditorBridge {
            override var currentProjectDirBridge: File? = null
            override val isModifyingExistingProjectBridge: Boolean = false
            override fun updateStateBridge(newState: AiWorkflowState) {}
            override fun appendToLogBridge(text: String) {}
            override fun displayAiConclusionBridge(conclusion: String?) {}
            override fun handleErrorBridge(message: String, e: Exception?) {}
            override fun runOnUiThreadBridge(block: () -> Unit) {}
            override fun getContextBridge(): Context = appCtx
            override fun onTemplateProjectCreatedBridge(projectDir: File, appName: String, appDescription: String) {}
        }

        val ops = ProjectOperationsHandler(
            projectsBaseDir = projectsBaseDir,
            directLogAppender = {},
            directErrorHandler = { _, _ -> },
            bridge = bridge
        )

        return ops.createNewProjectFromTemplateSync(
            appName = "WarmupCacheApp",
            appDescription = "Temporary Gradle dependency cache warm-up project",
            targetBaseDir = warmupRoot,
            enableDevBridge = false
        )
    }

    fun launch(
        context: Context,
        projectsBaseDir: File,
        scope: CoroutineScope,
        onLaunched: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val appCtx = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val warmupRoot = File(projectsBaseDir, ".appcoder_warmup")
            try {
                if (warmupRoot.exists()) warmupRoot.deleteRecursively()
                warmupRoot.mkdirs()

                val bridge = object : ViewModelFileEditorBridge {
                    override var currentProjectDirBridge: File? = null
                    override val isModifyingExistingProjectBridge: Boolean = false
                    override fun updateStateBridge(newState: AiWorkflowState) {}
                    override fun appendToLogBridge(text: String) {}
                    override fun displayAiConclusionBridge(conclusion: String?) {}
                    override fun handleErrorBridge(message: String, e: Exception?) {}
                    override fun runOnUiThreadBridge(block: () -> Unit) {}
                    override fun getContextBridge(): Context = appCtx
                    override fun onTemplateProjectCreatedBridge(projectDir: File, appName: String, appDescription: String) {}
                }

                val ops = ProjectOperationsHandler(
                    projectsBaseDir = projectsBaseDir,
                    directLogAppender = {},
                    directErrorHandler = { _, _ -> },
                    bridge = bridge
                )

                val warmupProjectDir = ops.createNewProjectFromTemplateSync(
                    appName = "WarmupCacheApp",
                    appDescription = "Temporary Gradle dependency cache warm-up project",
                    targetBaseDir = warmupRoot,
                    enableDevBridge = false
                )

                withContext(Dispatchers.Main) {
                    try {
                        IProjectManager.getInstance().openProject(warmupProjectDir)
                        val intent = Intent(appCtx, EditorActivityKt::class.java).apply {
                            putExtra(EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, true)
                            putExtra(EditorHandlerActivity.EXTRA_IS_CACHE_WARMUP_BUILD, true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        appCtx.startActivity(intent)
                        onLaunched()
                    } catch (e: Exception) {
                        warmupRoot.deleteRecursively()
                        onError("Failed to launch initial cache build: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                warmupRoot.deleteRecursively()
                withContext(Dispatchers.Main) {
                    onError("Failed to prepare initial cache build: ${e.message}")
                }
            }
        }
    }
}