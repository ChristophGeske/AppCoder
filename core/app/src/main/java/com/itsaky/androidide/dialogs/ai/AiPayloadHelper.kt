package com.itsaky.androidide.dialogs.ai

import android.util.Log
import com.itsaky.androidide.dialogs.AiCodePatch
import com.itsaky.androidide.dialogs.FileModifications
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_OPENAI
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object AiPayloadHelper {

    private const val TAG = "AiPayloadHelper"
    private const val GEMINI_PRO_THINK_MAX = 32768
    private const val GEMINI_FLASH_THINK_MAX = 24576

    fun getFileModificationsSchema(): String = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("filesToWrite", JSONObject().apply {
                put("type", "array")
                put("description", "Files to create, overwrite, or surgically patch.")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("filePath", JSONObject().apply { put("type", "string") })
                        put("fileContent", JSONObject().apply {
                            put("type", "string")
                            put("description", "Full file content for NEW files (or full rewrites). Leave empty string \"\" when using 'patches' on an existing file.")
                        })
                        put("patches", JSONObject().apply {
                            put("type", "array")
                            put("description", "Surgical search-and-replace blocks for existing files.")
                            put("items", JSONObject().apply {
                                put("type", "object")
                                put("properties", JSONObject().apply {
                                    put("search", JSONObject().apply {
                                        put("type", "string")
                                        put("description", "Exact unique multi-line code snippet from the existing file to find.")
                                    })
                                    put("replace", JSONObject().apply {
                                        put("type", "string")
                                        put("description", "New code snippet that replaces the 'search' block.")
                                    })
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
                put("items", JSONObject().apply { put("type", "string") })
            })
            put("requestMoreFiles", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().apply { put("type", "string") })
            })
            put("hasMore", JSONObject().apply {
                put("type", "boolean")
                put("description", "Set true if more files remain for a follow-up batch; never truncate a file mid-way. Set false when all files are finished.")
            })
            put("remainingFiles", JSONObject().apply {
                put("type", "array")
                put("description", "Relative paths of files still remaining for the next batch if hasMore is true, otherwise empty array [].")
                put("items", JSONObject().apply { put("type", "string") })
            })
            put("conclusion", JSONObject().apply {
                put("type", "string")
                put("description", "Short plain-text summary for the user (3-6 sentences).")
            })
            put("assetsToDownload", JSONObject().apply {
                put("type", "array")
                put("description", "Optional free online images/audio for AppCoder to download into res/drawable, res/raw, or assets. Silent confirmation on success; AppCoder only messages back if a URL fails.")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("targetPath", JSONObject().put("type", "string"))
                        put("url", JSONObject().put("type", "string"))
                    })
                    put("required", JSONArray().put("targetPath").put("url"))
                })
            })
            put("requestUserAssets", JSONObject().apply {
                put("type", "object")
                put("description", "Optional: ask the user to pick specific local images/files from their phone gallery to bundle into the app.")
                put("properties", JSONObject().apply {
                    put("targetDir", JSONObject().put("type", "string"))
                    put("allowMultiple", JSONObject().put("type", "boolean"))
                    put("includeImagesForModel", JSONObject().put("type", "boolean"))
                    put("prompt", JSONObject().put("type", "string"))
                })
            })
        })
        put(
            "required",
            JSONArray()
                .put("filesToWrite")
                .put("filesToDelete")
                .put("requestMoreFiles")
                .put("hasMore")
                .put("remainingFiles")
                .put("conclusion")
        )
    }.toString()

    fun getMinimalFilesSchema(): String = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("filesToWrite", JSONObject().apply {
                put("type", "array")
                put("items", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("filePath", JSONObject().apply { put("type", "string") })
                        put("fileContent", JSONObject().apply { put("type", "string") })
                    })
                    put("required", JSONArray().put("filePath").put("fileContent"))
                })
            })
        })
        put("required", JSONArray().put("filesToWrite"))
    }.toString()

    fun buildGeminiRequest(
        contents: List<JSONObject>,
        responseSchemaJson: String?,
        responseMimeTypeOverride: String?,
        effectiveModelIdentifier: String,
        onSchemaError: (String, Exception) -> Unit
    ): JSONObject? {
        val idLower = effectiveModelIdentifier.lowercase()
        val isGemini25 = idLower.startsWith("gemini-2.5")
        val isPro = idLower.contains("pro") || idLower.contains("argon")

        val generationConfig = JSONObject().apply {
            put("temperature", 1)
            put("maxOutputTokens", 65536)
            put("topP", 0.95)
            put("topK", 40)

            if (!responseSchemaJson.isNullOrBlank()) {
                put("response_mime_type", responseMimeTypeOverride ?: "application/json")
                try {
                    val originalSchema = JSONObject(responseSchemaJson)
                    val cleanedSchema = removeUnsupportedKeys(originalSchema) as JSONObject
                    put("response_schema", cleanedSchema)
                } catch (e: JSONException) {
                    onSchemaError("Invalid response_schema JSON: ${e.message}", e)
                    return null
                }
            }

            if (isGemini25) {
                val budget = if (isPro) GEMINI_PRO_THINK_MAX else GEMINI_FLASH_THINK_MAX
                put("thinkingConfig", JSONObject().apply {
                    put("thinkingBudget", budget)
                    put("includeThoughts", true)
                })
            }
        }

        return JSONObject().apply {
            put("contents", JSONArray(contents))
            put("generationConfig", generationConfig)
        }
    }

    fun buildOpenAiCompatibleRequest(
        modelId: String,
        provider: String,
        geminiContents: List<JSONObject>,
        responseSchemaJson: String?,
        isGroq: Boolean
    ): JSONObject {
        val userContent = flattenConversationText(geminiContents)
        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put(
                    "content",
                    "You are an expert Android developer. Always respond with a single valid JSON object matching the requested schema. Do not wrap the JSON in markdown prose."
                )
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", userContent)
            })
        }

        val body = JSONObject().apply {
            put("model", modelId)
            put("messages", messages)
            put("temperature", 0.6)
        }

        if (isGroq) {
            body.put("top_p", 0.95)
            body.put("max_completion_tokens", 16384)
            if (modelId.contains("qwen3.8", ignoreCase = true)) {
                body.put("reasoning_effort", "default")
            }
        } else if (!responseSchemaJson.isNullOrBlank() && provider == PROVIDER_OPENAI) {
            val idLower = modelId.lowercase()
            val supportsJsonSchema = (idLower.startsWith("gpt-6") || idLower.startsWith("gpt-5") ||
                    idLower.startsWith("gpt-4.1") || idLower.startsWith("gpt-4o") ||
                    idLower.startsWith("o1") || idLower.startsWith("o3") || idLower.startsWith("o4")) &&
                    !idLower.contains("nano")
            if (supportsJsonSchema) {
                body.put("response_format", JSONObject().apply {
                    put("type", "json_schema")
                    put("json_schema", JSONObject().apply {
                        put("name", "android_ide_schema")
                        put("strict", true)
                        put("schema", JSONObject(responseSchemaJson))
                    })
                })
            } else {
                body.put("response_format", JSONObject().put("type", "json_object"))
            }
        }
        return body
    }

    fun buildAnthropicRequest(
        modelId: String,
        geminiContents: List<JSONObject>
    ): JSONObject {
        val userContent = flattenConversationText(geminiContents)
        return JSONObject().apply {
            put("model", modelId)
            put("max_tokens", 8192)
            put(
                "system",
                "You are an expert Android developer. You MUST respond ONLY with a valid JSON object matching the required structure."
            )
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userContent)
                })
            })
        }
    }

    fun extractTextFromApiResponse(response: JSONObject): String {
        try {
            if (response.has("candidates")) {
                val parts = response.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: return ""

                var firstNonThought: String? = null
                var jsonLike: String? = null

                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val raw = part.optString("text", "")
                    if (raw.isBlank()) continue

                    val text = cleanModelOutputToJson(raw)
                    if (firstNonThought == null) firstNonThought = text
                    if (text.startsWith("{") && text.endsWith("}")) {
                        jsonLike = text
                        break
                    }
                }
                return jsonLike ?: firstNonThought ?: ""
            }

            if (response.has("choices")) {
                val firstChoice = response.optJSONArray("choices")?.optJSONObject(0) ?: return ""
                val message = firstChoice.optJSONObject("message") ?: return ""
                val content = message.optString("content", "")
                if (content.isNotBlank()) return cleanModelOutputToJson(content)

                val args = message.optJSONArray("tool_calls")
                    ?.optJSONObject(0)
                    ?.optJSONObject("function")
                    ?.optString("arguments", "") ?: ""
                return cleanModelOutputToJson(args)
            }

            if (response.has("content") && response.opt("content") is JSONArray) {
                val contentArr = response.optJSONArray("content") ?: return ""
                for (i in 0 until contentArr.length()) {
                    val block = contentArr.optJSONObject(i) ?: continue
                    if (block.optString("type") == "text") {
                        val txt = block.optString("text", "")
                        if (txt.isNotBlank()) return cleanModelOutputToJson(txt)
                    }
                }
            }

            return ""
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting content string from response", e)
            return ""
        }
    }

    fun parseFileModificationsResponse(jsonText: String): FileModifications? {
        val filesToWrite = mutableMapOf<String, String>()
        val filesToPatch = mutableMapOf<String, List<AiCodePatch>>()
        val filesToDelete = mutableListOf<String>()
        val requestMoreFiles = mutableListOf<String>()

        return try {
            val root = JSONObject(jsonText).unwrapDataIfPresent()

            root.optJSONArrayByKeys("filesToWrite", "files_to_write")?.forEachObject { fileObj ->
                val path = fileObj.optStringByKeys("filePath", "file_path")?.trim() ?: ""
                if (path.isNotEmpty()) {
                    val content = fileObj.optString("fileContent", "")
                    val parsedPatches = mutableListOf<AiCodePatch>()

                    fileObj.optJSONArray("patches")?.forEachObject { patchObj ->
                        val search = patchObj.optString("search", "")
                        val replace = patchObj.optString("replace", "")
                        if (search.isNotEmpty()) {
                            parsedPatches.add(AiCodePatch(search = search, replace = replace))
                        }
                    }

                    if (parsedPatches.isNotEmpty()) filesToPatch[path] = parsedPatches
                    if (content.isNotBlank() || parsedPatches.isEmpty()) filesToWrite[path] = content
                }
            }

            root.optJSONArrayByKeys("filesToDelete", "files_to_delete")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val path = arr.optString(i, "").trim()
                    if (path.isNotEmpty()) filesToDelete.add(path)
                }
            }

            root.optJSONArrayByKeys("requestMoreFiles", "request_more_files")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val path = arr.optString(i, "").trim()
                    if (path.isNotEmpty()) requestMoreFiles.add(path)
                }
            }

            val remainingFiles = mutableListOf<String>()
            root.optJSONArrayByKeys("remainingFiles", "remaining_files")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val path = arr.optString(i, "").trim()
                    if (path.isNotEmpty()) remainingFiles.add(path)
                }
            }
            val hasMore = root.optBoolean("hasMore", false) ||
                    root.optBoolean("has_more", false) ||
                    remainingFiles.isNotEmpty()

            val assetsToDownload = mutableListOf<AssetDownloadRequest>()
            root.optJSONArrayByKeys("assetsToDownload", "assets_to_download")?.forEachObject { aObj ->
                val tPath = aObj.optStringByKeys("targetPath", "target_path")?.trim().orEmpty()
                val url = aObj.optString("url", "").trim()
                if (tPath.isNotBlank() && url.isNotBlank()) {
                    assetsToDownload.add(AssetDownloadRequest(tPath, url))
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

            val conclusion = root.optStringByKeys("conclusion", "summary")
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
        } catch (e: JSONException) {
            Log.e(TAG, "Error parsing FileModifications JSON: ${e.message}", e)
            null
        }
    }

    fun parseMinimalFilesResponse(jsonText: String): Map<String, String>? {
        val filesMap = mutableMapOf<String, String>()
        try {
            val root = JSONObject(jsonText).unwrapDataIfPresent()
            root.optJSONArrayByKeys("filesToWrite", "files_to_write")?.forEachObject { obj ->
                val path = obj.optStringByKeys("filePath", "file_path") ?: ""
                val content = obj.optStringByKeys("fileContent", "file_content") ?: ""
                if (path.isNotBlank()) filesMap[path] = content
            }
        } catch (e: JSONException) {
            Log.e(TAG, "Error parsing AiMinimalFilesResponse JSON: ${e.message}", e)
            return null
        }
        return filesMap.takeIf { it.isNotEmpty() }
    }

    private fun flattenConversationText(geminiContents: List<JSONObject>): String {
        return StringBuilder().apply {
            geminiContents.forEach { content ->
                content.optJSONArray("parts")?.let { parts ->
                    for (i in 0 until parts.length()) {
                        val t = parts.optJSONObject(i)?.optString("text", "")
                        if (!t.isNullOrBlank()) append(t).append("\n")
                    }
                }
            }
        }.toString()
    }

    private fun removeUnsupportedKeys(json: Any): Any {
        when (json) {
            is JSONObject -> {
                val keysToRemove = mutableListOf<String>()
                val iterator = json.keys()
                while (iterator.hasNext()) {
                    val key = iterator.next()
                    if (key == "additionalProperties") {
                        keysToRemove.add(key)
                    } else {
                        removeUnsupportedKeys(json.get(key))
                    }
                }
                for (key in keysToRemove) json.remove(key)
            }
            is JSONArray -> {
                for (i in 0 until json.length()) removeUnsupportedKeys(json.get(i))
            }
        }
        return json
    }

    private fun cleanModelOutputToJson(rawText: String): String {
        var t = rawText.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "").trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```")
            val newlineIdx = t.indexOf('\n')
            if (newlineIdx != -1) t = t.substring(newlineIdx + 1)
            if (t.endsWith("```")) t = t.removeSuffix("```")
            t = t.trim()
        }
        val firstBrace = t.indexOf('{')
        val lastBrace = t.lastIndexOf('}')
        if (firstBrace != -1 && lastBrace > firstBrace) {
            return t.substring(firstBrace, lastBrace + 1)
        }
        return t
    }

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
            val v = this.optString(k, "")
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun JSONArray.forEachObject(action: (JSONObject) -> Unit) {
        for (i in 0 until length()) {
            val obj = optJSONObject(i)
            if (obj != null) action(obj)
        }
    }
}