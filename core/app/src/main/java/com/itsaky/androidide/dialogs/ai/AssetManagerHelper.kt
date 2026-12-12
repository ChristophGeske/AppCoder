package com.itsaky.androidide.dialogs.ai

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AssetDownloadRequest(
    val targetPath: String,
    val url: String
)

data class UserAssetRequest(
    val targetDir: String = "app/src/main/res/drawable",
    val allowMultiple: Boolean = true,
    val includeImagesForModel: Boolean = false,
    val prompt: String = "Select images or files to include in your app"
)

data class AssetDownloadFailure(
    val targetPath: String,
    val url: String,
    val reason: String
)

data class AssetDownloadBatchResult(
    val succeededPaths: List<String>,
    val failures: List<AssetDownloadFailure>
)

object AssetManagerHelper {

    private const val MAX_DOWNLOAD_BYTES = 15L * 1024L * 1024L // 15 MB per asset
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    private val AUDIO_EXTENSIONS = setOf("mp3", "ogg", "wav", "m4a", "aac")

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /**
     * Converts any filename into a valid Android res/drawable or res/raw filename
     * (lowercase [a-z0-9_], never starts with a digit, normalizes .jpeg -> .jpg).
     */
    fun sanitizeAndroidResourceFileName(rawFileName: String, fallbackExt: String = "png"): String {
        val baseFile = rawFileName.substringAfterLast('/').substringAfterLast('\\').trim()
        val dotIdx = baseFile.lastIndexOf('.')
        val rawStem = if (dotIdx > 0) baseFile.substring(0, dotIdx) else baseFile
        val rawExt = if (dotIdx > 0 && dotIdx < baseFile.lastIndex) {
            baseFile.substring(dotIdx + 1).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
        } else {
            ""
        }

        val normalizedExt = when {
            rawExt == "jpeg" -> "jpg"
            rawExt.isNotBlank() -> rawExt
            else -> fallbackExt.lowercase(Locale.ROOT).ifBlank { "png" }
        }

        var cleanStem = rawStem
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')

        if (cleanStem.isBlank()) {
            cleanStem = "asset_file"
        } else if (cleanStem.first().isDigit()) {
            cleanStem = "asset_$cleanStem"
        }

        return "$cleanStem.$normalizedExt"
    }

    /**
     * Validates that [targetPath] stays safely inside app/src/main/res/ or app/src/main/assets/
     * and auto-sanitizes the filename for Android resource directories.
     */
    fun validateAndResolveTargetFile(projectDir: File, targetPath: String): Pair<File, String>? {
        val normalized = targetPath.trim().replace('\\', '/').trimStart('/')
        if (normalized.isBlank() || normalized.contains("..")) return null

        val isRes = normalized.startsWith("app/src/main/res/")
        val isAssets = normalized.startsWith("app/src/main/assets/")
        if (!isRes && !isAssets) return null

        val finalRelPath = if (isRes) {
            val slashIdx = normalized.lastIndexOf('/')
            if (slashIdx <= "app/src/main/res/".length - 1) return null
            val dirPart = normalized.substring(0, slashIdx)
            val filePart = normalized.substring(slashIdx + 1)
            val safeName = sanitizeAndroidResourceFileName(filePart)
            "$dirPart/$safeName"
        } else {
            normalized
        }

        val resolved = File(projectDir, finalRelPath)
        val canonicalProject = runCatching { projectDir.canonicalPath }.getOrNull() ?: return null
        val canonicalTarget = runCatching { resolved.canonicalPath }.getOrNull() ?: return null
        if (!canonicalTarget.startsWith(canonicalProject + File.separator)) return null

        return resolved to finalRelPath
    }

    fun formatResourceReference(relativePath: String): String {
        val norm = relativePath.replace('\\', '/')
        val fileName = norm.substringAfterLast('/')
        val stem = fileName.substringBeforeLast('.')
        return when {
            norm.startsWith("app/src/main/res/drawable") -> "$norm (R.drawable.$stem)"
            norm.startsWith("app/src/main/res/raw") -> "$norm (R.raw.$stem)"
            norm.startsWith("app/src/main/assets/") -> {
                val assetSub = norm.removePrefix("app/src/main/assets/")
                "$norm (assets.open(\"$assetSub\"))"
            }
            else -> norm
        }
    }

