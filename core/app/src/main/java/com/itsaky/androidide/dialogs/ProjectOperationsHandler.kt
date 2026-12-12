package com.itsaky.androidide.dialogs

import android.util.Log
import com.itsaky.androidide.models.NewProjectDetails
import com.itsaky.androidide.templates.BooleanParameter
import com.itsaky.androidide.templates.EnumParameter
import com.itsaky.androidide.templates.Language
import com.itsaky.androidide.templates.ProjectTemplate
import com.itsaky.androidide.templates.ProjectTemplateRecipeResult
import com.itsaky.androidide.templates.RecipeExecutor
import com.itsaky.androidide.templates.Sdk
import com.itsaky.androidide.templates.StringParameter
import com.itsaky.androidide.templates.impl.basicActivity.basicActivityProject
import com.itsaky.androidide.utils.TemplateRecipeExecutor
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread

class ProjectOperationsHandler(
    private val projectsBaseDir: File,
    private val directLogAppender: (String) -> Unit,
    private val directErrorHandler: (String, Exception?) -> Unit,
    private val bridge: ViewModelFileEditorBridge
) {
    companion object {
        private const val TAG = "ProjectOpsHandler"
        private const val VERSION_SOURCE_FILE = ".version_source"
    }

    private fun logViaBridge(message: String) = bridge.appendToLogBridge(message)
    private fun errorViaBridge(message: String, e: Exception?) = bridge.handleErrorBridge(message, e)

    fun projectExists(appName: String): Boolean {
        if (appName.isBlank()) return false
        val projectDir = File(projectsBaseDir, appName)
        return projectDir.exists() && projectDir.isDirectory
    }

    fun renameProjectAndVersions(oldName: String, newName: String): Boolean {
        if (oldName.isBlank() || newName.isBlank() || oldName.equals(newName, ignoreCase = true)) {
            return false
        }
        val oldDir = File(projectsBaseDir, oldName)
        val newDir = File(projectsBaseDir, newName)
        if (!oldDir.exists() || newDir.exists()) {
            return false
        }
        return try {
            if (!oldDir.renameTo(newDir)) return false

            // Rename all versioned snapshots (e.g., OldName_v1 -> NewName_v1)
            val prefix = "${oldName}_v"
            projectsBaseDir.listFiles { f -> f.isDirectory && f.name.startsWith(prefix) }
                ?.forEach { verDir ->
                    val suffix = verDir.name.removePrefix(oldName) // "_v1"
                    verDir.renameTo(File(projectsBaseDir, "$newName$suffix"))
                }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to rename project '$oldName' to '$newName'", e)
            false
        }
    }

    /**
     * Synchronous template creation used by Browser Subscription Mode so pasted files
     * can be applied directly without triggering the API workflow coordinator.
     */
    @Throws(IOException::class)
    fun createNewProjectFromTemplateSync(
        appName: String,
        appDescription: String,
        targetBaseDir: File = projectsBaseDir,
        enableDevBridge: Boolean = ProjectFileUtils.isDevBuildEnabled
    ): File {
        if (!targetBaseDir.exists()) targetBaseDir.mkdirs()
        val projectDir = File(targetBaseDir, appName)
        if (projectDir.exists() && projectDir.isDirectory) {
            return projectDir
        }

        val packageName = createPackageName(appName)
        val projectDetails = NewProjectDetails().apply {
            this.name = appName
            this.packageName = packageName
            this.minSdk = 21
            this.targetSdk = 34
            this.language = "kotlin"
            this.savePath = targetBaseDir.absolutePath
        }

        val template: ProjectTemplate = basicActivityProject()
        val iterator = template.parameters.iterator()
        try {
            (iterator.next() as? StringParameter)?.setValue(projectDetails.name)
            (iterator.next() as? StringParameter)?.setValue(projectDetails.packageName)
            (iterator.next() as? StringParameter)?.setValue(projectDetails.savePath)
            val langEnum = if (projectDetails.language == "kotlin") Language.Kotlin else Language.Java
            (iterator.next() as? EnumParameter<Language>)?.setValue(langEnum)
            val sdkEnum = Sdk.values().find { it.api == projectDetails.minSdk } ?: Sdk.Lollipop
            (iterator.next() as? EnumParameter<Sdk>)?.setValue(sdkEnum)
            if (iterator.hasNext()) {
                (iterator.next() as? BooleanParameter)?.setValue(langEnum == Language.Kotlin)
            }
        } catch (e: Exception) {
            throw IOException("Failed to set template parameters using iterator: ${e.message}", e)
        }

        val executor: RecipeExecutor = TemplateRecipeExecutor()
        val result: ProjectTemplateRecipeResult? = template.recipe.execute(executor)

        val createdProjectDir = result?.data?.projectDir
            ?: throw IOException("Template execution failed or did not return project directory.")

        ProjectFileUtils.saveProjectMeta(createdProjectDir, appName, appDescription)
        ProjectFileUtils.configureDevBridgeInProject(
            projectDir = createdProjectDir,
            projectName = appName,
            enableDevBridge = enableDevBridge
        )
        return createdProjectDir
    }

    fun createNewProjectFromTemplate(appName: String, appDescription: String) {
        Log.i(TAG, "createNewProjectFromTemplate called for app: $appName")
        logViaBridge("Starting new project template creation for: $appName\n")
        bridge.updateStateBridge(AiWorkflowState.CREATING_PROJECT_TEMPLATE)

        thread {
            try {
                val projectDir = File(projectsBaseDir, appName)
                if (projectDir.exists()) {
                    errorViaBridge("Project directory '$appName' already exists.", null)
                    return@thread
                }
                val createdProjectDir = createNewProjectFromTemplateSync(appName, appDescription)
                Log.i(TAG, "Template created successfully. Calling bridge with description.")
                bridge.onTemplateProjectCreatedBridge(createdProjectDir, appName, appDescription)
            } catch (e: Exception) {
                errorViaBridge("Failed to create project template: ${e.message}", e)
            }
        }
    }

    fun createPackageName(appName: String): String {
        val cleaned = appName
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .ifBlank { "myapp" }

        val reserved = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
            "class", "const", "continue", "default", "do", "double", "else", "enum",
            "extends", "final", "finally", "float", "for", "goto", "if", "implements",
            "import", "instanceof", "int", "interface", "long", "native", "new",
            "package", "private", "protected", "public", "return", "short", "static",
            "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
            "transient", "try", "void", "volatile", "while", "object", "fun", "val", "var"
        )

        val safeSegment = when {
            cleaned.first().isDigit() -> "app$cleaned"
            cleaned in reserved -> "${cleaned}app"
            else -> cleaned
        }
        return "com.example.$safeSegment"
    }

    fun listExistingProjectNames(): List<String> {
        if (!projectsBaseDir.exists()) projectsBaseDir.mkdirs()
        return projectsBaseDir.listFiles { file ->
            file.isDirectory && !file.name.startsWith(".")
        }
            ?.map { it.name.substringBeforeLast("_v") }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.sorted()
            ?: emptyList()
    }

    fun findProjectVersions(baseAppName: String): List<String> =
        AppVersionStore.findVersions(projectsBaseDir, baseAppName)

    fun overwriteProjectWithVersion(baseProjectName: String, versionProjectName: String, shouldBranch: Boolean): Boolean {
        Log.i(TAG, "overwriteProjectWithVersion called. Base: '$baseProjectName', Version: '$versionProjectName', shouldBranch: $shouldBranch")
        val baseProjectDir = File(projectsBaseDir, baseProjectName)
        val versionProjectDir = File(projectsBaseDir, versionProjectName)

        if (!versionProjectDir.exists()) {
            errorViaBridge("Cannot overwrite: Version directory '$versionProjectName' does not exist.", null)
            return false
        }

        try {
            baseProjectDir.deleteRecursively()
            baseProjectDir.mkdirs()
            versionProjectDir.copyRecursively(baseProjectDir, overwrite = true)

            if (shouldBranch) {
                val sourceVersionFile = File(baseProjectDir, VERSION_SOURCE_FILE)
                sourceVersionFile.writeText(versionProjectName)
                Log.i(TAG, "Bookmark file created at '${sourceVersionFile.absolutePath}' to signal a branch.")
            } else {
                Log.i(TAG, "Bookmark file NOT created because shouldBranch is false (this is a reset).")
            }
            return true
        } catch (e: Exception) {
            errorViaBridge("Failed to overwrite project with version: ${e.message}", e)
            return false
        }
    }

    fun createVersionedCopy(sourceProjectDir: File, baseProjectName: String): File? {
        return try {
            val dir = AppVersionStore.commitVerifiedVersion(sourceProjectDir)
            logViaBridge("Successfully created snapshot at '${dir.absolutePath}'")
            dir
        } catch (e: Exception) {
            errorViaBridge("Failed to create versioned copy: ${e.message}", e)
            null
        }
    }
}