package com.itsaky.androidide.dialogs

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileReader
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ProjectMeta(
    val baseAppName: String,
    val initialPrompt: String,
    val lastPrompt: String,
    val devBuildEnabled: Boolean = true,
    val history: List<String> = emptyList(),
    val createdAtMs: Long = 0L
)

object ProjectFileUtils {

    private const val TAG = "ProjectFileUtils"
    private const val DEV_BRIDGE_FILENAME = "AppCoderDevBridge.kt"
    private const val META_DIR_NAME = ".appcoder"
    private const val META_FILE_NAME = "meta.json"

    /**
     * Global toggle controlled by a Switch/CheckBox in FileEditorActivity.
     * When true, every generated/modified app gets the floating "🐞 AI Fix" button & auto-crash reporter.
     */
    @Volatile
    var isDevBuildEnabled: Boolean = true

    fun scanProjectFiles(projectRoot: File): List<String> {
        val result = mutableListOf<String>()
        if (!projectRoot.exists() || !projectRoot.isDirectory) {
            Log.w(TAG, "scanProjectFiles: Project root directory does not exist or is not a directory: ${projectRoot.absolutePath}")
            return result
        }
        collectFilePaths(projectRoot, projectRoot, result)
        return result
    }

    private fun collectFilePaths(baseDir: File, currentDir: File, result: MutableList<String>) {
        val files = currentDir.listFiles() ?: return
        for (file in files) {
            if (file.isDirectory) {
                // Skip heavy build folders and internal .appcoder metadata folder
                if (file.name in arrayOf("build", ".gradle", ".git", ".idea", "generated", "libs", "obj", "bin", "gradle", META_DIR_NAME)) {
                    continue
                }
                collectFilePaths(baseDir, file, result)
            } else {
                if (isCodeFile(file)) {
                    val relativePath = file.relativeTo(baseDir).path.replace(File.separatorChar, '/')
                    result.add(relativePath)
                }
            }
        }
    }

    private fun isCodeFile(file: File): Boolean {
        // Never send the auto-injected DevBridge file to the LLM (saves tokens & prevents edits)
        if (file.name == DEV_BRIDGE_FILENAME || file.name == ".version_source") return false

        val filename = file.name.lowercase(Locale.ROOT)

        // 1. Explicitly ignore binaries and local env files
        if (filename.endsWith(".jar") || filename.endsWith(".aar") || filename.endsWith(".so") || filename.endsWith(".apk")) return false
        if (filename == "local.properties" || filename == "gradlew" || filename == "gradlew.bat") return false

        // 2. Only allow specific text extensions
        val codeExtensions = arrayOf(".kt", ".java", ".xml", ".gradle", ".kts", ".properties", ".json", ".md", ".toml")
        val hasValidExtension = codeExtensions.any { filename.endsWith(it) }

        if (!hasValidExtension) return false

        // 3. SIZE LIMIT: Ignore files larger than 100 KB (102,400 bytes)
        if (file.length() > 100 * 1024) {
            Log.w(TAG, "Skipping large file to save AI tokens: ${file.name} (${file.length()} bytes)")
            return false
        }

        return true
    }