    fun listProjectAssets(projectDir: File?): List<String> {
        if (projectDir == null || !projectDir.exists() || !projectDir.isDirectory) return emptyList()
        val found = mutableListOf<String>()

        val resDir = File(projectDir, "app/src/main/res")
        if (resDir.isDirectory) {
            resDir.listFiles { f ->
                f.isDirectory && (f.name.startsWith("drawable") || f.name.startsWith("raw"))
            }?.sortedBy { it.name }?.forEach { subDir ->
                subDir.listFiles { f -> f.isFile && !f.name.startsWith(".") }
                    ?.sortedBy { it.name }
                    ?.forEach { file ->
                        val ext = file.extension.lowercase(Locale.ROOT)
                        if (ext != "xml" || subDir.name.startsWith("raw")) {
                            val rel = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
                            found.add(formatResourceReference(rel))
                        }
                    }
            }
        }

        val assetsDir = File(projectDir, "app/src/main/assets")
        if (assetsDir.isDirectory) {
            assetsDir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".") }
                .sortedBy { it.path }
                .forEach { file ->
                    val rel = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
                    found.add(formatResourceReference(rel))
                }
        }

        return found
    }

    /**
     * Downloads online free assets into the project.
     * Token-saving design: when all downloads succeed, callers send NOTHING back to the LLM.
     * Only failures are reported back via [formatFailuresForLlm].
     */
    fun downloadAssets(
        projectDir: File,
        requests: List<AssetDownloadRequest>,
        httpClient: OkHttpClient = defaultHttpClient
    ): AssetDownloadBatchResult {
        val succeeded = mutableListOf<String>()
        val failures = mutableListOf<AssetDownloadFailure>()

        for (req in requests) {
            val cleanUrl = req.url.trim()
            if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true)) {
                failures.add(AssetDownloadFailure(req.targetPath, cleanUrl, "URL must start with https:// or http://"))
                continue
            }

            val resolvedPair = validateAndResolveTargetFile(projectDir, req.targetPath)
            if (resolvedPair == null) {
                failures.add(
                    AssetDownloadFailure(
                        req.targetPath,
                        cleanUrl,
                        "Target path must be inside app/src/main/res/drawable/, app/src/main/res/raw/, or app/src/main/assets/."
                    )
                )
                continue
            }

            val (targetFile, finalRelPath) = resolvedPair
            try {
                val httpReq = Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", "AppCoder-Android/2.0")
                    .get()
                    .build()

                httpClient.newCall(httpReq).execute().use { response ->
                    if (!response.isSuccessful) {
                        failures.add(AssetDownloadFailure(finalRelPath, cleanUrl, "HTTP ${response.code}"))
                        return@use
                    }

                    val body = response.body
                    if (body == null) {
                        failures.add(AssetDownloadFailure(finalRelPath, cleanUrl, "Empty response body"))
                        return@use
                    }

                    val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                    val targetExt = targetFile.extension.lowercase(Locale.ROOT)
                    if ((targetExt in IMAGE_EXTENSIONS || targetExt in AUDIO_EXTENSIONS) &&
                        (contentType.contains("text/html") || contentType.contains("application/xhtml"))
                    ) {
                        failures.add(
                            AssetDownloadFailure(
                                finalRelPath,
                                cleanUrl,
                                "URL returned an HTML webpage instead of a direct .$targetExt file"
                            )
                        )
                        return@use
                    }

                    val declaredLength = body.contentLength()
                    if (declaredLength > MAX_DOWNLOAD_BYTES) {
                        failures.add(AssetDownloadFailure(finalRelPath, cleanUrl, "File exceeds 15 MB limit"))
                        return@use
                    }

                    targetFile.parentFile?.mkdirs()
                    val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
                    var totalRead = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                totalRead += read
                                if (totalRead > MAX_DOWNLOAD_BYTES) {
                                    tempFile.delete()
                                    failures.add(AssetDownloadFailure(finalRelPath, cleanUrl, "File exceeds 15 MB limit"))
                                    return@use
                                }
                                output.write(buf, 0, read)
                            }
                        }
                    }

                    if (totalRead == 0L) {
                        tempFile.delete()
                        failures.add(AssetDownloadFailure(finalRelPath, cleanUrl, "Downloaded file was 0 bytes"))
                        return@use
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                    succeeded.add(finalRelPath)
                }
            } catch (e: Exception) {
                failures.add(AssetDownloadFailure(finalRelPath, cleanUrl, e.message ?: "Network/IO error"))
            }
        }

        return AssetDownloadBatchResult(succeeded, failures)
    }

    fun formatFailuresForLlm(
        failures: List<AssetDownloadFailure>,
        succeededPaths: List<String> = emptyList()
    ): String = buildString {
        appendLine("ASSET DOWNLOAD FAILED (only failed assets are listed — any other requested assets succeeded and are already on disk):")
        failures.forEach { f ->
            appendLine("• ${f.targetPath} | ${f.url} -> FAILED:${f.reason}")
        }
        if (succeededPaths.isNotEmpty()) {
            appendLine()
            appendLine("Already downloaded successfully (do NOT re-download): ${succeededPaths.joinToString(", ")}")
        }
        appendLine()
        append("Please provide working direct-download URLs for the failed asset(s) using ===DOWNLOAD_ASSET: path | url===, or generate vector XML drawables / procedural Canvas graphics instead.")
    }

    fun importUserUrisToProject(
        context: Context,
        projectDir: File,
        uris: List<Uri>,
        requestedTargetDir: String = "app/src/main/res/drawable"
    ): List<File> {
        val cleanTargetDir = requestedTargetDir.trim().replace('\\', '/').trim('/').let { dir ->
            when {
                dir.startsWith("app/src/main/res/") || dir.startsWith("app/src/main/assets") -> dir
                dir.startsWith("res/") -> "app/src/main/$dir"
                dir == "drawable" || dir == "raw" -> "app/src/main/res/$dir"
                dir == "assets" -> "app/src/main/assets"
                else -> "app/src/main/res/drawable"
            }
        }

        val resolver = context.contentResolver
        val savedFiles = mutableListOf<File>()

        for ((index, uri) in uris.withIndex()) {
            try {
                val mime = resolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
                val inferredExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                    ?: when {
                        mime.contains("png") -> "png"
                        mime.contains("webp") -> "webp"
                        mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
                        mime.contains("ogg") -> "ogg"
                        mime.contains("wav") -> "wav"
                        else -> "jpg"
                    }

                val displayName = queryDisplayName(context, uri) ?: "user_asset_${index + 1}.$inferredExt"

                // Auto-route audio files to res/raw if user picked audio while default dir was res/drawable
                val effectiveDir = if (cleanTargetDir == "app/src/main/res/drawable" &&
                    (mime.startsWith("audio/") || displayName.substringAfterLast('.', "").lowercase(Locale.ROOT) in AUDIO_EXTENSIONS)
                ) {
                    "app/src/main/res/raw"
                } else {
                    cleanTargetDir
                }

                val destDir = File(projectDir, effectiveDir).apply { mkdirs() }
                val safeName = if (effectiveDir.startsWith("app/src/main/res/")) {
                    sanitizeAndroidResourceFileName(displayName, inferredExt)
                } else {
                    displayName.replace(Regex("[/\\\\]"), "_")
                }

                var outFile = File(destDir, safeName)
                var suffix = 2
                while (outFile.exists()) {
                    val stem = safeName.substringBeforeLast('.')
                    val ext = safeName.substringAfterLast('.', inferredExt)
                    outFile = File(destDir, "${stem}_${suffix}.$ext")
                    suffix++
                }

                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: continue

                if (outFile.length() > 0L) {
                    savedFiles.add(outFile)
                } else {
                    outFile.delete()
                }
            } catch (_: Exception) {
                // Skip unreadable URI
            }
        }

        return savedFiles
    }

    fun buildUserAssetsFulfillmentPrompt(
        projectDir: File,
        savedFiles: List<File>,
        request: UserAssetRequest
    ): String = buildString {
        appendLine("I selected ${savedFiles.size} file(s) from my phone. AppCoder has already copied them into the project at these exact locations:")
        savedFiles.forEach { file ->
            val rel = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
            appendLine("- ${formatResourceReference(rel)}")
        }
        appendLine()
        if (request.includeImagesForModel) {
            appendLine("(I have also attached/shared the selected images in this chat so you can inspect them visually.)")
            appendLine()
        }
        append("Now please generate the app code referencing these exact resource names inside one ```text block using ${BrowserAiBridge.START_MARKER} ...${BrowserAiBridge.END_MARKER}.")
    }

    fun shareFilesToExternalChat(context: Context, files: List<File>) {
        if (files.isEmpty()) return
        val uris = ArrayList<Uri>()
        for (f in files) {
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.providers.fileprovider", f)
            }.getOrNull()?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = ClipData.newRawUri(files.first().name, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val chooser = Intent.createChooser(intent, "Share Selected Images to Your AI Chat").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }
}