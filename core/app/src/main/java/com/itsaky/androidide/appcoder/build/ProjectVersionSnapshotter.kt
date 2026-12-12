package com.itsaky.androidide.appcoder.build

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.itsaky.androidide.dialogs.AiWorkflowState
import com.itsaky.androidide.dialogs.ProjectOperationsHandler
import com.itsaky.androidide.dialogs.ViewModelFileEditorBridge
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.projects.internal.ProjectManagerImpl
import java.io.File

object ProjectVersionSnapshotter {

    private const val TAG = "VersionSnapshot"
    private const val DIRTY_MARKER_FILE = ".appcoder_needs_snapshot"
    private const val VERSION_SOURCE_FILE = ".version_source"

    /**
     * Saves a verified `_vN` snapshot when code changed since the last build,
     * and returns the active version key (e.g., "_v2") for post-build share offers.
     */
    fun snapshotVerifiedBuildIfNeeded(context: Context): String? {
        return try {
            val currentProjectDir = ProjectManagerImpl.getInstance().projectDir
            val baseProjectName = currentProjectDir.name.substringBeforeLast("_v")
            val projectsBaseDir = currentProjectDir.parentFile ?: return null

            val bridge = object : ViewModelFileEditorBridge {
                override var currentProjectDirBridge: File? = null
                override val isModifyingExistingProjectBridge: Boolean = false
                override fun updateStateBridge(newState: AiWorkflowState) {}
                override fun appendToLogBridge(text: String) { Log.i(TAG, text) }
                override fun displayAiConclusionBridge(conclusion: String?) {}
                override fun handleErrorBridge(message: String, e: Exception?) { Log.e(TAG, message, e) }
                override fun runOnUiThreadBridge(block: () -> Unit) {}
                override fun getContextBridge(): Context = context
                override fun onTemplateProjectCreatedBridge(projectDir: File, appName: String, appDescription: String) {}
            }

            val opsHandler = ProjectOperationsHandler(
                projectsBaseDir = projectsBaseDir,
                directLogAppender = { msg -> Log.i(TAG, msg) },
                directErrorHandler = { msg, ex -> Log.e(TAG, msg, ex) },
                bridge = bridge
            )

            val dirtyMarker = File(currentProjectDir, DIRTY_MARKER_FILE)
            val existingVersions = opsHandler.findProjectVersions(baseProjectName)
            val needsNewSnapshot = dirtyMarker.exists() || existingVersions.isEmpty()

            if (needsNewSnapshot) {
                Log.i(TAG, "Code changes detected. Creating new versioned snapshot.")
                Toast.makeText(context, "Build Succeeded! Saving new version...", Toast.LENGTH_SHORT).show()

                val createdVersionDir = opsHandler.createVersionedCopy(currentProjectDir, baseProjectName)
                if (createdVersionDir != null) {
                    dirtyMarker.delete()
                    File(createdVersionDir, DIRTY_MARKER_FILE).delete()

                    val versionNum = createdVersionDir.name.substringAfterLast("_v", "")
                    if (versionNum.isNotBlank()) {
                        val key = "_v$versionNum"
                        runCatching { File(currentProjectDir, VERSION_SOURCE_FILE).writeText(key) }
                        AppCoderSettingsStore(context).promoteDraftToVerifiedVersion(baseProjectName, key)
                        return key
                    }
                }
                null
            } else {
                val sourceVer = runCatching {
                    File(currentProjectDir, VERSION_SOURCE_FILE)
                        .takeIf { it.exists() }
                        ?.readText()
                        ?.trim()
                }.getOrNull()?.takeIf { it.startsWith("_v") }

                val resolved = sourceVer ?: existingVersions.lastOrNull()?.let { "_v$it" }
                Log.i(TAG, "Rebuild of existing version ($resolved) with no code changes — skipping duplicate snapshot.")
                Toast.makeText(
                    context,
                    "Build Succeeded! (${resolved ?: "unchanged"} — no new version created)",
                    Toast.LENGTH_SHORT
                ).show()
                resolved
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to handle versioned snapshot. This will not block app installation.", e)
            Toast.makeText(context, "Warning: Could not save project snapshot.", Toast.LENGTH_SHORT).show()
            null
        }
    }
}