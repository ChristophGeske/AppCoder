package com.itsaky.androidide.appcoder.bundle

import com.itsaky.androidide.appcoder.docs.MultiTreeArchitectureBuilder
import com.itsaky.androidide.dialogs.ProjectFileUtils
import java.io.File

data class ImportedBundleResult(
    val appName: String,
    val appDescription: String,
    val projectDir: File,
    val importedFileCount: Int,
    val hadDocsFile: Boolean
)

object ProjectBundleCodec {

    const val BUNDLE_HEADER = "===APPCODER_BUNDLE_V1==="
    const val BUNDLE_FOOTER = "===END_APPCODER_BUNDLE==="
    private const val FILE_START_PREFIX = "===BUNDLE_FILE:"
    private const val FILE_END_TAG = "===END_BUNDLE_FILE==="
    private const val MAX_SINGLE_EXPORT_FILE_BYTES = 512 * 1024L // 512 KB per text file

    private val TEXT_EXTENSIONS = setOf(
        "kt", "java", "xml", "gradle", "kts", "properties",
        "json", "txt", "md", "pro", "gitignore", "html", "css", "js", "svg"
    )

    fun exportProjectToText(
        projectDir: File,
        appName: String,
        appDescription: String
    ): String {
        val cleanName = appName.trim().ifBlank { projectDir.name.substringBeforeLast("_v") }
        val cleanDesc = appDescription.trim()

        // Ensure APPCODER_DOCS.md is up to date before bundling
        MultiTreeArchitectureBuilder.writeDocsFile(projectDir, cleanName, cleanDesc)

        val allRelPaths = (listOf(MultiTreeArchitectureBuilder.DOCS_FILE_NAME) +
                ProjectFileUtils.scanProjectFiles(projectDir))
            .distinct()
            .filterNot { it.startsWith(".") }

        return buildString {
            appendLine(BUNDLE_HEADER)
            appendLine("APP_NAME: $cleanName")
            appendLine("APP_DESCRIPTION: ${cleanDesc.replace("\n", "\\n")}")
            appendLine("FILE_COUNT: ${allRelPaths.size}")
            appendLine()

            for (relPath in allRelPaths) {
                val file = File(projectDir, relPath)
                if (!file.isFile) continue
                val ext = file.extension.lowercase()
                if (ext !in TEXT_EXTENSIONS && file.name != "gradlew") continue
                if (file.length() > MAX_SINGLE_EXPORT_FILE_BYTES) continue

                val content = runCatching { file.readText() }.getOrNull() ?: continue
                appendLine("$FILE_START_PREFIX $relPath ===")
                appendLine(content.trimEnd('\r', '\n'))
                appendLine(FILE_END_TAG)
                appendLine()
            }

            appendLine(BUNDLE_FOOTER)
        }
    }

