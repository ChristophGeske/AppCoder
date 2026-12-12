package com.itsaky.androidide.appcoder.bundle

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.itsaky.androidide.appcoder.docs.MultiTreeArchitectureBuilder
import com.itsaky.androidide.dialogs.ProjectFileUtils
import java.io.File

object ProjectBundleShareHelper {

    fun shareProjectAsTextBundle(
        context: Context,
        projectsBaseDir: File?,
        projectDir: File,
        appName: String,
        appDescription: String
    ) {
        try {
            val text = ProjectBundleCodec.exportProjectToText(projectDir, appName, appDescription)
            val safeName = ProjectBundleCodec.sanitizeAppName(appName)
            val fileName = "${safeName}_code_and_docs.txt"

            val candidateDirs = listOfNotNull(
                File(context.cacheDir, "shared_bundles"),
                projectsBaseDir?.let { File(it, ".shared_bundles") }
            )

            var shareUri: Uri? = null
            for (dir in candidateDirs) {
                dir.mkdirs()
                val outFile = File(dir, fileName)
                outFile.writeText(text)
                shareUri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.providers.fileprovider", outFile)
                }.getOrNull()
                if (shareUri != null) break
            }

            if (shareUri == null) {
                Toast.makeText(context, "Could not create shareable .txt bundle URI.", Toast.LENGTH_LONG).show()
                return
            }

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                putExtra(Intent.EXTRA_SUBJECT, "$appName — AppCoder Source + Architecture Docs")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "AppCoder bundle for '$appName' (includes full source code + APPCODER_DOCS.md). Open this .txt file in AppCoder to build or customize it!"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Share $appName Code + Docs (.txt)").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun importFromDocumentUri(
        context: Context,
        uri: Uri,
        projectsBaseDir: File
    ): ImportedBundleResult {
        val rawText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalStateException("Could not read selected file.")
        return ProjectBundleCodec.importFromBundleText(rawText, projectsBaseDir)
    }

    fun importFromTreeUri(
        context: Context,
        treeUri: Uri,
        projectsBaseDir: File
    ): ImportedBundleResult {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("Could not open selected folder.")
        val rawName = (rootDoc.name ?: "ImportedFolderApp").substringBeforeLast("_v")
        val resolvedAppName = ProjectBundleCodec.sanitizeAppName(rawName)
        val targetProjectDir = File(projectsBaseDir, resolvedAppName)
        if (!targetProjectDir.exists()) targetProjectDir.mkdirs()

        val skippedDirs = setOf(".git", ".gradle", "build", ".idea", ".cxx")
        var copiedCount = 0
        var hadDocs = false

        fun copyTreeRecursive(doc: DocumentFile, relPrefix: String) {
            for (child in doc.listFiles()) {
                val name = child.name ?: continue
                if (child.isDirectory) {
                    if (name in skippedDirs) continue
                    val nextPrefix = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
                    copyTreeRecursive(child, nextPrefix)
                } else if (child.isFile) {
                    val relPath = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
                    val outFile = File(targetProjectDir, relPath)
                    outFile.parentFile?.mkdirs()
                    context.contentResolver.openInputStream(child.uri)?.use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    copiedCount++
                    if (relPath == MultiTreeArchitectureBuilder.DOCS_FILE_NAME) hadDocs = true
                }
            }
        }

        copyTreeRecursive(rootDoc, "")
        require(copiedCount > 0) { "Selected folder contained no files." }

        val meta = ProjectBundleCodec.readProjectMeta(targetProjectDir)
        if (!hadDocs) {
            MultiTreeArchitectureBuilder.writeDocsFile(targetProjectDir, resolvedAppName, meta.second)
        }
        ProjectFileUtils.saveProjectMeta(targetProjectDir, resolvedAppName, meta.second)

        return ImportedBundleResult(
            appName = resolvedAppName,
            appDescription = meta.second,
            projectDir = targetProjectDir,
            importedFileCount = copiedCount,
            hadDocsFile = hadDocs
        )
    }
}