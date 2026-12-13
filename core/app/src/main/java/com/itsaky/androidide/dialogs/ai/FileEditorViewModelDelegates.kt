package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.itsaky.androidide.activities.editor.EditorActivityKt
import com.itsaky.androidide.activities.editor.EditorHandlerActivity
import com.itsaky.androidide.appcoder.bundle.ImportedBundleResult
import com.itsaky.androidide.appcoder.bundle.ProjectBundleShareHelper
import com.itsaky.androidide.appcoder.docs.MultiTreeArchitectureBuilder
import com.itsaky.androidide.dialogs.ProjectFileUtils
import com.itsaky.androidide.dialogs.ProjectOperationsHandler
import com.itsaky.androidide.projects.IProjectManager
import com.itsaky.androidide.utils.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * GRASP Pure Fabrication: handles .txt / Folder bundle import-export, Multi-Tree
 * architecture docs generation, and O(log N) requested-files drill-down prompts.
 */
class FileEditorBundleAndDocsDelegate(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val baseDirProvider: () -> File,
    private val opsProvider: () -> ProjectOperationsHandler,
    private val onLog: (String) -> Unit,
    private val onError: (String, Exception?) -> Unit,
    private val onProjectsChanged: () -> Unit
) {
    fun exportProjectAsTextBundle(
        appName: String,
        selectedVersion: String?,
        fallbackDescription: String
    ) {
        val baseDir = baseDirProvider()
        scope.launch(Dispatchers.IO) {
            try {
                val targetDir = if (!selectedVersion.isNullOrBlank() && selectedVersion.startsWith("_v")) {
                    File(baseDir, "${appName}${selectedVersion}").takeIf { it.isDirectory }
                        ?: File(baseDir, appName)
                } else {
                    File(baseDir, appName)
                }

                if (!targetDir.exists() || !targetDir.isDirectory) {
                    onError("Project folder '${targetDir.name}' does not exist on disk yet.", null)
                    return@launch
                }

                val meta = com.itsaky.androidide.appcoder.bundle.ProjectBundleCodec.readProjectMeta(targetDir)
                val desc = fallbackDescription.ifBlank { meta.second }
                withContext(Dispatchers.Main) {
                    ProjectBundleShareHelper.shareProjectAsTextBundle(
                        context = appContext,
                        projectsBaseDir = baseDir,
                        projectDir = targetDir,
                        appName = appName,
                        appDescription = desc
                    )
                }
            } catch (e: Exception) {
                onError("Failed to export project bundle: ${e.message}", e)
            }
        }
    }

    fun importBundleFromUri(
        uri: Uri,
        isFolderTree: Boolean,
        onImported: (ImportedBundleResult) -> Unit
    ) {
        val baseDir = baseDirProvider()
        scope.launch(Dispatchers.IO) {
            try {
                val result = if (isFolderTree) {
                    ProjectBundleShareHelper.importFromTreeUri(appContext, uri, baseDir)
                } else {
                    ProjectBundleShareHelper.importFromDocumentUri(appContext, uri, baseDir)
                }
                File(result.projectDir, ".appcoder_needs_snapshot").writeText("imported")
                MultiTreeArchitectureBuilder.writeDocsFile(
                    result.projectDir,
                    result.appName,
                    result.appDescription
                )
                onProjectsChanged()
                onLog("📥 Imported '${result.appName}' (${result.importedFileCount} file(s) + ${MultiTreeArchitectureBuilder.DOCS_FILE_NAME}).\n")
                withContext(Dispatchers.Main) {
                    onImported(result)
                }
            } catch (e: Exception) {
                onError("Import failed: ${e.message}", e)
            }
        }
    }

    fun importFromGitHubRepo(
        repo: com.itsaky.androidide.appcoder.bundle.GitHubRepoInfo,
        onImported: (ImportedBundleResult) -> Unit
    ) {
        val baseDir = baseDirProvider()
        scope.launch(Dispatchers.IO) {
            try {
                onLog("🐙 Downloading '${repo.fullName}' (${repo.defaultBranch}) from GitHub...\n")
                val result = com.itsaky.androidide.appcoder.bundle.GitHubProjectImporter
                    .downloadAndImportRepository(repo, baseDir)
                File(result.projectDir, ".appcoder_needs_snapshot").writeText("github")
                MultiTreeArchitectureBuilder.writeDocsFile(
                    result.projectDir,
                    result.appName,
                    result.appDescription
                )
                onProjectsChanged()
                onLog("✅ Imported GitHub repo '${repo.fullName}' as '${result.appName}' (${result.importedFileCount} file(s)).\n")
                withContext(Dispatchers.Main) {
                    onImported(result)
                }
            } catch (e: Exception) {
                onError("GitHub import failed: ${e.message}", e)
            }
        }
    }
}

/**
 * GRASP Pure Fabrication: encapsulates Gradle cache warm-up, shareable APK builds,
 * and editor-only project launches outside FileEditorViewModel.
 */
