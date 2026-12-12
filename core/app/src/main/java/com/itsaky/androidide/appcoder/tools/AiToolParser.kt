package com.itsaky.androidide.appcoder.tools

import com.itsaky.androidide.dialogs.ai.AssetDownloadRequest
import com.itsaky.androidide.dialogs.ai.UserAssetRequest
import org.json.JSONArray

data class ParsedToolInvocations(
    val toolCalls: List<AiToolCall>,
    val assetsToDownload: List<AssetDownloadRequest>,
    val requestUserAssets: UserAssetRequest?
) {
    val isEmpty: Boolean
        get() = toolCalls.isEmpty() && assetsToDownload.isEmpty() && requestUserAssets == null
}

object AiToolParser {

    private val GENERIC_TOOL_REGEX = Regex(
        """(?:={3,}|<{2,})\s*TOOL\s*:\s*([^\n<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val LEGACY_DOWNLOAD_ASSET_REGEX = Regex(
        """(?:={3,}|<{2,})\s*DOWNLOAD[_\s-]?ASSET\s*:\s*([^\n|<>]+?)\s*\|\s*(https?://[^\n=<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )
    private val LEGACY_REQUEST_USER_ASSETS_REGEX = Regex(
        """(?:={3,}|<{2,})\s*REQUEST[_\s-]?USER[_\s-]?ASSETS\s*:\s*([^\n=<>]+?)\s*(?:={3,}|>{2,})""",
        RegexOption.IGNORE_CASE
    )

    fun containsToolMarker(text: String): Boolean {
        return GENERIC_TOOL_REGEX.containsMatchIn(text) ||
                LEGACY_DOWNLOAD_ASSET_REGEX.containsMatchIn(text) ||
                LEGACY_REQUEST_USER_ASSETS_REGEX.containsMatchIn(text)
    }

    fun parseMarkerTools(body: String): ParsedToolInvocations {
        val calls = mutableListOf<AiToolCall>()
        val downloads = mutableListOf<AssetDownloadRequest>()
        var userAssets: UserAssetRequest? = null

        // 1. Unified ===TOOL: name | key=value | ...=== syntax
        for (match in GENERIC_TOOL_REGEX.findAll(body)) {
            val rawSpec = match.groupValues[1].trim()
            val parts = rawSpec.split('|').map { it.trim() }.filter { it.isNotBlank() }
            if (parts.isEmpty()) continue

            val toolName = parts.first().lowercase()
            val args = parseKeyValueParts(parts.drop(1))
            val call = AiToolCall(toolName = toolName, arguments = args)
            calls.add(call)

            mapCallToTypedAction(call, downloads)?.let { userAssets = it }
        }

        // 2. Backwards-compatible ===DOWNLOAD_ASSET: path | url===
        for (match in LEGACY_DOWNLOAD_ASSET_REGEX.findAll(body)) {
            val targetPath = cleanPath(match.groupValues[1])
            val url = match.groupValues[2].trim()
            if (targetPath.isNotBlank() && url.isNotBlank()) {
                val req = AssetDownloadRequest(targetPath, url)
                downloads.add(req)
                calls.add(
                    AiToolCall(
                        toolName = AiToolRegistry.TOOL_DOWNLOAD_ASSET,
                        arguments = mapOf("target" to targetPath, "url" to url)
                    )
                )
            }
        }

        // 3. Backwards-compatible ===REQUEST_USER_ASSETS: target=... | ...===
        LEGACY_REQUEST_USER_ASSETS_REGEX.find(body)
            ?.groupValues?.get(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { spec ->
                val args = parseKeyValueParts(spec.split('|').map { it.trim() }.filter { it.isNotBlank() })
                val parsed = buildUserAssetRequest(args)
                userAssets = parsed
                calls.add(AiToolCall(toolName = AiToolRegistry.TOOL_REQUEST_USER_ASSETS, arguments = args))
            }

        return ParsedToolInvocations(
            toolCalls = calls,
            assetsToDownload = downloads.distinctBy { "${it.targetPath}|${it.url}" },
            requestUserAssets = userAssets
        )
    }

    fun parseJsonToolCalls(toolCallsArray: JSONArray?): ParsedToolInvocations {
        if (toolCallsArray == null) {
            return ParsedToolInvocations(emptyList(), emptyList(), null)
        }

        val calls = mutableListOf<AiToolCall>()
        val downloads = mutableListOf<AssetDownloadRequest>()
        var userAssets: UserAssetRequest? = null

        for (i in 0 until toolCallsArray.length()) {
            val obj = toolCallsArray.optJSONObject(i) ?: continue
            val toolName = obj.optString("tool", "").ifBlank { obj.optString("name", "") }.trim().lowercase()
            if (toolName.isBlank()) continue

            val argsObj = obj.optJSONObject("arguments")
            val args = linkedMapOf<String, String>()
            if (argsObj != null) {
                val keys = argsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    args[k.lowercase()] = argsObj.optString(k, "").trim()
                }
            }
            val call = AiToolCall(toolName, args)
            calls.add(call)
            mapCallToTypedAction(call, downloads)?.let { userAssets = it }
        }

        return ParsedToolInvocations(
            toolCalls = calls,
            assetsToDownload = downloads.distinctBy { "${it.targetPath}|${it.url}" },
            requestUserAssets = userAssets
        )
    }

    private fun mapCallToTypedAction(
        call: AiToolCall,
        downloadsOut: MutableList<AssetDownloadRequest>
    ): UserAssetRequest? {
        return when (call.toolName) {
            AiToolRegistry.TOOL_DOWNLOAD_ASSET -> {
                val target = cleanPath(call.arguments["target"] ?: call.arguments["targetpath"] ?: "")
                val url = (call.arguments["url"] ?: "").trim()
                if (target.isNotBlank() && url.isNotBlank()) {
                    downloadsOut.add(AssetDownloadRequest(target, url))
                }
                null
            }
            AiToolRegistry.TOOL_REQUEST_USER_ASSETS -> buildUserAssetRequest(call.arguments)
            else -> null
        }
    }

    private fun parseKeyValueParts(parts: List<String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (part in parts) {
            val eqIdx = part.indexOf('=')
            if (eqIdx > 0) {
                val key = part.substring(0, eqIdx).trim().lowercase()
                // Splits on FIRST '=' only so URLs with query parameters (?w=200&h=200) stay intact
                val value = part.substring(eqIdx + 1).trim()
                if (key.isNotBlank()) result[key] = value
            } else if ("prompt" !in result) {
                result["prompt"] = part
            }
        }
        return result
    }

    private fun buildUserAssetRequest(args: Map<String, String>): UserAssetRequest {
        val targetDir = (args["target"] ?: args["dir"] ?: args["targetdir"])
            ?.takeIf { it.isNotBlank() }
            ?: AiToolRegistry.DEFAULT_DRAWABLE_DIR

        val multipleRaw = args["multiple"] ?: args["allowmultiple"]
        val countRaw = args["count"]
        val allowMultiple = when {
            multipleRaw != null -> !multipleRaw.equals("false", ignoreCase = true)
            countRaw != null -> !countRaw.equals("single", ignoreCase = true) && countRaw != "1"
            else -> true
        }

        val includeImages = (args["includeimages"] ?: args["includeimagesformodel"] ?: args["sendimages"])
            ?.equals("true", ignoreCase = true) ?: false

        val prompt = (args["prompt"] ?: args["message"] ?: args["description"])
            ?.takeIf { it.isNotBlank() }
            ?: "Select images or files from your phone to include in this app."

        return UserAssetRequest(
            targetDir = targetDir,
            allowMultiple = allowMultiple,
            includeImagesForModel = includeImages,
            prompt = prompt
        )
    }

    private fun cleanPath(rawPath: String): String {
        return rawPath
            .trim()
            .removeSurrounding("`")
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .trim()
    }
}