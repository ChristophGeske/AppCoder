// File: com/itsaky/androidide/dialogs/GeminiWorkflowCoordinator.kt
package com.itsaky.androidide.dialogs

import android.util.Log
import com.itsaky.androidide.dialogs.ai.BatchSizePreset
import com.itsaky.androidide.services.AiForegroundService
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileReader
import java.io.IOException
import java.net.SocketTimeoutException

private fun JSONObject.unwrapDataIfPresent(): JSONObject = this.optJSONObject("data") ?: this
private fun JSONObject.optJSONArrayByKeys(vararg keys: String): JSONArray? {
    for (k in keys) {
        val arr = this.optJSONArray(k)
        if (arr != null) return arr
    }
    return null
}
private fun JSONObject.optStringByKeys(vararg keys: String): String? {
    for (k in keys) {
        val v = this.optString(k, null)
        if (!v.isNullOrBlank()) return v
    }
    return null
}
private fun JSONArray.forEachObject(action: (JSONObject) -> Unit) {
    for (i in 0 until this.length()) {
        val obj = this.optJSONObject(i)
        if (obj != null) action(obj)
    }
}

class GeminiWorkflowCoordinator(
    private val geminiHelper: GeminiHelper,
    private val directLogAppender: (String) -> Unit,
    private val bridge: ViewModelFileEditorBridge,
    private val batchPresetProvider: () -> BatchSizePreset = { BatchSizePreset.MEDIUM },
    private val onBatchPresetSteppedDown: ((BatchSizePreset) -> Unit)? = null
) {
    companion object {
        private const val TAG = "AiWorkflow_Merged"
        private const val PROTECTED_VERSION_FILE = ".version_source"
        private const val DIRTY_SNAPSHOT_MARKER = ".appcoder_needs_snapshot"
        private val PROTECTED_FILES = setOf(PROTECTED_VERSION_FILE, AppVersionStore.UNVERIFIED_FILE, DIRTY_SNAPSHOT_MARKER)

        private const val MAX_FALLBACK_RETRIES = 2
        private const val MAX_NEED_MORE_ROUNDS = 6
        private const val MAX_API_BATCHES = 10

        private const val SYSTEM_PROMPT_SUMMARY =
            "You are an expert Android developer. Respond with a single JSON object matching the schema. Use surgical 'patches' (search/replace blocks) when modifying existing files, and 'fileContent' for new files. Split large outputs cleanly across batches using hasMore and remainingFiles."
    }

    private fun logSectionToUi(sectionTag: String, body: String) {
        directLogAppender("\n=== [$sectionTag] (chars=${body.length}) ===\n$body\n=== [END $sectionTag] ===\n\n")
    }

    private val conversation = GeminiConversation()
    private var allProjectFiles = listOf<String>()
    private val selectedFilesForModification = mutableListOf<String>()

    private var autoBuildAfterApply = false
    private var autoRunAfterBuild = false
    private var hasTriggeredAutoBuild = false
    private var encounteredError = false
    private var anyChangesApplied = false

    @Volatile
    private var isCancelled = false

    private var activeBatchPreset: BatchSizePreset = BatchSizePreset.MEDIUM
    private var activeAppName: String = ""
    private var activeAppDescription: String = ""
    private val appliedFilesThisRun = linkedSetOf<String>()
    private val accumulatedConclusions = mutableListOf<String>()

    private fun logViaBridge(message: String) = bridge.appendToLogBridge(message)

    private fun stepDownBatchPreset(current: BatchSizePreset): BatchSizePreset? = when (current) {
        BatchSizePreset.ONE_SHOT -> BatchSizePreset.LARGE
        BatchSizePreset.LARGE -> BatchSizePreset.MEDIUM
        BatchSizePreset.MEDIUM -> BatchSizePreset.SMALL
        BatchSizePreset.SMALL -> null
    }

    private fun isTimeoutError(message: String, e: Exception?): Boolean {
        val m = message.lowercase()
        return e is SocketTimeoutException ||
                m.contains("timeout") ||
                m.contains("timed out") ||
                m.contains("http 408") ||
                m.contains("http 504")
    }

    private fun batchRulesText(preset: BatchSizePreset): String = if (preset.isOneShot) {
        """
        Batching Rule (One-Shot):
        - Try to output ALL required files in this single response and set "hasMore": false, "remainingFiles": [].
        - If the project is too large to fit cleanly, set "hasMore": true and list the remaining relative paths in "remainingFiles" — NEVER truncate a file mid-way.
        """.trimIndent()
    } else {
        """
        Batching Rule (${preset.shortLabel} Soft Budget):
        - Aim for max ${preset.maxFiles} complete files or ~${preset.maxLines} total lines of code (${preset.tokenHint}) in this response.
        - NEVER truncate a file mid-way! Every file you include MUST be 100% complete, even if a single large file exceeds ~${preset.maxLines} lines.
        - If more files remain to finish the app cleanly (including keeping MainActivity.kt and XML IDs in sync), set "hasMore": true and list the remaining file paths in "remainingFiles".
        - Set "hasMore": false and "remainingFiles": [] ONLY when all required files for a compilable app are complete.
        """.trimIndent()
    }

    fun startModificationFlow(
        appName: String,
        appDescription: String,
        projectDir: File,
        autoBuild: Boolean = false,
        autoRun: Boolean = false
    ) {
        val provider = geminiHelper.currentProvider
        activeBatchPreset = batchPresetProvider()
        activeAppName = appName
        activeAppDescription = appDescription
        isCancelled = false

        logViaBridge("AI Workflow ($provider - ${geminiHelper.currentModelIdentifier} | Batch: ${activeBatchPreset.shortLabel}): Starting for project '$appName'\n")
        logSectionToUi("SYSTEM PROMPT", SYSTEM_PROMPT_SUMMARY)

        conversation.clear()
        selectedFilesForModification.clear()
        appliedFilesThisRun.clear()
        accumulatedConclusions.clear()
        bridge.currentProjectDirBridge = projectDir
        bridge.displayAiConclusionBridge(null)

        autoBuildAfterApply = autoBuild
        autoRunAfterBuild = autoRun
        hasTriggeredAutoBuild = false
        encounteredError = false
        anyChangesApplied = false

        AiForegroundService.start(bridge.getContextBridge(), "Analyzing project for $appName")

        allProjectFiles = ProjectFileUtils.scanProjectFiles(projectDir)

        if (allProjectFiles.isEmpty()) {
            logViaBridge("Project is empty. Asking AI to generate initial files.\n")
            bridge.updateStateBridge(AiWorkflowState.CREATING_PROJECT_TEMPLATE)
            generateInitialFilesFromDescription(appName, appDescription, attempt = 0)
        } else {
            logViaBridge("Project has ${allProjectFiles.size} files. Starting API workflow (Batch Size: ${activeBatchPreset.shortLabel})...\n")
            selectedFilesForModification.clear()
            selectedFilesForModification.addAll(allProjectFiles)
            loadSelectedFilesAndRunBatchedFlow(appName, appDescription)
        }
    }

    private fun loadSelectedFilesAndRunBatchedFlow(appName: String, appDescription: String) {
        val projectDir = bridge.currentProjectDirBridge ?: run {
            handleError("Project directory is null before generation.", null)
            return
        }
        bridge.updateStateBridge(AiWorkflowState.GENERATING_CODE)
        val fileContentsMap = mutableMapOf<String, String>()

        for (filePath in selectedFilesForModification) {
            val f = File(projectDir, filePath)
            if (!f.exists() || !f.isFile) {
                fileContentsMap[filePath] = "// File: $filePath (New file)"
            } else {
                try {
                    fileContentsMap[filePath] = FileReader(f).use { it.readText() }
                } catch (e: IOException) {
                    fileContentsMap[filePath] = "// File: $filePath (Error reading existing content)"
                }
            }
        }

        if (fileContentsMap.isEmpty()) {
            generateInitialFilesFromDescription(appName, appDescription, 0)
            return
        }

        runBatchedPlanAndWriteFlow(appName, appDescription, fileContentsMap)
    }

    private fun makeFilesContentBlock(filesMap: Map<String, String>): String {
        val sb = StringBuilder()
        filesMap.forEach { (path, content) ->
            sb.append("FILE: $path\n```\n")
            sb.append(content)
            sb.append("\n```\n\n")
        }
        return sb.toString()
    }

    private fun parseFileModificationsWithMeta(jsonText: String): Pair<FileModifications?, List<String>?> {
        return try {
            val root = JSONObject(jsonText).unwrapDataIfPresent()
            val filesMap = linkedMapOf<String, String>()
            val patchesMap = linkedMapOf<String, List<AiCodePatch>>()

            root.optJSONArrayByKeys("filesToWrite", "files_to_write")?.forEachObject { obj ->
                val path = obj.optStringByKeys("filePath", "file_path") ?: ""
                val content = obj.optString("fileContent", obj.optString("file_content", ""))
                val patchesArr = obj.optJSONArray("patches")

                val parsedPatches = mutableListOf<AiCodePatch>()
                patchesArr?.forEachObject { pObj ->
                    val search = pObj.optString("search", "")
                    val replace = pObj.optString("replace", "")
                    if (search.isNotBlank()) {
                        parsedPatches.add(AiCodePatch(search, replace))
                    }
                }

                if (path.isNotBlank()) {
                    if (parsedPatches.isNotEmpty()) {
                        patchesMap[path] = parsedPatches
                    }
                    if (content.isNotBlank() || parsedPatches.isEmpty()) {
                        filesMap[path] = content
                    }
                }
            }

            val filesToDelete = mutableListOf<String>()
            root.optJSONArrayByKeys("filesToDelete", "files_to_delete")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (!s.isNullOrBlank()) filesToDelete.add(s)
                }
            }

            val requestMore = mutableListOf<String>()
            root.optJSONArrayByKeys("requestMoreFiles", "request_more_files")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (!s.isNullOrBlank()) requestMore.add(s)
                }
            }

            val remainingFiles = mutableListOf<String>()
            root.optJSONArrayByKeys("remainingFiles", "remaining_files")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)?.trim()
                    if (!s.isNullOrBlank()) remainingFiles.add(s)
                }
            }

            val hasMore = root.optBoolean("hasMore", false) ||
                    root.optBoolean("has_more", false) ||
                    remainingFiles.isNotEmpty()

            val assetsToDownload = mutableListOf<com.itsaky.androidide.dialogs.ai.AssetDownloadRequest>()
            root.optJSONArrayByKeys("assetsToDownload", "assets_to_download")?.forEachObject { aObj ->
                val tPath = aObj.optStringByKeys("targetPath", "target_path")?.trim().orEmpty()
                val url = aObj.optString("url", "").trim()
                if (tPath.isNotBlank() && url.isNotBlank()) {
                    assetsToDownload.add(com.itsaky.androidide.dialogs.ai.AssetDownloadRequest(tPath, url))
                }
            }

            val conclusionText = root.optStringByKeys("conclusion", "summary")?.trim()
            val fm = FileModifications(
                filesToWrite = filesMap,
                filesToPatch = patchesMap,
                filesToDelete = filesToDelete,
                requestMoreFiles = requestMore,
                conclusion = conclusionText,
                hasMore = hasMore,
                remainingFiles = remainingFiles,
                assetsToDownload = assetsToDownload
            )
            fm to if (requestMore.isNotEmpty()) requestMore else null
        } catch (e: JSONException) {
            Log.e(TAG, "Error parsing FileModifications JSON: ${e.message}", e)
            null to null
        }
    }

    private fun runBatchedPlanAndWriteFlow(
        appName: String,
        appDescription: String,
        initialFiles: Map<String, String>
    ) {
        val currentFilesMap = initialFiles.toMutableMap()
        var needMoreRounds = 0
        var emptyRetries = 0
        var parseRetries = 0
        var currentBatchNumber = 1

        fun buildBatch1Prompt(): String {
            val filesBlock = makeFilesContentBlock(currentFilesMap)
            val iconGuide = com.itsaky.androidide.appcoder.icons.AppIconPromptGuide.renderForPrompt(
                existingProjectAssets = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.listProjectAssets(bridge.currentProjectDirBridge),
                isModifyingExistingProject = true
            )
            return """
            You are updating the Android app "$appName".
            Goal: "$appDescription"

            ${batchRulesText(activeBatchPreset)}

            $iconGuide

            Here are the files you can currently see (full content):
            $filesBlock

            Task: Analyze the goal and provide the necessary code modifications for Batch #1.
            You MUST respond with a single JSON object matching this exact structure:
            {
              "filesToWrite": [
                {
                  "filePath": "app/src/main/...",
                  "fileContent": "",
                  "patches": [
                    {
                      "search": "exact unique multi-line code snippet from the existing file (include 2-3 surrounding lines for uniqueness)",
                      "replace": "the new replacement code snippet"
                    }
                  ]
                }
              ],
              "filesToDelete": [],
              "requestMoreFiles": [],
              "hasMore": false,
              "remainingFiles": [],
              "conclusion": "2-4 sentences explaining what this batch changed."
            }

            Important Rules for Code Replacement:
            1. For EXISTING files where only part of the file changes: use "patches" with an exact, unique "search" block from the file and a "replace" block, and set "fileContent": "".
               - To INSERT new code without deleting existing code, include 2-3 surrounding lines in "search", and repeat them with your new code in "replace".
            2. For BRAND NEW files (or full rewrites of small files): put the complete code in "fileContent" and set "patches": [].
            3. Always ensure MainActivity.kt, layouts, and ViewBinding IDs stay in sync across your batches (do not leave template toolbar/fab references behind).
            4. Do NOT include prose outside the JSON.
            """.trimIndent()
        }

        fun buildContinuationPrompt(batchNum: Int, remainingFiles: List<String>, retryHint: String? = null): String {
            return buildString {
                if (retryHint != null) {
                    appendLine(retryHint)
                    appendLine()
                } else {
                    appendLine("Batch #${batchNum - 1} was applied successfully.")
                }
                if (appliedFilesThisRun.isNotEmpty()) {
                    appendLine("Files already written/updated in this run: ${appliedFilesThisRun.joinToString(", ")}")
                }
                if (remainingFiles.isNotEmpty()) {
                    appendLine("Remaining files to cover next: ${remainingFiles.joinToString(", ")}")
                }
                appendLine()
                appendLine(batchRulesText(activeBatchPreset))
                appendLine()
                appendLine("Provide Batch #$batchNum now in the exact same JSON schema. Set \"hasMore\": false and \"remainingFiles\": [] once the entire app is complete and ready to compile.")
            }.trim()
        }

        fun executeBatchRequest(promptToSend: String, remainingForCurrentBatch: List<String>) {
            if (isCancelled) return

            AiForegroundService.start(
                bridge.getContextBridge(),
                "Generating Batch #$currentBatchNumber (${activeBatchPreset.shortLabel}) for $appName"
            )
            conversation.addUserMessage(promptToSend)
            logSectionToUi("USER PROMPT / CONTENT SENT (Batch #$currentBatchNumber)", promptToSend)
            logViaBridge("Sending Batch #$currentBatchNumber to ${geminiHelper.currentModelIdentifier} (Preset: ${activeBatchPreset.shortLabel})...\n")

            geminiHelper.sendApiRequest(
                contents = conversation.getContentsForApi(),
                callback = { response: JSONObject ->
                    if (isCancelled) return@sendApiRequest
                    try {
                        val responseText = geminiHelper.extractTextFromApiResponse(response)
                        logSectionToUi("CONTENT RECEIVED / LLM RESULT (Batch #$currentBatchNumber)", responseText)

                        val (mods, requestedMore) = parseFileModificationsWithMeta(responseText)

                        // Handle truncated or broken JSON by stepping down batch size automatically
                        if (mods == null) {
                            val smaller = stepDownBatchPreset(activeBatchPreset)
                            if (smaller != null) {
                                val prev = activeBatchPreset
                                activeBatchPreset = smaller
                                onBatchPresetSteppedDown?.invoke(smaller)
                                logViaBridge("⚠️ Batch #$currentBatchNumber returned invalid/truncated JSON at '${prev.shortLabel}'. Stepping down to '${smaller.shortLabel}' and retrying...\n")
                                if (currentBatchNumber == 1) {
                                    conversation.clear()
                                    executeBatchRequest(buildBatch1Prompt(), emptyList())
                                } else {
                                    executeBatchRequest(
                                        buildContinuationPrompt(
                                            currentBatchNumber,
                                            remainingForCurrentBatch,
                                            retryHint = "Your previous JSON response was cut off or invalid. Send a SMALLER Batch #$currentBatchNumber matching the new budget below."
                                        ),
                                        remainingForCurrentBatch
                                    )
                                }
                                return@sendApiRequest
                            } else if (parseRetries < 1) {
                                parseRetries++
                                logViaBridge("⚠️ Invalid JSON at Small batch size. Retrying Batch #$currentBatchNumber once...\n")
                                executeBatchRequest(
                                    buildContinuationPrompt(
                                        currentBatchNumber,
                                        remainingForCurrentBatch,
                                        retryHint = "Your previous output was not valid JSON. Resend Batch #$currentBatchNumber as a compact, valid JSON object (1-2 complete files max)."
                                    ),
                                    remainingForCurrentBatch
                                )
                                return@sendApiRequest
                            } else {
                                handleError("AI returned invalid/truncated JSON on Batch #$currentBatchNumber even at Small batch size.", null)
                                return@sendApiRequest
                            }
                        }

                        conversation.addModelMessage(responseText)
                        parseRetries = 0

                        // Model asked to read additional existing files first
                        if (!requestedMore.isNullOrEmpty() && needMoreRounds < MAX_NEED_MORE_ROUNDS) {
                            val proj = bridge.currentProjectDirBridge
                            if (proj != null) {
                                var added = 0
                                for (p in requestedMore) {
                                    if (!currentFilesMap.containsKey(p)) {
                                        val f = File(proj, p)
                                        currentFilesMap[p] = if (f.exists() && f.isFile) {
                                            try { FileReader(f).use { it.readText() } }
                                            catch (e: IOException) { "// File read error" }
                                        } else {
                                            "// File not found. Create it if needed."
                                        }
                                        added++
                                    }
                                }
                                if (added > 0) {
                                    needMoreRounds++
                                    logViaBridge("Loaded $added additional requested file(s). Re-prompting AI...\n")
                                    if (currentBatchNumber == 1) {
                                        conversation.clear()
                                        executeBatchRequest(buildBatch1Prompt(), remainingForCurrentBatch)
                                    } else {
                                        val extraBlock = makeFilesContentBlock(
                                            requestedMore.associateWith { currentFilesMap[it].orEmpty() }
                                        )
                                        executeBatchRequest(
                                            "Here are the additional files you requested:\n$extraBlock\nNow provide Batch #$currentBatchNumber in the required JSON schema.",
                                            remainingForCurrentBatch
                                        )
                                    }
                                    return@sendApiRequest
                                }
                            }
                        }

                        // Guard against empty response on Batch 1
                        val hasFileOps = mods.filesToWrite.isNotEmpty() || mods.filesToPatch.isNotEmpty() || mods.filesToDelete.isNotEmpty()
                        if (!hasFileOps && currentBatchNumber == 1 && emptyRetries < MAX_FALLBACK_RETRIES) {
                            emptyRetries++
                            logViaBridge("⚠️ AI returned no code changes on attempt $emptyRetries. Retrying...\n")
                            executeBatchRequest(
                                "You returned empty filesToWrite/patches. You MUST implement \"$appDescription\" by providing code in \"fileContent\" or \"patches\".",
                                remainingForCurrentBatch
                            )
                            return@sendApiRequest
                        }

                        // Apply this batch's files, then either chain next batch or finish & build
                        applyBatchChanges(mods, currentBatchNumber) { shouldContinue ->
                            if (isCancelled) return@applyBatchChanges
                            if (shouldContinue && currentBatchNumber < MAX_API_BATCHES) {
                                val nextBatch = currentBatchNumber + 1
                                currentBatchNumber = nextBatch
                                val remList = mods.remainingFiles
                                logViaBridge(
                                    "📦 Batch #${nextBatch - 1} applied. Automatically requesting Batch #$nextBatch" +
                                            (if (remList.isNotEmpty()) " (Remaining: ${remList.joinToString(", ")})" else "") +
                                            "...\n"
                                )
                                executeBatchRequest(
                                    buildContinuationPrompt(nextBatch, remList),
                                    remList
                                )
                            } else {
                                if (shouldContinue && currentBatchNumber >= MAX_API_BATCHES) {
                                    logViaBridge("⚠️ Reached max automatic batch limit ($MAX_API_BATCHES). Proceeding to build with applied files.\n")
                                }
                                finishAndMaybeBuild(buildFinalSummary(mods))
                            }
                        }
                    } catch (e: Exception) {
                        handleError("Error during Batch #$currentBatchNumber: ${e.message}", e)
                    }
                },
                responseSchemaJson = geminiHelper.getFileModificationsSchema(),
                responseMimeTypeOverride = "application/json",
                modelIdentifierOverride = null,
                onErrorOverride = { errMsg, ex ->
                    if (isCancelled) return@sendApiRequest
                    if (isTimeoutError(errMsg, ex)) {
                        val smaller = stepDownBatchPreset(activeBatchPreset)
                        if (smaller != null) {
                            val prev = activeBatchPreset
                            activeBatchPreset = smaller
                            onBatchPresetSteppedDown?.invoke(smaller)
                            logViaBridge("⏱️ API timeout on Batch #$currentBatchNumber with '${prev.shortLabel}'. Automatically stepping down Batch Size to '${smaller.shortLabel}' and retrying...\n")
                            if (currentBatchNumber == 1) {
                                conversation.clear()
                                executeBatchRequest(buildBatch1Prompt(), emptyList())
                            } else {
                                executeBatchRequest(
                                    buildContinuationPrompt(
                                        currentBatchNumber,
                                        remainingForCurrentBatch,
                                        retryHint = "The previous request timed out because the output was too large. Send a SMALLER Batch #$currentBatchNumber now."
                                    ),
                                    remainingForCurrentBatch
                                )
                            }
                            return@sendApiRequest
                        }
                    }
                    handleError(errMsg, ex)
                }
            )
        }

        executeBatchRequest(buildBatch1Prompt(), emptyList())
    }

    private fun generateInitialFilesFromDescription(appName: String, appDescription: String, attempt: Int) {
        val projectDir = bridge.currentProjectDirBridge ?: run {
            handleError("Project directory is null before initial generation.", null)
            return
        }
        val existingFiles = ProjectFileUtils.scanProjectFiles(projectDir)
        val existingListText = if (existingFiles.isNotEmpty()) existingFiles.joinToString("\n") { "- $it" } else "(no existing files)"

        val iconGuide = com.itsaky.androidide.appcoder.icons.AppIconPromptGuide.renderForPrompt(
            existingProjectAssets = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.listProjectAssets(projectDir),
            isModifyingExistingProject = false
        )

        val prompt = """
      You are creating/updating an Android application named "$appName".
      Goal: "$appDescription"

      $iconGuide

      Current file list:
      $existingListText

      Respond ONLY as JSON with key "filesToWrite": an array of objects, each having:
      - "filePath": relative path under project root
      - "fileContent": the full content of that file
    """.trimIndent()

        conversation.addUserMessage(prompt)
        logSectionToUi("USER PROMPT / CONTENT SENT", prompt)

        geminiHelper.sendApiRequest(
            contents = conversation.getContentsForApi(),
            callback = { response: JSONObject ->
                if (isCancelled) return@sendApiRequest
                try {
                    val txt = geminiHelper.extractTextFromApiResponse(response)
                    logSectionToUi("CONTENT RECEIVED / LLM RESULT", txt)
                    conversation.addModelMessage(txt)

                    val filesMap = geminiHelper.parseMinimalFilesResponse(txt)
                    if (!filesMap.isNullOrEmpty()) {
                        val fm = FileModifications(
                            filesToWrite = filesMap,
                            filesToPatch = emptyMap(),
                            filesToDelete = emptyList(),
                            conclusion = null
                        )
                        applyBatchChanges(fm, batchNumber = 1) {
                            finishAndMaybeBuild(buildFinalSummary(fm))
                        }
                    } else if (attempt < MAX_FALLBACK_RETRIES) {
                        logViaBridge("⚠️ AI returned no files for initial generation. Retrying...\n")
                        generateInitialFilesFromDescription(appName, appDescription, attempt + 1)
                    } else {
                        handleError("AI did not produce any files to write after retries.", null)
                    }
                } catch (e: Exception) {
                    handleError("Error during initial file generation: ${e.message}", e)
                }
            },
            responseSchemaJson = geminiHelper.getMinimalFilesSchema(),
            responseMimeTypeOverride = "application/json",
            modelIdentifierOverride = null
        )
    }

    private fun applyBatchChanges(
        modifications: FileModifications,
        batchNumber: Int,
        onApplied: (shouldContinueMoreBatches: Boolean) -> Unit
    ) {
        val projectDir = bridge.currentProjectDirBridge ?: run {
            handleError("Project directory is null before applying changes.", null)
            return
        }

        val filteredFilesToDelete = modifications.filesToDelete.filterNot { filePath -> File(filePath).name in PROTECTED_FILES }
        val hasOps = modifications.filesToWrite.isNotEmpty() || modifications.filesToPatch.isNotEmpty() || filteredFilesToDelete.isNotEmpty()
        val hasDownloads = modifications.assetsToDownload.isNotEmpty()

        modifications.conclusion?.trim()?.takeIf { it.isNotBlank() }?.let { c ->
            accumulatedConclusions.add("Batch #$batchNumber: $c")
        }

        fun runDownloadsThenContinue(morePending: Boolean) {
            if (!hasDownloads) {
                onApplied(morePending)
                return
            }
            Thread {
                logViaBridge("🌐 Downloading ${modifications.assetsToDownload.size} online asset(s)...\n")
                val dl = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.downloadAssets(
                    projectDir = projectDir,
                    requests = modifications.assetsToDownload
                )
                bridge.runOnUiThreadBridge {
                    if (dl.succeededPaths.isNotEmpty()) {
                        anyChangesApplied = true
                        AppVersionStore.markUnverified(projectDir)
                        runCatching { File(projectDir, DIRTY_SNAPSHOT_MARKER).writeText("api_assets") }
                        logViaBridge("✅ Downloaded ${dl.succeededPaths.size} asset(s) silently.\n")
                    }
                    if (dl.failures.isNotEmpty()) {
                        handleError(
                            com.itsaky.androidide.dialogs.ai.AssetManagerHelper.formatFailuresForLlm(
                                dl.failures,
                                dl.succeededPaths
                            ),
                            null
                        )
                    } else {
                        onApplied(morePending)
                    }
                }
            }.start()
        }

        if (hasOps) {
            logViaBridge("AI Workflow: Applying Batch #$batchNumber changes...\n")
            ProjectFileUtils.processFileChangesAndDeletions(
                projectDir = projectDir,
                filesToWrite = modifications.filesToWrite,
                filesToPatch = modifications.filesToPatch,
                filesToDelete = filteredFilesToDelete,
                logAppender = directLogAppender
            ) { writeSuccessCount, writeErrorCount, deleteSuccessCount, deleteErrorCount ->
                bridge.runOnUiThreadBridge {
                    var summary = ""
                    var changesApplied = false
                    if (writeErrorCount > 0 || deleteErrorCount > 0) {
                        summary += "⚠️ Batch #$batchNumber: some file operations failed. Writes/Patches (OK: $writeSuccessCount, Err: $writeErrorCount), Deletes (OK: $deleteSuccessCount, Err: $deleteErrorCount).\n"
                    }
                    if (writeSuccessCount > 0) {
                        summary += "✅ Batch #$batchNumber: applied changes to $writeSuccessCount file(s).\n"
                        changesApplied = true
                    }
                    if (deleteSuccessCount > 0) {
                        summary += "✅ Batch #$batchNumber: deleted $deleteSuccessCount file(s).\n"
                        changesApplied = true
                    }
                    appliedFilesThisRun.addAll(modifications.filesToWrite.keys)
                    appliedFilesThisRun.addAll(modifications.filesToPatch.keys)
                    anyChangesApplied = anyChangesApplied || changesApplied

                    if (changesApplied) {
                        AppVersionStore.markUnverified(projectDir)
                        runCatching { File(projectDir, DIRTY_SNAPSHOT_MARKER).writeText("api") }
                    }
                    if (summary.isNotBlank()) logViaBridge(summary)

                    val morePending = modifications.hasMore || modifications.remainingFiles.isNotEmpty()
                    runDownloadsThenContinue(morePending)
                }
            }
        } else if (hasDownloads) {
            runDownloadsThenContinue(modifications.hasMore || modifications.remainingFiles.isNotEmpty())
        } else {
            logViaBridge("Batch #$batchNumber had no file changes.\n")
            onApplied(false)
        }
    }

    private fun buildFinalSummary(lastMods: FileModifications): String {
        if (accumulatedConclusions.size > 1) {
            return accumulatedConclusions.joinToString("\n\n")
        }
        val single = accumulatedConclusions.firstOrNull()?.removePrefix("Batch #1: ")
        if (!single.isNullOrBlank()) return single

        val sb = StringBuilder()
        if (appliedFilesThisRun.isNotEmpty()) {
            sb.append("Created or modified ${appliedFilesThisRun.size} file(s):\n")
            appliedFilesThisRun.forEach { sb.append("• ").append(it).append('\n') }
        }
        if (lastMods.filesToDelete.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("Deleted ${lastMods.filesToDelete.size} file(s):\n")
            lastMods.filesToDelete.forEach { sb.append("• ").append(it).append('\n') }
        }
        if (sb.isEmpty()) sb.append("The AI did not propose any changes.")
        return sb.toString().trim()
    }

    private fun finishAndMaybeBuild(finalSummary: String?) {
        bridge.displayAiConclusionBridge(finalSummary)
        bridge.updateStateBridge(AiWorkflowState.READY_FOR_ACTION)

        val projectDir = bridge.currentProjectDirBridge
        val okToAutoBuild = !encounteredError && anyChangesApplied && projectDir != null

        AiForegroundService.stop(bridge.getContextBridge())

        if (autoBuildAfterApply && okToAutoBuild && !hasTriggeredAutoBuild) {
            hasTriggeredAutoBuild = true
            bridge.triggerBuildBridge(projectDir!!, runAfterBuild = autoRunAfterBuild)
        } else {
            if (!autoBuildAfterApply) logViaBridge("ℹ️ Auto-build disabled; waiting for user action.\n")
            if (encounteredError) logViaBridge("❌ Skipping auto-build due to an earlier error in the AI flow.\n")
            if (!anyChangesApplied) logViaBridge("ℹ️ Skipping auto-build because no code changes were applied.\n")
        }
    }

    fun handleBuildResult(success: Boolean, rawBuildOutput: String) {
        if (success) {
            logViaBridge("✅ Build Successful! Workflow complete.\n")
            bridge.updateStateBridge(AiWorkflowState.IDLE)
            return
        }

        val cleanError = ProjectFileUtils.extractRelevantCompilerErrors(rawBuildOutput)

        logViaBridge("Build failed. Filtered error report:\n```\n$cleanError\n```\nAsking AI to fix the issue...\n")
        bridge.updateStateBridge(AiWorkflowState.ANALYZING_BUILD_ERROR)

        val prompt = """
        The previous code generated a build error. Here are the specific compiler errors:
        ```
        $cleanError
        ```

        ${batchRulesText(activeBatchPreset)}

        Task: Fix these specific compiler errors.
        You MUST respond with a single JSON object matching the required schema (using "patches" for surgical fixes or "fileContent" for full files).
        """.trimIndent()

        var fixBatch = 1

        fun sendFixRequest(fixPrompt: String) {
            if (isCancelled) return
            conversation.addUserMessage(fixPrompt)
            logSectionToUi("USER PROMPT / CONTENT SENT (Fix Batch #$fixBatch)", fixPrompt)

            geminiHelper.sendApiRequest(
                contents = conversation.getContentsForApi(),
                callback = { response: JSONObject ->
                    if (isCancelled) return@sendApiRequest
                    try {
                        val responseText = geminiHelper.extractTextFromApiResponse(response)
                        logSectionToUi("CONTENT RECEIVED / LLM RESULT (Fix Batch #$fixBatch)", responseText)
                        conversation.addModelMessage(responseText)

                        val (mods, _) = parseFileModificationsWithMeta(responseText)
                        val fm = mods ?: FileModifications(
                            filesToWrite = emptyMap(),
                            filesToPatch = emptyMap(),
                            filesToDelete = emptyList(),
                            conclusion = null
                        )
                        if (fm.filesToWrite.isEmpty() && fm.filesToPatch.isEmpty()) {
                            finishAndMaybeBuild("AI analyzed the build error but did not suggest any file modifications.")
                        } else {
                            applyBatchChanges(fm, fixBatch) { more ->
                                if (more && fixBatch < MAX_API_BATCHES) {
                                    fixBatch++
                                    sendFixRequest("Fix Batch #${fixBatch - 1} applied. Send remaining fix files for Batch #$fixBatch and set hasMore=false when complete.")
                                } else {
                                    finishAndMaybeBuild(buildFinalSummary(fm))
                                }
                            }
                        }
                    } catch (e: JSONException) {
                        handleError("Failed to parse fix attempt: ${e.message}", e)
                    }
                },
                modelIdentifierOverride = null,
                responseSchemaJson = geminiHelper.getFileModificationsSchema(),
                responseMimeTypeOverride = "application/json"
            )
        }

        sendFixRequest(prompt)
    }

    fun cancelWorkflow() {
        isCancelled = true
        encounteredError = true
        geminiHelper.cancelCurrentRequest()
        AiForegroundService.stop(bridge.getContextBridge())
        logViaBridge("\n🛑 AI Generation stopped by user.\n")
        bridge.updateStateBridge(AiWorkflowState.IDLE)
    }

    private fun handleError(message: String, e: Exception?) {
        encounteredError = true
        Log.e("AI_PIPELINE", "handleError: $message", e)
        bridge.handleErrorBridge(message, e)
        AiForegroundService.stop(bridge.getContextBridge())
    }
}