    fun importFromBundleText(
        bundleText: String,
        projectsBaseDir: File,
        overrideAppName: String? = null
    ): ImportedBundleResult {
        val normalized = bundleText.replace("\r\n", "\n")
        require(normalized.contains(BUNDLE_HEADER)) {
            "Not a valid AppCoder .txt bundle (missing $BUNDLE_HEADER)."
        }

        val headerAppName = Regex("""^APP_NAME:\s*(.+)$""", RegexOption.MULTILINE)
            .find(normalized)?.groupValues?.get(1)?.trim().orEmpty()
        val headerDesc = Regex("""^APP_DESCRIPTION:\s*(.*)$""", RegexOption.MULTILINE)
            .find(normalized)?.groupValues?.get(1)?.trim()?.replace("\\n", "\n").orEmpty()

        val resolvedAppName = sanitizeAppName(
            overrideAppName?.takeIf { it.isNotBlank() }
                ?: headerAppName.ifBlank { "ImportedApp" }
        )

        val targetProjectDir = File(projectsBaseDir, resolvedAppName)
        if (!targetProjectDir.exists()) targetProjectDir.mkdirs()

        val fileBlockRegex = Regex(
            """===BUNDLE_FILE:\s*([^\n=]+?)\s*===\n(.*?)\n===END_BUNDLE_FILE===""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )

        var writtenCount = 0
        var hadDocs = false

        for (match in fileBlockRegex.findAll(normalized)) {
            val relPath = match.groupValues[1].trim().removePrefix("/")
            if (!isSafeRelativePath(relPath)) continue
            val content = match.groupValues[2]
            val outFile = File(targetProjectDir, relPath)
            outFile.parentFile?.mkdirs()
            outFile.writeText(content)
            writtenCount++
            if (relPath == MultiTreeArchitectureBuilder.DOCS_FILE_NAME) {
                hadDocs = true
            }
        }

        require(writtenCount > 0) {
            "The selected .txt bundle did not contain any valid project files."
        }

        if (!hadDocs) {
            MultiTreeArchitectureBuilder.writeDocsFile(targetProjectDir, resolvedAppName, headerDesc)
        }
        ProjectFileUtils.saveProjectMeta(targetProjectDir, resolvedAppName, headerDesc)

        return ImportedBundleResult(
            appName = resolvedAppName,
            appDescription = headerDesc,
            projectDir = targetProjectDir,
            importedFileCount = writtenCount,
            hadDocsFile = hadDocs
        )
    }

    fun importFromDirectory(
        sourceDir: File,
        projectsBaseDir: File,
        overrideAppName: String? = null
    ): ImportedBundleResult {
        require(sourceDir.exists() && sourceDir.isDirectory) {
            "Selected folder does not exist."
        }
        val rawName = overrideAppName?.takeIf { it.isNotBlank() }
            ?: sourceDir.name.substringBeforeLast("_v")
        val resolvedAppName = sanitizeAppName(rawName)
        val targetProjectDir = File(projectsBaseDir, resolvedAppName)
        if (!targetProjectDir.exists()) targetProjectDir.mkdirs()

        val skippedDirs = setOf(".git", ".gradle", "build", ".idea", ".cxx")
        var copiedCount = 0
        var hadDocs = false

        sourceDir.walkTopDown()
            .onEnter { dir -> dir.name !in skippedDirs }
            .forEach { file ->
                if (!file.isFile) return@forEach
                val rel = file.relativeTo(sourceDir).path.replace('\\', '/')
                if (!isSafeRelativePath(rel)) return@forEach
                val dest = File(targetProjectDir, rel)
                dest.parentFile?.mkdirs()
                file.copyTo(dest, overwrite = true)
                copiedCount++
                if (rel == MultiTreeArchitectureBuilder.DOCS_FILE_NAME) hadDocs = true
            }

        require(copiedCount > 0) { "The selected folder contained no files to import." }

        val existingMeta = readProjectMeta(targetProjectDir)
        val desc = existingMeta.second
        if (!hadDocs) {
            MultiTreeArchitectureBuilder.writeDocsFile(targetProjectDir, resolvedAppName, desc)
        }
        ProjectFileUtils.saveProjectMeta(targetProjectDir, resolvedAppName, desc)

        return ImportedBundleResult(
            appName = resolvedAppName,
            appDescription = desc,
            projectDir = targetProjectDir,
            importedFileCount = copiedCount,
            hadDocsFile = hadDocs
        )
    }

    fun readProjectMeta(projectDir: File): Pair<String, String> {
        val fallbackName = projectDir.name.substringBeforeLast("_v")
        val metaCandidates = listOf(".appcoder_meta.json", "appcoder_meta.json", ".project_meta.json")
        for (fileName in metaCandidates) {
            val metaFile = File(projectDir, fileName)
            if (metaFile.isFile) {
                val json = runCatching { org.json.JSONObject(metaFile.readText()) }.getOrNull()
                if (json != null) {
                    val name = json.optString("appName", json.optString("name", "")).trim().ifBlank { fallbackName }
                    val desc = json.optString("appDescription", json.optString("description", "")).trim()
                    return name to desc
                }
            }
        }
        val docsFile = File(projectDir, MultiTreeArchitectureBuilder.DOCS_FILE_NAME)
        if (docsFile.isFile) {
            val docsText = runCatching { docsFile.readText() }.getOrDefault("")
            val goalMatch = Regex("""## App Goal\s*\n(.*?)(?:\n## |\z)""", RegexOption.DOT_MATCHES_ALL)
                .find(docsText)
            val desc = goalMatch?.groupValues?.get(1)?.trim().orEmpty()
            if (desc.isNotBlank()) return fallbackName to desc
        }
        return fallbackName to ""
    }

    fun sanitizeAppName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.ifBlank { "ImportedApp" }
    }

    private fun isSafeRelativePath(relPath: String): Boolean {
        if (relPath.isBlank() || relPath.startsWith("/")) return false
        val segments = relPath.split('/', '\\')
        return segments.none { it == ".." || it.isBlank() }
    }
}