package com.itsaky.androidide.dialogs.ai

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.itsaky.androidide.dialogs.AiCodePatch
import com.itsaky.androidide.dialogs.FileModifications
import com.itsaky.androidide.dialogs.ProjectFileUtils
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Handles prompt creation, soft-budget batching, clipboard copy, browser launching,
 * and forgiving dual-format parsing (Markdown-safe === markers, legacy <<< markers,
 * and JSON fallback for AI Studio Structured Outputs).
 */
object BrowserAiBridge {

    const val START_MARKER = "===APPCODER_START==="
    const val END_MARKER = "===APPCODER_END==="

    const val SOFT_MAX_FILES_PER_BATCH = 3
    const val SOFT_MAX_LINES_PER_BATCH = 250

    private const val MAX_INCLUDED_PROJECT_CHARS = 55_000
    private const val MAX_SINGLE_FILE_CHARS = 12_000

    private val START_MARKER_REGEX = Regex(
        """(?:={3,}|<{2,})\s*APPCODER_START\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val END_MARKER_REGEX = Regex(
        """(?:={3,}|<{2,})\s*APPCODER_END\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val OPEN_FILE_TAG_REGEX = Regex(
        """(?:={3,}|<{2,})\s*FILE\s*:\s*([^\n=<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val CLOSE_FILE_TAG_REGEX = Regex(
        """(?:={3,}|<{2,})\s*END[_\s-]?FILE\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val FILE_BLOCK_REGEX = Regex(
        """(?:={3,}|<{2,})\s*FILE\s*:\s*([^\n=<>]+?)\s*(?:={3,}|>{2,})\n?(.*?)\n?(?:={3,}|<{2,})\s*END[_\s-]?FILE\s*(?:={3,}|>{2,})""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val PATCH_BLOCK_REGEX = Regex(
        """(?:={3,}|<{2,})\s*PATCH\s*:\s*([^\n=<>]+?)\s*(?:={3,}|>{2,})(.*?)(?:={3,}|<{2,})\s*END[_\s-]?PATCH\s*(?:={3,}|>{2,})""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val SEARCH_REPLACE_REGEX = Regex(
        """(?:={3,}|<{2,})\s*SEARCH\s*(?:={3,}|>{2,})\n?(.*?)\n?(?:(?:={3,}|<{2,})\s*END[_\s-]?SEARCH\s*(?:={3,}|>{2,})\n?)?(?:={3,}|<{2,})\s*REPLACE\s*(?:={3,}|>{2,})\n?(.*?)\n?(?:={3,}|<{2,})\s*END[_\s-]?REPLACE\s*(?:={3,}|>{2,})""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val DELETE_REGEX = Regex(
        """(?:={3,}|<{2,})\s*DELETE\s*:\s*([^\n=<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val DOWNLOAD_ASSET_REGEX = Regex(
        """(?:={3,}|<{2,})\s*DOWNLOAD[_\s-]?ASSET\s*:\s*([^\n|<>]+?)\s*\|\s*(https?://[^\n=<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val REQUEST_USER_ASSETS_REGEX = Regex(
        """(?:={3,}|<{2,})\s*REQUEST[_\s-]?USER[_\s-]?ASSETS\s*:\s*([^\n=<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val HAS_MORE_REGEX = Regex(
        """(?:={3,}|<{2,})\s*HAS[_\s-]?MORE\s*:\s*(true|false)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val REMAINING_FILES_REGEX = Regex(
        """(?:={3,}|<{2,})\s*REMAINING[_\s-]?FILES\s*:\s*([^\n=<>]*?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val CONCLUSION_REGEX = Regex(
        """(?:={3,}|<{2,})\s*CONCLUSION\s*(?:={3,}|>{2,})\n?(.*?)\n?(?:={3,}|<{2,})\s*END[_\s-]?CONCLUSION\s*(?:={3,}|>{2,})""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    enum class PastedContentKind {
        APP_CODE,
        ERROR_FIX,
        COMPILER_ERROR,
        OWN_PROMPT,
        PLAIN_TEXT
    }

    private val FULL_BLOCK_REGEX = Regex(
        """(?:={3,}|<{2,})\s*APPCODER_START\s*(?:={3,}|>{2,})(.*?)(?:={3,}|<{2,})\s*APPCODER_END\s*(?:={3,}|>{2,})""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val TYPE_ERROR_FIX_REGEX = Regex(
        """(?:={3,}|<{2,})\s*TYPE\s*:\s*ERROR[_\s-]?FIX\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val TYPE_APP_CODE_REGEX = Regex(
        """(?:={3,}|<{2,})\s*TYPE\s*:\s*APP[_\s-]?CODE\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )

    private val TEMPLATE_PLACEHOLDER_MARKERS = listOf(
        "// Complete raw file content here (normal quotes and newlines, no escaping)",
        "// Full, complete fixed file contents",
        "// complete raw file content",
        "Short 1-3 sentence summary of what this batch added or fixed.",
        "Brief summary of the fix.",
        "===FILE: relative/path/File.kt===",
        "===FILE: path===",
        "[https://direct-free-image-url.com/asset.png](https://direct-free-image-url.com/asset.png)",
        "Short question explaining what images/files to pick"
    )

    private val PROMPT_HEADER_MARKERS = listOf(
        "STRICT OUTPUT FORMAT (PUT THE ENTIRE RESPONSE INSIDE ONE PLAIN CODE BLOCK",
        "You are an expert Android Kotlin developer generating directly usable code for AppCoder.",
        "You are an expert Android Kotlin developer taking over an in-progress AppCoder project",
        "IMPORTANT: Return ONLY the COMPLETE fixed file(s) inside one ```text code block",
        "Your previous output could not be parsed by AppCoder.",
        "Put the ENTIRE response inside one ```text code block using the exact same markers"
    )

    private fun isTemplatePlaceholderBlock(blockBody: String): Boolean {
        return TEMPLATE_PLACEHOLDER_MARKERS.any { marker ->
            blockBody.contains(marker, ignoreCase = true)
        }
    }

    private fun isRealCodeBlock(blockBody: String): Boolean {
        if (isTemplatePlaceholderBlock(blockBody)) return false
        val hasFileOps = FILE_BLOCK_REGEX.containsMatchIn(blockBody) ||
                PATCH_BLOCK_REGEX.containsMatchIn(blockBody) ||
                DELETE_REGEX.containsMatchIn(blockBody) ||
                DOWNLOAD_ASSET_REGEX.containsMatchIn(blockBody) ||
                REQUEST_USER_ASSETS_REGEX.containsMatchIn(blockBody)
        if (hasFileOps) return true
        val trimmed = blockBody.trim()
        return trimmed.contains("{") && trimmed.contains("}")
    }

    private fun looksLikeOwnPrompt(text: String): Boolean {
        return PROMPT_HEADER_MARKERS.any { header ->
            text.contains(header, ignoreCase = true)
        }
    }

    fun detectPastedContentKind(rawText: String): PastedContentKind {
        val text = rawText.trim()
        if (text.isBlank()) return PastedContentKind.PLAIN_TEXT

        val completeBlocks = FULL_BLOCK_REGEX.findAll(text).map { it.groupValues[1] }.toList()
        val realBlocks = completeBlocks.filter { isRealCodeBlock(it) }

        if (realBlocks.isNotEmpty()) {
            val lastReal = realBlocks.last()
            return if (TYPE_ERROR_FIX_REGEX.containsMatchIn(lastReal)) {
                PastedContentKind.ERROR_FIX
            } else {
                PastedContentKind.APP_CODE
            }
        }

        val lastStart = START_MARKER_REGEX.findAll(text).lastOrNull()
        val lastEnd = END_MARKER_REGEX.findAll(text).lastOrNull()
        val hasUnclosedTrailingBlock = lastStart != null && (lastEnd == null || lastStart.range.first > lastEnd.range.last)

        if (!hasUnclosedTrailingBlock && (looksLikeOwnPrompt(text) || isTemplatePlaceholderBlock(text))) {
            return PastedContentKind.OWN_PROMPT
        }

        if (TYPE_ERROR_FIX_REGEX.containsMatchIn(text)) return PastedContentKind.ERROR_FIX
        if (TYPE_APP_CODE_REGEX.containsMatchIn(text)) return PastedContentKind.APP_CODE
        if (START_MARKER_REGEX.containsMatchIn(text) ||
            OPEN_FILE_TAG_REGEX.containsMatchIn(text) ||
            DOWNLOAD_ASSET_REGEX.containsMatchIn(text) ||
            REQUEST_USER_ASSETS_REGEX.containsMatchIn(text)
        ) {
            return PastedContentKind.APP_CODE
        }

        val looksLikeError = text.contains("FAILURE: Build failed", ignoreCase = true) ||
                text.contains("Execution failed for task", ignoreCase = true) ||
                text.contains("Unresolved reference:", ignoreCase = true) ||
                text.contains("=== CRASH STACK TRACE ===") ||
                Regex("""^e:\s+file://""", RegexOption.MULTILINE).containsMatchIn(text)
        if (looksLikeError) return PastedContentKind.COMPILER_ERROR
        return PastedContentKind.PLAIN_TEXT
    }

    sealed class ParseResult {
        data class Success(val modifications: FileModifications) : ParseResult()
        data class Failure(
            val userTitle: String,
            val userMessage: String,
            val repairPrompt: String
        ) : ParseResult()
    }

    fun getAiStudioStructuredOutputSchema(): String = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("filesToWrite", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("filePath", JSONObject().put("type", "string"))
                        put("fileContent", JSONObject().put("type", "string"))
                        put("patches", JSONObject().apply {
                            put("type", "array")
                            put("items", JSONObject().apply {
                                put("type", "object")
                                put("properties", JSONObject().apply {
                                    put("search", JSONObject().put("type", "string"))
                                    put("replace", JSONObject().put("type", "string"))
                                })
                                put("required", JSONArray().put("search").put("replace"))
                            })
                        })
                    })
                    put("required", JSONArray().put("filePath").put("fileContent"))
                })
            })
            put("filesToDelete", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().put("type", "string"))
            })
            put("assetsToDownload", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("targetPath", JSONObject().put("type", "string"))
                        put("url", JSONObject().put("type", "string"))
                    })
                    put("required", JSONArray().put("targetPath").put("url"))
                })
            })
            put("hasMore", JSONObject().put("type", "boolean"))
            put("remainingFiles", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().put("type", "string"))
            })
            put("conclusion", JSONObject().put("type", "string"))
        })
        put(
            "required",
            JSONArray()
                .put("filesToWrite")
                .put("filesToDelete")
                .put("hasMore")
                .put("remainingFiles")
                .put("conclusion")
        )
    }.toString(2)

    private fun appendFormatAndBatchingRules(
        sb: StringBuilder,
        packageName: String,
        batchPreset: BatchSizePreset
    ) {
        sb.appendLine("BATCHING RULES:")
        if (batchPreset.isOneShot) {
            sb.appendLine("- ONE-SHOT MODE: Output ALL files needed for the complete, compilable app in this single response.")
            sb.appendLine("- Set ===HAS_MORE: false=== when finished. Only set ===HAS_MORE: true=== if you genuinely cannot fit every file cleanly—NEVER truncate a file mid-way.")
        } else {
            sb.appendLine("- Aim for a SOFT limit of max ${batchPreset.maxFiles} files or ~${batchPreset.maxLines} total lines of code (${batchPreset.tokenHint}) per response.")
            sb.appendLine("- NEVER split or truncate a file mid-way! Every file in this response MUST be 100% complete, even if a single large file exceeds ~${batchPreset.maxLines} lines.")
            sb.appendLine("- If more files are needed after this batch, set ===HAS_MORE: true=== and list the remaining relative paths in ===REMAINING_FILES: ...===. Otherwise set ===HAS_MORE: false===.")
        }
        sb.appendLine()
        sb.appendLine("ASSETS & GALLERY TOOLS (CHOOSE THE RIGHT OPTION AUTOMATICALLY):")
        sb.appendLine("1. Browse ALL phone photos at runtime (e.g., general gallery/viewer): Do NOT ask AppCoder for files — simply request READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE in the generated app and query MediaStore.")
        sb.appendLine("2. Bundle SPECIFIC user images/audio into the app (e.g., swipe app of favorite photos, custom logo): If not already listed under PROJECT ASSETS below, emit:")
        sb.appendLine("   ===REQUEST_USER_ASSETS: target=app/src/main/res/drawable | multiple=true | includeImages=false | prompt=Short question explaining what images/files to pick===")
        sb.appendLine("   (Set includeImages=true ONLY if you need to visually inspect the images; otherwise keep includeImages=false so AppCoder returns just the exact R.drawable.* names.)")
        sb.appendLine("3. Download FREE online images/audio directly into the project (e.g., Wikimedia Commons / CC0 direct file URLs): Emit alongside your code:")
        sb.appendLine("   ===DOWNLOAD_ASSET: app/src/main/res/drawable/my_asset.png | [https://direct-free-image-url.com/asset.png===](https://direct-free-image-url.com/asset.png===)")
        sb.appendLine("   (AppCoder downloads each URL silently before compiling. No message back means all downloads succeeded — AppCoder will ONLY reply if a URL fails so you can replace just that URL.)")
        sb.appendLine()
        sb.appendLine("STRICT OUTPUT FORMAT (PUT THE ENTIRE RESPONSE INSIDE ONE PLAIN CODE BLOCK — NO JSON):")
        sb.appendLine("```text")
        sb.appendLine(START_MARKER)
        sb.appendLine("===TYPE: APP_CODE===")
        sb.appendLine("===FILE: app/src/main/java/${packageName.replace('.', '/')}/MainActivity.kt===")
        sb.appendLine("// Complete raw file content here (normal quotes and newlines, no escaping)")
        sb.appendLine("===END_FILE===")
        sb.appendLine("===HAS_MORE: false===")
        sb.appendLine("===REMAINING_FILES: ===")
        sb.appendLine("===CONCLUSION===")
        sb.appendLine("Short 1-3 sentence summary of what this batch added or fixed.")
        sb.appendLine("===END_CONCLUSION===")
        sb.appendLine(END_MARKER)
        sb.appendLine("```")
        sb.appendLine()
        sb.appendLine("Optional tags allowed inside $START_MARKER ...$END_MARKER:")
        sb.appendLine("- Delete a file: ===DELETE: relative/path/OldFile.kt===")
        sb.appendLine("- Small targeted patch on an existing file:")
        sb.appendLine("  ===PATCH: relative/path/ExistingFile.kt===")
        sb.appendLine("  ===SEARCH===")
        sb.appendLine("  exact existing lines")
        sb.appendLine("  ===REPLACE===")
        sb.appendLine("  new replacement lines")
        sb.appendLine("  ===END_REPLACE===")
        sb.appendLine("  ===END_PATCH===")
    }

    fun sanitizePackageName(rawPackage: String, fallbackAppName: String): String {
        val rawSegments = rawPackage.trim().split('.').filter { it.isNotBlank() }
        if (rawSegments.size >= 2) {
            val fixed = rawSegments.map { seg ->
                val clean = seg.lowercase().replace(Regex("[^a-z0-9_]"), "").ifBlank { "app" }
                if (clean.first().isDigit()) "app$clean" else clean
            }
            return fixed.joinToString(".")
        }
        val cleanApp = fallbackAppName.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "myapp" }
        val safeApp = if (cleanApp.first().isDigit()) "app$cleanApp" else cleanApp
        return "com.example.$safeApp"
    }

    fun ensureAndroid14LogSenderPermissions(projectDir: File) {
        val manifestFile = File(projectDir, "app/src/main/AndroidManifest.xml")
        if (!manifestFile.exists() || !manifestFile.isFile) return
        try {
            var content = manifestFile.readText()
            val neededPermissions = listOf(
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_DATA_SYNC"
            ).filterNot { perm -> content.contains(perm) }

            if (neededPermissions.isEmpty()) return

            val manifestTagRegex = Regex("""<manifest\b[^>]*>""")
            val match = manifestTagRegex.find(content) ?: return
            val insertion = buildString {
                appendLine()
                neededPermissions.forEach { perm ->
                    appendLine("    <uses-permission android:name=\"$perm\" />")
                }
            }
            val insertPos = match.range.last + 1
            content = content.substring(0, insertPos) + insertion + content.substring(insertPos)
            manifestFile.writeText(content)
        } catch (_: Exception) {
        }
    }

    fun buildBrowserPrompt(
        appName: String,
        appDescription: String,
        packageName: String,
        existingProjectDir: File?,
        errorContext: String? = null,
        batchPreset: BatchSizePreset = BatchSizePreset.MEDIUM
    ): String {
        val safePackage = sanitizePackageName(packageName, appName)
        val isExisting = existingProjectDir != null && existingProjectDir.exists() && existingProjectDir.isDirectory
        val isErrorFix = !errorContext.isNullOrBlank()
        val projectAssets = AssetManagerHelper.listProjectAssets(existingProjectDir)

        return buildString {
            appendLine("You are an expert Android Kotlin developer generating directly usable code for AppCoder.")
            appendLine()
            appendFormatAndBatchingRules(this, safePackage, batchPreset)
            appendLine()
            appendLine("PROJECT DETAILS:")
            appendLine("- App Name: $appName")
            appendLine("- Package / Namespace: $safePackage (NEVER change this package name)")
            appendLine("- Language: Kotlin, compileSdk 34, minSdk 21, targetSdk 34")
            appendLine("- IMPORTANT: NEVER set compileSdk above 34 (only SDK 34 is installed on-device).")
            appendLine("- IMPORTANT: NEVER edit, duplicate, or delete AppCoderDevBridge.kt.")
            appendLine()

            if (projectAssets.isNotEmpty()) {
                appendLine("PROJECT ASSETS ALREADY ON DISK (use these exact resource IDs/paths):")
                projectAssets.forEach { appendLine("- $it") }
                appendLine()
            }

            if (isErrorFix) {
                appendLine("BUILD / RUNTIME ERROR TO FIX:")
                appendLine(errorContext!!.trim())
                appendLine()
            }

            appendLine("USER APP GOAL / REQUEST:")
            appendLine(appDescription.trim())
            appendLine()

            if (isExisting) {
                appendLine("EXISTING PROJECT FILES (modify only what is needed; use exact relative filePaths):")
                appendProjectFilesSnapshot(this, existingProjectDir!!)
            } else {
                appendLine("NEW PROJECT BASE TEMPLATE:")
                appendLine("AppCoder initializes a standard Android BasicActivity Kotlin project with:")
                appendLine("- app/build.gradle.kts (already configured with compileSdk 34, AppCompat, Material3, ConstraintLayout — do NOT rewrite it unless adding a library, and never remove existing dependencies or raise compileSdk above 34)")
                appendLine("- app/src/main/AndroidManifest.xml (keep FOREGROUND_SERVICE permissions if you edit it)")
                appendLine("- app/src/main/java/${safePackage.replace('.', '/')}/MainActivity.kt")
                appendLine("- app/src/main/res/layout/activity_main.xml")
                appendLine("- app/src/main/res/values/strings.xml")
                appendLine("Keep dependencies standard so Gradle builds cleanly on-device.")
            }
        }
    }

    fun buildNextBatchPrompt(
        batchNumber: Int,
        appliedFilesSoFar: List<String>,
        remainingFiles: List<String>,
        packageName: String,
        batchPreset: BatchSizePreset = BatchSizePreset.MEDIUM
    ): String = buildString {
        if (batchNumber > 1) {
            appendLine("Batch ${batchNumber - 1} was applied in AppCoder.")
        }
        if (appliedFilesSoFar.isNotEmpty()) {
            appendLine("Already written: ${appliedFilesSoFar.joinToString(", ")}")
        }
        appendLine()
        if (batchPreset.isOneShot) {
            appendLine("Please send ALL remaining files in Batch $batchNumber now (NEVER truncate a file mid-way).")
        } else {
            appendLine("Please send Batch $batchNumber now (soft limit: max ${batchPreset.maxFiles} complete files / ~${batchPreset.maxLines} lines, ${batchPreset.tokenHint}; NEVER truncate a file mid-way).")
        }
        if (remainingFiles.isNotEmpty()) {
            appendLine("Remaining files to cover: ${remainingFiles.joinToString(", ")}")
        } else {
            appendLine("Send the remaining missing files needed so the Android project compiles and runs cleanly.")
        }
        appendLine()
        appendLine("Put the ENTIRE response inside one ```text code block using the exact same markers ($START_MARKER ... ===FILE: path=== ... ===END_FILE=== ... ===HAS_MORE: true or false=== ... ===REMAINING_FILES: ...=== ...$END_MARKER).")
        appendLine("Set ===HAS_MORE: false=== once all files for the app are complete.")
        appendLine("Package / Namespace: $packageName")
    }

    fun buildModelSwitchBatchPrompt(
        appName: String,
        appDescription: String,
        batchNumber: Int,
        appliedFilesSoFar: List<String>,
        remainingFiles: List<String>,
        packageName: String,
        projectDir: File?,
        batchPreset: BatchSizePreset = BatchSizePreset.ONE_SHOT
    ): String {
        val safePackage = sanitizePackageName(packageName, appName)
        return buildString {
            appendLine("You are an expert Android Kotlin developer taking over an in-progress AppCoder project at Batch #$batchNumber (switched from a previous AI model/chat).")
            appendLine()
            appendFormatAndBatchingRules(this, safePackage, batchPreset)
            appendLine()
            appendLine("PROJECT DETAILS:")
            appendLine("- App Name: $appName")
            appendLine("- Package / Namespace: $safePackage (NEVER change this package name)")
            appendLine("- Language: Kotlin, compileSdk 34, minSdk 21, targetSdk 34")
            appendLine("- IMPORTANT: NEVER set compileSdk above 34 and NEVER edit/duplicate AppCoderDevBridge.kt.")
            appendLine()
            appendLine("ORIGINAL USER APP GOAL / DESCRIPTION:")
            appendLine(appDescription.trim().ifBlank { "(Implement the remaining files to complete '$appName'.)" })
            appendLine()
            appendLine("BATCH CONTINUATION STATUS:")
            appendLine("- Continuing at: Batch #$batchNumber")
            if (appliedFilesSoFar.isNotEmpty()) {
                appendLine("- Already written in earlier batches: ${appliedFilesSoFar.joinToString(", ")}")
            }
            if (remainingFiles.isNotEmpty()) {
                appendLine("- Remaining files still needed: ${remainingFiles.joinToString(", ")}")
            } else {
                appendLine("- Remaining files: Create or update any missing files needed so the project compiles and runs cleanly.")
            }
            appendLine("- Do NOT rewrite files that are already complete unless they need edits to match the remaining files.")
            appendLine("- Set ===HAS_MORE: false=== once the full app is complete and ready to compile.")
            appendLine()
            if (projectDir != null && projectDir.exists() && projectDir.isDirectory) {
                appendLine("CURRENT PROJECT FILES ALREADY WRITTEN ON DISK (FULL CONTEXT):")
                appendProjectFilesSnapshot(this, projectDir)
            }
        }
    }

    private fun appendProjectFilesSnapshot(sb: StringBuilder, projectDir: File) {
        val allPaths = ProjectFileUtils.scanProjectFiles(projectDir)
        if (allPaths.isEmpty()) {
            sb.appendLine("(No existing source files found.)")
            return
        }

        val prioritized = allPaths.sortedBy { path ->
            when {
                path.endsWith("MainActivity.kt") || path.endsWith("MainActivity.java") -> 0
                path.endsWith(".kt") || path.endsWith(".java") -> 1
                path.endsWith("AndroidManifest.xml") -> 2
                path.contains("build.gradle") -> 3
                path.contains("res/layout/") -> 4
                path.contains("res/values/") -> 5
                else -> 6
            }
        }

        sb.appendLine("File Tree:")
        prioritized.forEach { sb.appendLine("  - $it") }
        sb.appendLine()

        var totalChars = 0
        for (relPath in prioritized) {
            if (totalChars >= MAX_INCLUDED_PROJECT_CHARS) {
                sb.appendLine("... (remaining files omitted to keep prompt size manageable)")
                break
            }
            val file = File(projectDir, relPath)
            if (!file.isFile) continue
            val content = runCatching { file.readText() }.getOrNull() ?: continue
            val trimmedContent = if (content.length > MAX_SINGLE_FILE_CHARS) {
                content.take(MAX_SINGLE_FILE_CHARS) + "\n// ... truncated ..."
            } else content

            sb.appendLine("--- FILE: $relPath ---")
            sb.appendLine(trimmedContent)
            sb.appendLine("--- END FILE ---")
            sb.appendLine()
            totalChars += trimmedContent.length
        }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun readFromClipboard(context: Context): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount == 0) return ""
        return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
    }

    fun copyPromptAndOpenBrowser(
        context: Context,
        provider: BrowserProvider,
        promptText: String,
        preferExistingThread: Boolean = false
    ): Boolean {
        copyToClipboard(context, "AppCoder Prompt", promptText)

        if (provider.isCopyOnly || provider.url.isBlank()) {
            return false
        }

        if (preferExistingThread) {
            if (tryResumeInstalledProviderApp(context, provider)) {
                return true
            }
            if (tryResumeWebBrowser(context)) {
                return true
            }
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(provider.url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (!tryResumeInstalledProviderApp(context, provider)) {
                Toast.makeText(
                    context,
                    "Prompt copied to clipboard. Switch to ${provider.displayName} manually and paste.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        return false
    }

    private fun tryResumeInstalledProviderApp(context: Context, provider: BrowserProvider): Boolean {
        if (provider.knownAppPackages.isEmpty()) return false
        val pm = context.packageManager
        for (pkg in provider.knownAppPackages) {
            try {
                val launchIntent = pm.getLaunchIntentForPackage(pkg) ?: continue
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                context.startActivity(launchIntent)
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    private fun tryResumeWebBrowser(context: Context): Boolean {
        return try {
            val pm = context.packageManager
            val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            val resolved = pm.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            val defaultPkg = resolved?.activityInfo?.packageName

            val blockedPackages = setOf(
                "android",
                context.packageName,
                "com.google.android.googlequicksearchbox"
            )

            val browserPkg = if (!defaultPkg.isNullOrBlank() && defaultPkg !in blockedPackages) {
                defaultPkg
            } else {
                pm.queryIntentActivities(probe, android.content.pm.PackageManager.MATCH_ALL)
                    .mapNotNull { it.activityInfo?.packageName }
                    .firstOrNull { it !in blockedPackages }
            } ?: return false

            val launchIntent = pm.getLaunchIntentForPackage(browserPkg) ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            context.startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun buildThreadErrorFixPrompt(
        appName: String,
        packageName: String,
        errorLog: String
    ): String = buildString {
        appendLine("The build for '$appName' ($packageName) failed in AppCoder. Please fix this error in our current project:")
        appendLine()
        appendLine("=== BUILD / RUNTIME ERROR ===")
        appendLine(errorLog.trim())
        appendLine("=== END ERROR ===")
        appendLine()
        appendLine("IMPORTANT: Return ONLY the COMPLETE fixed file(s) inside one ```text code block (do NOT use partial snippets or patches). Keep ===TYPE: ERROR_FIX=== right after $START_MARKER:")
        appendLine("```text")
        appendLine(START_MARKER)
        appendLine("===TYPE: ERROR_FIX===")
        appendLine("===FILE: app/src/main/java/${packageName.replace('.', '/')}/MainActivity.kt===")
        appendLine("// Full, complete fixed file contents")
        appendLine("===END_FILE===")
        appendLine("===HAS_MORE: false===")
        appendLine("===REMAINING_FILES: ===")
        appendLine("===CONCLUSION===")
        appendLine("Brief summary of the fix.")
        appendLine("===END_CONCLUSION===")
        appendLine(END_MARKER)
        appendLine("```")
    }

    fun parseBrowserResponse(
        rawInput: String,
        batchPreset: BatchSizePreset = BatchSizePreset.MEDIUM
    ): ParseResult {
        val batchLimitLine = if (batchPreset.isOneShot) {
            "NEVER cut off a file mid-way; split into smaller batches with ===HAS_MORE: true=== if needed"
        } else {
            "max ${batchPreset.maxFiles} complete files / ~${batchPreset.maxLines} lines per batch"
        }
        val repairPrompt = buildString {
            appendLine("Your previous output could not be parsed by AppCoder.")
            appendLine("Put the ENTIRE output inside one ```text code block using ONLY these === markers (no angle brackets, no JSON, $batchLimitLine):")
            appendLine("```text")
            appendLine(START_MARKER)
            appendLine("===FILE: relative/path/File.kt===")
            appendLine("// complete raw file content")
            appendLine("===END_FILE===")
            appendLine("===HAS_MORE: false===")
            appendLine("===REMAINING_FILES: ===")
            appendLine("===CONCLUSION===")
            appendLine("Short summary")
            appendLine("===END_CONCLUSION===")
            appendLine(END_MARKER)
            appendLine("```")
        }

        val normalized = rawInput
            .replace("\r\n", "\n")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()

        if (normalized.isEmpty()) {
            return ParseResult.Failure(
                userTitle = "Nothing to Apply",
                userMessage = "The pasted output field is empty. Copy the model's response and tap Paste.",
                repairPrompt = repairPrompt
            )
        }

        val hasMarkers = START_MARKER_REGEX.containsMatchIn(normalized) ||
                OPEN_FILE_TAG_REGEX.containsMatchIn(normalized) ||
                PATCH_BLOCK_REGEX.containsMatchIn(normalized) ||
                DOWNLOAD_ASSET_REGEX.containsMatchIn(normalized) ||
                REQUEST_USER_ASSETS_REGEX.containsMatchIn(normalized)

        if (hasMarkers) {
            return parseMarkerFormat(normalized, repairPrompt)
        }

        return parseJsonFormat(normalized, repairPrompt)
    }

    private fun parseUserAssetRequestSpec(spec: String): UserAssetRequest {
        var targetDir = "app/src/main/res/drawable"
        var allowMultiple = true
        var includeImages = false
        var prompt = ""

        val parts = spec.split('|').map { it.trim() }.filter { it.isNotBlank() }
        for (part in parts) {
            val eqIdx = part.indexOf('=')
            if (eqIdx > 0) {
                val key = part.substring(0, eqIdx).trim().lowercase()
                val value = part.substring(eqIdx + 1).trim()
                when (key) {
                    "target", "dir", "targetdir" -> if (value.isNotBlank()) targetDir = value
                    "multiple", "allowmultiple" -> allowMultiple = !value.equals("false", ignoreCase = true)
                    "count" -> allowMultiple = !value.equals("single", ignoreCase = true) && value != "1"
                    "includeimages", "includeimagesformodel", "sendimages" ->
                        includeImages = value.equals("true", ignoreCase = true)
                    "prompt", "message", "description" -> if (value.isNotBlank()) prompt = value
                }
            } else if (prompt.isBlank()) {
                prompt = part
            }
        }

        return UserAssetRequest(
            targetDir = targetDir,
            allowMultiple = allowMultiple,
            includeImagesForModel = includeImages,
            prompt = prompt.ifBlank { "Select images or files from your phone to include in this app." }
        )
    }

    private fun parseMarkerFormat(normalized: String, repairPrompt: String): ParseResult {
        val completeBlocks = FULL_BLOCK_REGEX.findAll(normalized).map { it.groupValues[1] }.toList()
        val realBlocks = completeBlocks.filter { isRealCodeBlock(it) }

        val lastStart = START_MARKER_REGEX.findAll(normalized).lastOrNull()
        val endMatch = END_MARKER_REGEX.findAll(normalized).lastOrNull()
        val hasUnclosedTrailingBlock = lastStart != null && (endMatch == null || lastStart.range.first > endMatch.range.last)

        if (realBlocks.isEmpty() && !hasUnclosedTrailingBlock &&
            (looksLikeOwnPrompt(normalized) || completeBlocks.any { isTemplatePlaceholderBlock(it) })
        ) {
            return ParseResult.Failure(
                userTitle = "You Pasted AppCoder's Own Prompt",
                userMessage = "Your clipboard still contained AppCoder's prompt instead of the AI's reply.\n\n" +
                        "Copy the AI's generated code block in your chat and tap Paste again.",
                repairPrompt = repairPrompt
            )
        }

        val body = if (realBlocks.isNotEmpty()) {
            realBlocks.last()
        } else {
            when {
                lastStart != null && endMatch != null && endMatch.range.first > lastStart.range.last ->
                    normalized.substring(lastStart.range.last + 1, endMatch.range.first)
                lastStart != null ->
                    normalized.substring(lastStart.range.last + 1)
                else ->
                    normalized
            }
        }

        val openFileCount = OPEN_FILE_TAG_REGEX.findAll(body).count()
        val closeFileCount = CLOSE_FILE_TAG_REGEX.findAll(body).count()
        if (openFileCount > closeFileCount && endMatch == null) {
            return ParseResult.Failure(
                userTitle = "Output Was Cut Off Mid-File",
                userMessage = "Found $openFileCount file start tag(s) but only $closeFileCount END_FILE tag(s) and no $END_MARKER.\n\n" +
                        "The response was likely cut off or timed out. Lower the Batch Size in ⚙ Settings (e.g., to Small or Medium) and tap 'Fix Format' to request smaller batches.",
                repairPrompt = "$repairPrompt\nNote: Your last output was cut off before ===END_FILE===. Send fewer files in this batch."
            )
        }

        val filesToWrite = linkedMapOf<String, String>()
        val filesToPatch = linkedMapOf<String, List<AiCodePatch>>()
        val filesToDelete = mutableListOf<String>()
        val assetsToDownload = mutableListOf<AssetDownloadRequest>()

        for (match in FILE_BLOCK_REGEX.findAll(body)) {
            val path = cleanExtractedPath(match.groupValues[1])
            val content = stripSurroundingCodeFenceIfPresent(match.groupValues[2])
            if (path.isNotBlank()) {
                filesToWrite[path] = content
            }
        }

        for (patchMatch in PATCH_BLOCK_REGEX.findAll(body)) {
            val path = cleanExtractedPath(patchMatch.groupValues[1])
            val patchBody = patchMatch.groupValues[2]
            if (path.isBlank()) continue
            val patches = mutableListOf<AiCodePatch>()
            for (sr in SEARCH_REPLACE_REGEX.findAll(patchBody)) {
                val search = sr.groupValues[1]
                val replace = sr.groupValues[2]
                if (search.isNotEmpty()) {
                    patches.add(AiCodePatch(search = search, replace = replace))
                }
            }
            if (patches.isNotEmpty()) {
                filesToPatch[path] = patches
            }
        }

        for (delMatch in DELETE_REGEX.findAll(body)) {
            val path = cleanExtractedPath(delMatch.groupValues[1])
            if (path.isNotBlank()) filesToDelete.add(path)
        }

        for (dlMatch in DOWNLOAD_ASSET_REGEX.findAll(body)) {
            val targetPath = cleanExtractedPath(dlMatch.groupValues[1])
            val url = dlMatch.groupValues[2].trim()
            if (targetPath.isNotBlank() && url.isNotBlank()) {
                assetsToDownload.add(AssetDownloadRequest(targetPath, url))
            }
        }

        val userAssetsReq = REQUEST_USER_ASSETS_REGEX.find(body)
            ?.groupValues?.get(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { parseUserAssetRequestSpec(it) }

        if (filesToWrite.isEmpty() && filesToPatch.isEmpty() && filesToDelete.isEmpty() &&
            assetsToDownload.isEmpty() && userAssetsReq == null
        ) {
            val trimmedBody = body.trim()
            if (trimmedBody.contains("{") && trimmedBody.contains("}")) {
                val jsonAttempt = parseJsonFormat(trimmedBody, repairPrompt)
                if (jsonAttempt is ParseResult.Success) {
                    return jsonAttempt
                }
            }

            val preview = body.trim().take(220).replace("\n", "\\n")
            return ParseResult.Failure(
                userTitle = "No Files Found in Output",
                userMessage = "AppCoder markers were detected, but no complete ===FILE: path=== ... ===END_FILE=== blocks were found " +
                        "(open tags: $openFileCount, close tags: $closeFileCount).\n\n" +
                        "Tip: Browser chats sometimes strip '<...>' tags if not inside a code block. Tap 'Copy Fix-Format Prompt & Open' to switch to the safe === markers.\n\n" +
                        "Pasted preview:\n$preview",
                repairPrompt = repairPrompt
            )
        }

        val remainingFiles = REMAINING_FILES_REGEX.find(body)
            ?.groupValues?.get(1)
            ?.split(',', '\n')
            ?.map { it.trim().removePrefix("-").trim() }
            ?.filter { it.isNotBlank() && !it.equals("none", ignoreCase = true) }
            ?: emptyList()

        val explicitHasMore = HAS_MORE_REGEX.find(body)
            ?.groupValues?.get(1)
            ?.equals("true", ignoreCase = true)
            ?: false
        val hasMore = explicitHasMore || remainingFiles.isNotEmpty()

        val conclusion = CONCLUSION_REGEX.find(body)?.groupValues?.get(1)?.trim()?.ifBlank { null }

        return ParseResult.Success(
            FileModifications(
                filesToWrite = filesToWrite,
                filesToPatch = filesToPatch,
                filesToDelete = filesToDelete,
                requestMoreFiles = emptyList(),
                conclusion = conclusion,
                hasMore = hasMore,
                remainingFiles = remainingFiles,
                assetsToDownload = assetsToDownload,
                requestUserAssets = userAssetsReq
            )
        )
    }

    private fun cleanExtractedPath(rawPath: String): String {
        return rawPath
            .trim()
            .removeSurrounding("`")
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .trim()
    }

    private fun stripSurroundingCodeFenceIfPresent(content: String): String {
        val trimmed = content.trim()
        if (!trimmed.startsWith("```") || !trimmed.endsWith("```")) return content
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline == -1) return content
        val inner = trimmed.substring(firstNewline + 1, trimmed.length - 3)
        return inner.trimEnd('\r', '\n')
    }

    private fun parseJsonFormat(trimmed: String, repairPrompt: String): ParseResult {
        val cleaned = extractJsonObjectCandidate(trimmed)
        if (!cleaned.startsWith("{") || !cleaned.endsWith("}")) {
            return ParseResult.Failure(
                userTitle = "Wrong Output Format",
                userMessage = "Please clear the pasted input—it neither uses $START_MARKER ... $END_MARKER nor valid JSON.\n\n" +
                        "Tap 'Copy Fix-Format Prompt & Open' to have the model output the clean === marker format.",
                repairPrompt = repairPrompt
            )
        }

        val root = try {
            val parsed = JSONObject(cleaned)
            parsed.optJSONObject("data") ?: parsed
        } catch (e: JSONException) {
            return ParseResult.Failure(
                userTitle = "Invalid JSON Syntax",
                userMessage = "The pasted JSON has broken syntax (${e.message ?: "parse error"}).\n\n" +
                        "Tap 'Copy Fix-Format Prompt & Open' to switch this chat to the escaping-free ===APPCODER_START=== format.",
                repairPrompt = "$repairPrompt\nPrevious JSON error: ${e.message}"
            )
        }

        val filesToWrite = linkedMapOf<String, String>()
        val filesToPatch = linkedMapOf<String, List<AiCodePatch>>()
        val filesToDelete = mutableListOf<String>()
        val requestMoreFiles = mutableListOf<String>()
        val remainingFiles = mutableListOf<String>()
        val assetsToDownload = mutableListOf<AssetDownloadRequest>()

        val writeArr = root.optJSONArray("filesToWrite") ?: root.optJSONArray("files_to_write")
        if (writeArr != null) {
            for (i in 0 until writeArr.length()) {
                val obj = writeArr.optJSONObject(i) ?: continue
                val path = (obj.optString("filePath", "").ifBlank { obj.optString("file_path", "") }).trim()
                if (path.isBlank()) continue

                val content = obj.optString("fileContent", "").ifEmpty { obj.optString("file_content", "") }
                val patchesArr = obj.optJSONArray("patches")
                val parsedPatches = mutableListOf<AiCodePatch>()
                if (patchesArr != null) {
                    for (p in 0 until patchesArr.length()) {
                        val pObj = patchesArr.optJSONObject(p) ?: continue
                        val search = pObj.optString("search", "")
                        val replace = pObj.optString("replace", "")
                        if (search.isNotEmpty()) {
                            parsedPatches.add(AiCodePatch(search = search, replace = replace))
                        }
                    }
                }
                if (parsedPatches.isNotEmpty()) filesToPatch[path] = parsedPatches
                if (content.isNotBlank() || parsedPatches.isEmpty()) filesToWrite[path] = content
            }
        }

        val deleteArr = root.optJSONArray("filesToDelete") ?: root.optJSONArray("files_to_delete")
        if (deleteArr != null) {
            for (i in 0 until deleteArr.length()) {
                val p = deleteArr.optString(i, "").trim()
                if (p.isNotBlank()) filesToDelete.add(p)
            }
        }

        val dlArr = root.optJSONArray("assetsToDownload") ?: root.optJSONArray("assets_to_download")
        if (dlArr != null) {
            for (i in 0 until dlArr.length()) {
                val obj = dlArr.optJSONObject(i) ?: continue
                val tPath = obj.optString("targetPath", "").ifBlank { obj.optString("target_path", "") }.trim()
                val url = obj.optString("url", "").trim()
                if (tPath.isNotBlank() && url.isNotBlank()) {
                    assetsToDownload.add(AssetDownloadRequest(tPath, url))
                }
            }
        }

        val reqAssetsObj = root.optJSONObject("requestUserAssets") ?: root.optJSONObject("request_user_assets")
        val requestUserAssets = reqAssetsObj?.let { obj ->
            val prompt = obj.optString("prompt", "").trim()
            if (prompt.isNotBlank()) {
                UserAssetRequest(
                    targetDir = obj.optString("targetDir", "app/src/main/res/drawable").ifBlank { "app/src/main/res/drawable" },
                    allowMultiple = obj.optBoolean("allowMultiple", true),
                    includeImagesForModel = obj.optBoolean("includeImagesForModel", false),
                    prompt = prompt
                )
            } else null
        }

        val moreArr = root.optJSONArray("requestMoreFiles") ?: root.optJSONArray("request_more_files")
        if (moreArr != null) {
            for (i in 0 until moreArr.length()) {
                val p = moreArr.optString(i, "").trim()
                if (p.isNotBlank()) requestMoreFiles.add(p)
            }
        }

        val remArr = root.optJSONArray("remainingFiles") ?: root.optJSONArray("remaining_files")
        if (remArr != null) {
            for (i in 0 until remArr.length()) {
                val p = remArr.optString(i, "").trim()
                if (p.isNotBlank()) remainingFiles.add(p)
            }
        }

        val hasMore = root.optBoolean("hasMore", false) || root.optBoolean("has_more", false) || remainingFiles.isNotEmpty()
        val conclusion = root.optString("conclusion", "").ifBlank { root.optString("summary", "") }.ifBlank { null }

        if (filesToWrite.isEmpty() && filesToPatch.isEmpty() && filesToDelete.isEmpty() &&
            assetsToDownload.isEmpty() && requestUserAssets == null
        ) {
            return ParseResult.Failure(
                userTitle = "No Files Found in Output",
                userMessage = "Valid JSON was detected, but 'filesToWrite' and 'filesToDelete' were empty.",
                repairPrompt = repairPrompt
            )
        }

        return ParseResult.Success(
            FileModifications(
                filesToWrite = filesToWrite,
                filesToPatch = filesToPatch,
                filesToDelete = filesToDelete,
                requestMoreFiles = requestMoreFiles,
                conclusion = conclusion,
                hasMore = hasMore,
                remainingFiles = remainingFiles,
                assetsToDownload = assetsToDownload,
                requestUserAssets = requestUserAssets
            )
        )
    }

    private fun extractJsonObjectCandidate(rawText: String): String {
        var t = rawText.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "").trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```")
            val nl = t.indexOf('\n')
            if (nl != -1) t = t.substring(nl + 1)
            if (t.endsWith("```")) t = t.removeSuffix("```")
            t = t.trim()
        }
        val firstBrace = t.indexOf('{')
        val lastBrace = t.lastIndexOf('}')
        if (firstBrace != -1 && lastBrace > firstBrace) {
            return t.substring(firstBrace, lastBrace + 1).trim()
        }
        return t
    }
}