class FileEditorBuildLaunchDelegate(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val baseDirProvider: () -> File,
    private val opsProvider: () -> ProjectOperationsHandler,
    private val onLog: (String) -> Unit,
    private val onError: (String, Exception?) -> Unit,
    private val onTriggerNormalBuild: (File) -> Unit
) {
    fun buildAndRunExistingProject(appName: String, selectedVersion: String?) {
        val baseDir = baseDirProvider()
        scope.launch(Dispatchers.IO) {
            val isSpecificVersion = selectedVersion != null && selectedVersion.startsWith("_v")
            if (isSpecificVersion) {
                opsProvider().overwriteProjectWithVersion(appName, "${appName}${selectedVersion}", false)
            }
            val projectDir = File(baseDir, appName)
            if (projectDir.exists() && projectDir.isDirectory) {
                File(projectDir, ".appcoder_needs_snapshot").delete()
                if (isSpecificVersion) {
                    runCatching { File(projectDir, ".version_source").writeText(selectedVersion!!) }
                }
                ProjectFileUtils.configureDevBridgeInProject(
                    projectDir = projectDir,
                    projectName = appName,
                    enableDevBridge = ProjectFileUtils.isDevBuildEnabled,
                    logAppender = onLog
                )
                onTriggerNormalBuild(projectDir)
            } else {
                onError("Project folder '${projectDir.name}' does not exist.", null)
            }
        }
    }

    fun buildShareableApkForVersion(appName: String, versionKey: String) {
        val baseDir = baseDirProvider()
        scope.launch(Dispatchers.IO) {
            if (versionKey.startsWith("_v")) {
                val ok = opsProvider().overwriteProjectWithVersion(appName, "${appName}${versionKey}", false)
                if (!ok) return@launch
            }
            val projectDir = File(baseDir, appName)
            if (!projectDir.exists() || !projectDir.isDirectory) {
                onError("Project folder '${projectDir.name}' does not exist.", null)
                return@launch
            }
            ProjectFileUtils.configureDevBridgeInProject(
                projectDir = projectDir,
                projectName = appName,
                enableDevBridge = false,
                logAppender = onLog
            )
            BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)

            withContext(Dispatchers.Main) {
                try {
                    IProjectManager.getInstance().openProject(projectDir)
                    val intent = Intent(appContext, EditorActivityKt::class.java).apply {
                        putExtra(EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, true)
                        putExtra(EditorHandlerActivity.EXTRA_EXPORT_SHAREABLE_APK, true)
                        putExtra(EditorHandlerActivity.EXTRA_EXPORT_VERSION_KEY, versionKey)
                        putExtra(EditorHandlerActivity.EXTRA_EXPORT_APP_NAME, appName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    appContext.startActivity(intent)
                    onLog("📤 Building clean shareable APK (no Dev Bridge) for '$appName' ($versionKey)...\n")
                } catch (e: Exception) {
                    onError("Failed to start shareable APK build: ${e.message}", e)
                }
            }
        }
    }

    fun startGradleCacheWarmup() {
        val baseDir = baseDirProvider()
        scope.launch(Dispatchers.IO) {
            try {
                val warmupRoot = File(baseDir, ".appcoder_warmup")
                if (warmupRoot.exists()) warmupRoot.deleteRecursively()
                warmupRoot.mkdirs()

                val warmupProjectDir = opsProvider().createNewProjectFromTemplateSync(
                    appName = "WarmupCacheApp",
                    appDescription = "Temporary Gradle dependency cache warm-up project",
                    targetBaseDir = warmupRoot,
                    enableDevBridge = false
                )

                withContext(Dispatchers.Main) {
                    try {
                        IProjectManager.getInstance().openProject(warmupProjectDir)
                        val intent = Intent(appContext, EditorActivityKt::class.java).apply {
                            putExtra(EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, true)
                            putExtra(EditorHandlerActivity.EXTRA_IS_CACHE_WARMUP_BUILD, true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        appContext.startActivity(intent)
                        onLog("⚡ Started Gradle disk-cache warm-up (throwaway template, install skipped).\n")
                    } catch (e: Exception) {
                        warmupRoot.deleteRecursively()
                        onError("Failed to launch cache warm-up build: ${e.message}", e)
                    }
                }
            } catch (e: Exception) {
                onError("Failed to prepare cache warm-up template: ${e.message}", e)
            }
        }
    }

    fun openProjectInEditorOnly(appName: String) {
        val baseDir = baseDirProvider()
        val projectDir = File(baseDir, appName.trim())
        if (appName.isBlank() || !projectDir.exists() || !projectDir.isDirectory) {
            onError("Project folder '$appName' does not exist on disk yet.", null)
            return
        }
        scope.launch(Dispatchers.Main) {
            try {
                IProjectManager.getInstance().openProject(projectDir)
                val intent = Intent(appContext, EditorActivityKt::class.java).apply {
                    putExtra(EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                appContext.startActivity(intent)
            } catch (e: Exception) {
                onError("Failed to open project in Build Menu: ${e.message}", e)
            }
        }
    }
}