    fun processFileChangesAndDeletions(
        projectDir: File,
        filesToWrite: Map<String, String>,
        filesToPatch: Map<String, List<AiCodePatch>> = emptyMap(),
        filesToDelete: List<String>,
        logAppender: (String) -> Unit,
        onComplete: (writeSuccessCount: Int, writeErrorCount: Int, deleteSuccessCount: Int, deleteErrorCount: Int) -> Unit
    ) {
        var writeSuccess = 0
        var writeError = 0
        var deleteSuccess = 0
        var deleteError = 0

        val patchedFiles = mutableListOf<String>()
        val fullWrittenFiles = mutableListOf<String>()
        val deletedFiles = mutableListOf<String>()
        val failedFiles = mutableListOf<String>()

        logAppender("--- Starting File System Operations ---\n")

        if (filesToDelete.isNotEmpty()) {
            logAppender("Deletion Phase: Attempting to delete ${filesToDelete.size} file(s).\n")
            filesToDelete.forEach { relativePath ->
                if (relativePath.isBlank()) return@forEach
                val file = File(projectDir, relativePath)
                if (file.exists()) {
                    try {
                        if (file.isFile && file.delete()) {
                            logAppender("✅ Deleted file: $relativePath\n")
                            deletedFiles.add(relativePath)
                            deleteSuccess++
                        } else if (file.isDirectory && file.listFiles()?.isEmpty() == true && file.delete()) {
                            logAppender("✅ Deleted empty directory: $relativePath\n")
                            deletedFiles.add(relativePath)
                            deleteSuccess++
                        } else {
                            logAppender("⚠️ Failed to delete: $relativePath\n")
                            failedFiles.add("delete: $relativePath")
                            deleteError++
                        }
                    } catch (e: Exception) {
                        logAppender("⚠️ Error deleting $relativePath: ${e.message}\n")
                        failedFiles.add("delete: $relativePath")
                        deleteError++
                    }
                }
            }
        }

        // 1. Surgical Search & Replace Patches
        if (filesToPatch.isNotEmpty()) {
            logAppender("Patching Phase: Applying surgical pattern patches to ${filesToPatch.size} file(s).\n")
            filesToPatch.forEach { (relativePath, patches) ->
                if (relativePath.isBlank() || patches.isEmpty()) return@forEach
                val file = File(projectDir, relativePath)
                if (!file.exists() || !file.isFile) {
                    logAppender("⚠️ Cannot patch non-existent file $relativePath.\n")
                    failedFiles.add("patch: $relativePath")
                    writeError++
                    return@forEach
                }
                try {
                    var currentContent = FileReader(file).use { it.readText() }.replace("\r\n", "\n")
                    var appliedCount = 0
                    for ((idx, patch) in patches.withIndex()) {
                        val normSearch = patch.search.replace("\r\n", "\n")
                        val normReplace = patch.replace.replace("\r\n", "\n")

                        val firstIdx = currentContent.indexOf(normSearch)
                        val lastIdx = currentContent.lastIndexOf(normSearch)

                        if (firstIdx != -1 && firstIdx == lastIdx) {
                            currentContent = currentContent.substring(0, firstIdx) +
                                    normReplace +
                                    currentContent.substring(firstIdx + normSearch.length)
                            appliedCount++
                            logAppender(
                                "\n=== [CODE PATCH / FILE WRITE] $relativePath (Patch #${idx + 1}) ===\n" +
                                        "--- REPLACED:\n$normSearch\n+++ WITH:\n$normReplace\n" +
                                        "=== [END CODE PATCH / FILE WRITE] ===\n"
                            )
                        } else if (firstIdx != -1) {
                            currentContent = currentContent.replaceFirst(normSearch, normReplace)
                            appliedCount++
                            logAppender("⚠️ Patch #${idx + 1} in $relativePath matched multiple places; replaced first occurrence.\n")
                        } else {
                            val fuzzyUpdated = applyLineTrimmedMatch(currentContent, normSearch, normReplace)
                            if (fuzzyUpdated != null) {
                                currentContent = fuzzyUpdated
                                appliedCount++
                                logAppender(
                                    "\n=== [CODE PATCH / FILE WRITE] $relativePath (Patch #${idx + 1} - Fuzzy Indentation Match) ===\n" +
                                            "--- REPLACED:\n$normSearch\n+++ WITH:\n$normReplace\n" +
                                            "=== [END CODE PATCH / FILE WRITE] ===\n"
                                )
                            } else {
                                logAppender("❌ Patch #${idx + 1} search pattern not found in $relativePath.\n")
                            }
                        }
                    }

                    if (appliedCount > 0) {
                        FileWriter(file).use { it.write(currentContent) }
                        logAppender("✅ Applied $appliedCount/${patches.size} surgical patch(es) to: $relativePath\n")
                        patchedFiles.add("$relativePath ($appliedCount/${patches.size})")
                        writeSuccess++
                    } else {
                        val fallbackFull = filesToWrite[relativePath]
                        if (!fallbackFull.isNullOrBlank()) {
                            FileWriter(file).use { it.write(fallbackFull) }
                            logAppender("ℹ️ Used full file fallback for: $relativePath\n")
                            fullWrittenFiles.add("$relativePath (fallback)")
                            writeSuccess++
                        } else {
                            failedFiles.add("patch: $relativePath")
                            writeError++
                        }
                    }
                } catch (e: Exception) {
                    logAppender("❌ Failed to patch $relativePath: ${e.message}\n")
                    failedFiles.add("patch: $relativePath")
                    writeError++
                }
            }
        }

        // 2. Full File Writes (for new files or files without patches)
        val remainingFullWrites = filesToWrite.filterKeys { key ->
            !filesToPatch.containsKey(key) && filesToWrite[key]?.isNotBlank() == true
        }
        if (remainingFullWrites.isNotEmpty()) {
            logAppender("Writing Phase: Writing ${remainingFullWrites.size} full file(s).\n")
            remainingFullWrites.forEach { (relativePath, content) ->
                if (relativePath.isBlank()) return@forEach
                val file = File(projectDir, relativePath)
                try {
                    file.parentFile?.mkdirs()
                    FileWriter(file).use { it.write(content) }
                    logAppender(
                        "\n=== [CODE PATCH / FILE WRITE] $relativePath (Full Write) ===\n" +
                                content +
                                "\n=== [END CODE PATCH / FILE WRITE] ===\n"
                    )
                    logAppender("✅ Updated/Created file: $relativePath\n")
                    fullWrittenFiles.add(relativePath)
                    writeSuccess++
                } catch (e: Exception) {
                    logAppender("❌ Failed to write $relativePath: ${e.message}\n")
                    failedFiles.add("write: $relativePath")
                    writeError++
                }
            }
        }

        // 3. Inject or strip the Development Build floating overlay & crash bridge
        try {
            val baseAppName = projectDir.name.substringBeforeLast("_v")
            configureDevBridgeInProject(
                projectDir = projectDir,
                projectName = baseAppName,
                enableDevBridge = isDevBuildEnabled,
                logAppender = logAppender
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to configure AppCoderDevBridge", e)
        }

        logAppender(
            buildString {
                appendLine("\n📋 Apply Summary (Full Write vs. Surgical Patch):")
                if (patchedFiles.isNotEmpty()) {
                    appendLine("• Surgical Patch (${patchedFiles.size}): ${patchedFiles.joinToString(", ")}")
                }
                if (fullWrittenFiles.isNotEmpty()) {
                    appendLine("• Full Write (${fullWrittenFiles.size}): ${fullWrittenFiles.joinToString(", ")}")
                }
                if (deletedFiles.isNotEmpty()) {
                    appendLine("• Deleted (${deletedFiles.size}): ${deletedFiles.joinToString(", ")}")
                }
                if (failedFiles.isNotEmpty()) {
                    appendLine("• Failed (${failedFiles.size}): ${failedFiles.joinToString(", ")}")
                }
            }
        )

        logAppender("--- File System Operations Complete ---\n")
        onComplete(writeSuccess, writeError, deleteSuccess, deleteError)
    }

    /**
     * Matches lines ignoring leading/trailing horizontal whitespace, so minor indentation
     * differences from the LLM do not cause surgical patches to fail.
     */
    private fun applyLineTrimmedMatch(
        fileContent: String,
        searchBlock: String,
        replaceBlock: String
    ): String? {
        val fileLines = fileContent.lines()
        val searchLines = searchBlock.lines().dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        if (searchLines.isEmpty() || searchLines.size > fileLines.size) return null

        val matchedIndices = mutableListOf<Int>()
        outer@ for (i in 0..(fileLines.size - searchLines.size)) {
            for (j in searchLines.indices) {
                if (fileLines[i + j].trim() != searchLines[j].trim()) {
                    continue@outer
                }
            }
            matchedIndices.add(i)
        }

        if (matchedIndices.size != 1) return null

        val startLine = matchedIndices.first()
        val before = fileLines.subList(0, startLine)
        val after = fileLines.subList(startLine + searchLines.size, fileLines.size)
        return (before + replaceBlock.lines() + after).joinToString("\n")
    }

    /**
     * Injects or removes AppCoderDevBridge.kt and its <provider> entry in the generated app's AndroidManifest.xml.
     */
    fun configureDevBridgeInProject(
        projectDir: File,
        projectName: String,
        enableDevBridge: Boolean,
        logAppender: ((String) -> Unit)? = null
    ) {
        val manifestFile = File(projectDir, "app/src/main/AndroidManifest.xml")
        if (!manifestFile.exists()) return

        val packageName = findCommonPackageName(projectDir, projectName, emptyList())
        val packagePath = packageName.replace('.', '/')
        val bridgeFile = File(projectDir, "app/src/main/java/$packagePath/$DEV_BRIDGE_FILENAME")

        var manifestContent = manifestFile.readText()
        // Strip any previous injection block first so we never duplicate it
        manifestContent = manifestContent.replace(
            Regex("""\s*<!-- APPCODER_DEV_BRIDGE_START -->[\s\S]*?<!-- APPCODER_DEV_BRIDGE_END -->"""),
            ""
        )

        if (enableDevBridge) {
            bridgeFile.parentFile?.mkdirs()
            val bridgeCode = DEV_BRIDGE_TEMPLATE
                .replace("{{PACKAGE_NAME}}", packageName)
                .replace("{{PROJECT_NAME}}", projectName)
            bridgeFile.writeText(bridgeCode)

            val providerSnippet = """
                <!-- APPCODER_DEV_BRIDGE_START -->
                <provider
                    android:name="${packageName}.AppCoderInitProvider"
                    android:authorities="${packageName}.appcoderinitprovider"
                    android:exported="false" />
                <!-- APPCODER_DEV_BRIDGE_END -->
            """.trimIndent()

            if (manifestContent.contains("</application>")) {
                manifestContent = manifestContent.replaceFirst(
                    "</application>",
                    "    $providerSnippet\n    </application>"
                )
                manifestFile.writeText(manifestContent)
                logAppender?.invoke("🐞 Injected AppCoder Dev Bridge (floating AI button & crash reporter).\n")
            }
        } else {
            if (bridgeFile.exists()) bridgeFile.delete()
            manifestFile.writeText(manifestContent)
            logAppender?.invoke("📦 Stripped AppCoder Dev Bridge for clean release build.\n")
        }
    }

    // Helper to find a common package name
    fun findCommonPackageName(projectDir: File?, appName: String, codeFileContents: Collection<String>): String {
        // 1. Try from app/build.gradle.kts or app/build.gradle namespace
        projectDir?.let {
            val ktsFile = File(it, "app/build.gradle.kts")
            val groovyFile = File(it, "app/build.gradle")
            val gradleFile = if (ktsFile.exists()) ktsFile else if (groovyFile.exists()) groovyFile else null
            if (gradleFile != null) {
                try {
                    val content = gradleFile.readText()
                    Regex("""namespace\s*=?\s*["']([^"']+)["']""").find(content)?.groupValues?.get(1)?.let { ns ->
                        if (ns.isNotBlank()) return ns
                    }
                } catch (_: Exception) {}
            }

            // 2. Try from AndroidManifest.xml
            val manifestFile = File(it, "app/src/main/AndroidManifest.xml")
            if (manifestFile.exists()) {
                try {
                    val manifestContent = FileReader(manifestFile).use { reader -> reader.readText() }
                    Regex("""package="([^"]+)"""").find(manifestContent)?.groupValues?.get(1)?.let { packageName ->
                        if (packageName.isNotBlank()) return packageName
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "Could not read AndroidManifest.xml to find package name", e)
                }
            }
        }

        // 3. Try from existing code files
        for (content in codeFileContents) {
            Regex("""^\s*package\s+([a-zA-Z0-9_.]+)""").find(content)?.groupValues?.get(1)?.let { packageName ->
                if (packageName.isNotBlank() && !packageName.startsWith("java.") && !packageName.startsWith("javax.") && !packageName.startsWith("android.")) {
                    return packageName
                }
            }
        }

        // 4. Scan first Kotlin/Java file in app/src/main/java
        projectDir?.let {
            val javaDir = File(it, "app/src/main/java")
            if (javaDir.exists()) {
                javaDir.walkTopDown().firstOrNull { f -> f.isFile && (f.extension == "kt" || f.extension == "java") && f.name != DEV_BRIDGE_FILENAME }?.let { f ->
                    try {
                        Regex("""^\s*package\s+([a-zA-Z0-9_.]+)""", RegexOption.MULTILINE).find(f.readText())?.groupValues?.get(1)?.let { pkg ->
                            if (pkg.isNotBlank()) return pkg
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        // 5. Generate a default based on appName
        val sanitizedAppName = appName.filter { it.isLetterOrDigit() }.lowercase(Locale.getDefault()).ifEmpty { "myapp" }
        return "com.example.$sanitizedAppName"
    }

    /**
     * Extracts only actionable compiler errors (Kotlin, Java, AAPT/XML, Gradle dependency errors)
     * and strips daemon logs, stack traces, and boilerplate to keep LLM context minimal.
     */
    fun extractRelevantCompilerErrors(rawOutput: String, maxChars: Int = 2500): String {
        if (rawOutput.isBlank()) return "Unknown build failure (no log output)."

        val lines = rawOutput.lines()
        val errorLines = mutableListOf<String>()

        val errorPatterns = listOf(
            Regex("""^e:\s+.*"""),
            Regex(""".*error:\s+.*"""),
            Regex(""".*AAPT:\s+error:.*""", RegexOption.IGNORE_CASE),
            Regex(""".*Execution failed for task.*"""),
            Regex(""".*Unresolved reference.*"""),
            Regex(""".*Type mismatch.*"""),
            Regex(""".*Manifest merger failed.*""", RegexOption.IGNORE_CASE),
            Regex("""FAILURE:\s+Build failed with an exception\..*""")
        )

        var captureNextCount = 0

        for (line in lines) {
            val trimmed = line.trim()

            if (trimmed.startsWith("at org.gradle.") ||
                trimmed.startsWith("at java.") ||
                trimmed.startsWith("at com.android.tools.") ||
                trimmed.startsWith("Caused by: org.gradle.") ||
                trimmed.contains("WorkerExecutor") ||
                trimmed.contains("Problems report is available") ||
                trimmed.contains("Deprecated Gradle features were used") ||
                trimmed.contains("BUILD FAILED in")
            ) {
                continue
            }

            val matchesError = errorPatterns.any { it.containsMatchIn(trimmed) }
            if (matchesError) {
                errorLines.add(trimmed)
                captureNextCount = 2
            } else if (captureNextCount > 0) {
                errorLines.add(trimmed)
                captureNextCount--
            }
        }

        val result = if (errorLines.isNotEmpty()) {
            errorLines.distinct().joinToString("\n")
        } else {
            lines.filter { it.contains("error", ignoreCase = true) || it.contains("failed", ignoreCase = true) }
                .take(15)
                .joinToString("\n")
        }

        return result.take(maxChars).trim()
    }

    // =========================================================================
    // Point C: Per-Project .appcoder/meta.json & 1-Click App Share (.appcoder.zip)
    // =========================================================================

    fun saveProjectMeta(projectDir: File, baseAppName: String, promptUsed: String) {
        try {
            val metaDir = File(projectDir, META_DIR_NAME).apply { mkdirs() }
            val metaFile = File(metaDir, META_FILE_NAME)
            val existing = loadProjectMeta(projectDir)

            val initialPrompt = if (existing?.initialPrompt.isNullOrBlank()) promptUsed else existing!!.initialPrompt
            val updatedHistory = (existing?.history ?: emptyList()).toMutableList().apply {
                if (promptUsed.isNotBlank() && lastOrNull() != promptUsed) add(promptUsed)
            }

            val createdAt = existing?.createdAtMs?.takeIf { it > 0L } ?: System.currentTimeMillis()

            val json = JSONObject().apply {
                put("baseAppName", baseAppName)
                put("initialPrompt", initialPrompt)
                put("lastPrompt", promptUsed)
                put("devBuildEnabled", isDevBuildEnabled)
                put("history", JSONArray(updatedHistory))
                put("createdAtMs", createdAt)
            }
            metaFile.writeText(json.toString(2))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save project meta.json", e)
        }
    }

    fun loadProjectMeta(projectDir: File): ProjectMeta? {
        val metaFile = File(File(projectDir, META_DIR_NAME), META_FILE_NAME)
        if (!metaFile.exists()) return null
        return try {
            val json = JSONObject(metaFile.readText())
            val historyArr = json.optJSONArray("history")
            val historyList = mutableListOf<String>()
            if (historyArr != null) {
                for (i in 0 until historyArr.length()) {
                    historyList.add(historyArr.optString(i))
                }
            }
            ProjectMeta(
                baseAppName = json.optString("baseAppName", projectDir.name.substringBeforeLast("_v")),
                initialPrompt = json.optString("initialPrompt", ""),
                lastPrompt = json.optString("lastPrompt", ""),
                devBuildEnabled = json.optBoolean("devBuildEnabled", true),
                history = historyList,
                createdAtMs = json.optLong("createdAtMs", 0L)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load project meta.json", e)
            null
        }
    }

    /**
     * Packages the project source files + .appcoder/meta.json (skipping heavy build/.gradle folders)
     * into a tiny <500KB .appcoder.zip file and launches Android's Share Sheet.
     */
    fun shareProjectAsZip(context: Context, projectDir: File) {
        val exportDir = File(context.cacheDir, "shared_projects").apply { mkdirs() }
        val zipFile = File(exportDir, "${projectDir.name}.appcoder.zip")
        if (zipFile.exists()) zipFile.delete()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            projectDir.walkTopDown()
                .onEnter { dir -> dir.name !in arrayOf("build", ".gradle", ".git", ".idea", "generated", "obj", "bin") }
                .filter { it.isFile && it.name != "local.properties" && !it.name.endsWith(".apk") }
                .forEach { file ->
                    val entryName = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(file).use { fis -> fis.copyTo(zos) }
                    zos.closeEntry()
                }
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.providers.fileprovider",
            zipFile
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "AppCoder Project: ${projectDir.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share AppCoder Project"))
    }

    /**
     * Imports a shared .appcoder.zip file into projectsBaseDir so another AppCoder user can open and modify it.
     */
    fun importProjectFromZip(zipInputStream: ZipInputStream, targetProjectDir: File): Boolean {
        return try {
            targetProjectDir.mkdirs()
            var entry: ZipEntry? = zipInputStream.nextEntry
            while (entry != null) {
                val outFile = File(targetProjectDir, entry.name)
                // Prevent Zip Slip vulnerability
                if (!outFile.canonicalPath.startsWith(targetProjectDir.canonicalPath)) {
                    throw SecurityException("Zip entry outside target dir: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos -> zipInputStream.copyTo(fos) }
                }
                zipInputStream.closeEntry()
                entry = zipInputStream.nextEntry
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import project zip", e)
            false
        }
    }

    private val DEV_BRIDGE_TEMPLATE = """
package {{PACKAGE_NAME}}

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.math.abs
import kotlin.system.exitProcess

class AppCoderInitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = context?.applicationContext as? Application ?: return false
        AppCoderDevBridge.install(app)
        return true
    }
    override fun query(u: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, sa: Array<out String>?): Int = 0
}

object AppCoderDevBridge {
    private const val APPCODER_PACKAGE = "com.itsaky.androidide"
    private const val APPCODER_AI_ACTIVITY = "com.itsaky.androidide.dialogs.FileEditorActivity"
    private const val ACTION_DEV_BRIDGE_REPORT = "com.itsaky.androidide.ACTION_DEV_BRIDGE_REPORT"
    private const val PROJECT_NAME = "{{PROJECT_NAME}}"
    private const val OVERLAY_TAG = "AppCoderFloatingOverlayTag"
    private val startupCheckScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    fun install(app: Application) {
        installCrashHandler(app)
        installFloatingOverlay(app)
    }

    private fun installCrashHandler(app: Application) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stackTrace = sw.toString().take(3500)
                val logcat = collectOwnLogcat(maxLines = 120).takeLast(2500)
                sendTelemetryToAppCoder(app, isCrash = true, crashStack = stackTrace, logcat = logcat)
            } catch (_: Throwable) {
            } finally {
                Thread.sleep(300)
                defaultHandler?.uncaughtException(thread, throwable) ?: run {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
        }
    }

    private fun installFloatingOverlay(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                attachOverlayButtonIfNeeded(activity)
                scheduleStartupLogCheck(activity)
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun scheduleStartupLogCheck(activity: Activity) {
        if (!startupCheckScheduled.compareAndSet(false, true)) return
        val actRef = java.lang.ref.WeakReference(activity)
        Thread {
            try {
                Thread.sleep(2500)
                val pid = Process.myPid().toString()
                val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "--pid=${'$'}{'$'}pid", "*:E"))
                val lines = BufferedReader(InputStreamReader(process.inputStream)).use { it.readLines() }
                val hasStartupError = lines.any { line ->
                    line.contains("FATAL EXCEPTION") ||
                        line.contains("AndroidRuntime") ||
                        line.contains("ViewRootImpl") ||
                        line.contains(" E/")
                }
                if (hasStartupError) {
                    val act = actRef.get() ?: return@Thread
                    if (act.isFinishing || act.isDestroyed) return@Thread
                    val decor = act.window?.decorView as? FrameLayout ?: return@Thread
                    decor.post {
                        val badge = decor.findViewWithTag<TextView>(OVERLAY_TAG) ?: return@post
                        val dp = { v: Float ->
                            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.resources.displayMetrics).toInt()
                        }
                        badge.text = "🐞 Fix!"
                        badge.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(20f).toFloat()
                            setColor(Color.parseColor("#E6B91C1C"))
                            setStroke(dp(1.5f), Color.parseColor("#FCA5A5"))
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun attachOverlayButtonIfNeeded(activity: Activity) {
        val decorView = activity.window?.decorView as? FrameLayout ?: return
        if (decorView.findViewWithTag<View>(OVERLAY_TAG) != null) return

        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, activity.resources.displayMetrics).toInt()
        }

        val badge = TextView(activity).apply {
            tag = OVERLAY_TAG
            text = "🐞 AI Fix"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            elevation = dp(8f).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20f).toFloat()
                setColor(Color.parseColor("#CC1E293B"))
                setStroke(dp(1f), Color.parseColor("#38BDF8"))
            }
        }

        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = dp(64f)
            marginEnd = dp(16f)
        }

        var dX = 0f
        var dY = 0f
        var downRawX = 0f
        var downRawY = 0f

        badge.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dX = view.x - event.rawX
                    dY = view.y - event.rawY
                    downRawX = event.rawX
                    downRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    view.animate().x(event.rawX + dX).y(event.rawY + dY).setDuration(0).start()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - downRawX) > dp(10f) || abs(event.rawY - downRawY) > dp(10f)
                    if (!moved) {
                        Thread {
                            val logs = collectOwnLogcat(maxLines = 120).takeLast(2500)
                            decorView.post {
                                sendTelemetryToAppCoder(activity, isCrash = false, crashStack = null, logcat = logs)
                            }
                        }.start()
                    }
                    true
                }
                else -> false
            }
        }

        decorView.post {
            if (decorView.findViewWithTag<View>(OVERLAY_TAG) == null) {
                decorView.addView(badge, params)
            }
        }
    }

    private fun collectOwnLogcat(maxLines: Int): String {
        return try {
            val pid = Process.myPid().toString()
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "--pid=${'$'}{'$'}pid"))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            reader.readLines().takeLast(maxLines).joinToString("\n")
        } catch (e: Exception) {
            "Failed to read Logcat: ${'$'}{'$'}{e.message}"
        }
    }

    private fun sendTelemetryToAppCoder(context: Context, isCrash: Boolean, crashStack: String?, logcat: String) {
        val safeStack = (crashStack ?: "").take(3500)
        val safeLogcat = logcat.takeLast(2500)

        if (isCrash) {
            try {
                val broadcast = Intent(ACTION_DEV_BRIDGE_REPORT).apply {
                    setPackage(APPCODER_PACKAGE)
                    putExtra("EXTRA_PREFILL_APP_NAME", PROJECT_NAME)
                    putExtra("EXTRA_IS_RUNTIME_CRASH", true)
                    putExtra("EXTRA_RUNTIME_CRASH_STACK", safeStack)
                    putExtra("EXTRA_RUNTIME_LOGCAT", safeLogcat)
                }
                context.sendBroadcast(broadcast)
            } catch (_: Throwable) {}
        }

        try {
            val intent = Intent().apply {
                setClassName(APPCODER_PACKAGE, APPCODER_AI_ACTIVITY)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("EXTRA_PREFILL_APP_NAME", PROJECT_NAME)
                putExtra("EXTRA_FROM_DEV_BRIDGE", true)
                putExtra("EXTRA_IS_RUNTIME_CRASH", isCrash)
                putExtra("EXTRA_RUNTIME_CRASH_STACK", safeStack)
                putExtra("EXTRA_RUNTIME_LOGCAT", safeLogcat)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {}
    }
}
""".trimIndent()
}