// File: com/itsaky/androidide/dialogs/GeminiHelper.kt
package com.itsaky.androidide.dialogs

import android.util.Log
import com.itsaky.androidide.dialogs.ai.AiPayloadHelper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import com.itsaky.androidide.dialogs.ai.AiModelCatalog

data class AiCodePatch(
    val search: String,
    val replace: String
)

data class AiFileInstruction(
    val filePath: String,
    val fileContent: String,
    val patches: List<AiCodePatch> = emptyList()
)

data class AiStructuredResponse(
    val filesToWrite: List<AiFileInstruction>? = null,
    val filesToDelete: List<String>? = null,
    val conclusion: String? = null
)

data class AiMinimalFilesResponse(val filesToWrite: List<AiFileInstruction>? = null)
data class AiSummaryResponse(val summary: String?)

data class FileModifications(
    val filesToWrite: Map<String, String>,
    val filesToPatch: Map<String, List<AiCodePatch>> = emptyMap(),
    val filesToDelete: List<String>,
    val requestMoreFiles: List<String> = emptyList(),
    val conclusion: String?,
    val hasMore: Boolean = false,
    val remainingFiles: List<String> = emptyList(),
    val assetsToDownload: List<com.itsaky.androidide.dialogs.ai.AssetDownloadRequest> = emptyList(),
    val requestUserAssets: com.itsaky.androidide.dialogs.ai.UserAssetRequest? = null,
    val toolCalls: List<com.itsaky.androidide.appcoder.tools.AiToolCall> = emptyList()
)

data class DowngradeData(
    val failedModel: String,
    val fallbackModel: String,
    val reason: String,
    val resumeAction: () -> Unit
)

data class MinimalBatchResult(
    val filesToWrite: Map<String, String>,
    val unchanged: List<String>
)

class GeminiHelper(
    private val apiKeyProvider: () -> String,
    private val errorHandlerCallback: (String, Exception?) -> Unit,
    private val uiThreadExecutor: (block: () -> Unit) -> Unit,
    private val onDowngradeSuggested: (DowngradeData) -> Unit,
    private val onRequestFired: (String) -> Unit
) {
    var allowDowngradePrompt: Boolean = true
    var retryLogger: ((String) -> Unit)? = null
    var currentFetchedModels: List<String> = emptyList()
    var currentProvider: String = PROVIDER_GOOGLE
        private set
    var currentModelIdentifier: String = DEFAULT_GEMINI_MODEL
        private set

    companion object {
        const val PROVIDER_GOOGLE = "Google (Gemini)"
        const val PROVIDER_GROQ = "Groq (DeepSeek, Qwen)"
        const val PROVIDER_OPENAI = "OpenAI"
        const val PROVIDER_ANTHROPIC = "Anthropic (Claude)"
        const val PROVIDER_XAI = "xAI (Grok)"

        const val DEFAULT_GEMINI_MODEL = "gemini-3.8-flash"
        private const val PIPE = "AI_PIPELINE"
        private val RETRYABLE_HTTP_CODES = setOf(408, 429, 500, 502, 503, 504)
        private const val MAX_HTTP_RETRIES = 4

        val CURATED_GEMINI_CODING_MODELS: List<String>
            get() = AiModelCatalog.CURATED_GEMINI_CODING_MODELS

        fun getAvailableProviders(freeOnly: Boolean): List<String> =
            AiModelCatalog.getAvailableProviders(freeOnly)

        fun hasFreeTier(provider: String): Boolean =
            AiModelCatalog.hasFreeTier(provider)

        fun getOfflineFallbackModels(provider: String, freeOnly: Boolean): List<String> =
            AiModelCatalog.getOfflineFallbackModels(provider, freeOnly)

        fun isLikelyFreeModel(provider: String, modelId: String): Boolean =
            AiModelCatalog.isLikelyFreeModel(provider, modelId)

        private fun backoffDelayMs(attempt: Int): Long {
            val base = (2000L shl attempt).coerceAtMost(20000L)
            val jitter = kotlin.random.Random.Default.nextLong(0L, 400L)
            return base + jitter
        }

        fun classifyHttpFailureReason(code: Int, detail: String): String {
            val d = detail.lowercase()
            return when (code) {
                429 -> {
                    val isQuota = d.contains("quota") || d.contains("billing") ||
                            d.contains("exhausted") || d.contains("credit") || d.contains("limit exceeded")
                    if (isQuota) "API Quota Exhausted" else "Rate Limit Reached"
                }
                502, 503, 504, 529 -> "Temporary Server Overload (NOT a quota limit)"
                401, 403 -> "Authentication / API Key Error"
                404 -> "Model Endpoint Unavailable"
                else -> "API Error (HTTP $code)"
            }
        }

        fun formatHttpError(modelId: String, code: Int, detail: String): String {
            val reason = classifyHttpFailureReason(code, detail)
            val advice = when (code) {
                429 -> {
                    val isQuota = reason.contains("Quota", ignoreCase = true)
                    if (isQuota) {
                        "Your free or billing quota for '$modelId' is exhausted. Switch to another model, wait for quota reset, or use AI Chat Mode (free with your chat app)."
                    } else {
                        "Too many requests sent in a short time. Wait ~1 minute and try again, or switch models."
                    }
                }
                502, 503, 504, 529 ->
                    "The provider's API servers are temporarily overloaded — this is NOT your rate limit or quota. Try again in a few minutes or pick another model."
                401, 403 ->
                    "Check your API key and permissions for '$modelId' in ⚙ Settings."
                404 ->
                    "Model '$modelId' was not found on this provider's endpoint. Refresh live models in ⚙ Settings."
                else ->
                    "Request to '$modelId' failed."
            }
            val cleanDetail = detail.trim().take(600)
            return if (cleanDetail.isNotBlank()) {
                "$reason ($modelId, HTTP $code)\n$advice\n\nProvider details: $cleanDetail"
            } else {
                "$reason ($modelId, HTTP $code)\n$advice"
            }
        }
    }

    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var isRequestCancelled = false

    fun cancelCurrentRequest() {
        isRequestCancelled = true
        try {
            activeCall?.cancel()
        } catch (_: Exception) {}
        activeCall = null
    }

    fun setProvider(provider: String) {
        currentProvider = provider
    }

    fun setModel(modelId: String) {
        currentModelIdentifier = AiModelCatalog.normalizeModelId(modelId)
        Log.i(PIPE, "Model set to: $currentModelIdentifier (Provider: $currentProvider)")
    }

    fun fetchAvailableModels(provider: String, apiKey: String, callback: (List<String>) -> Unit) {
        AiModelCatalog.fetchAvailableModels(provider, apiKey, uiThreadExecutor) { models ->
            if (models.isNotEmpty()) currentFetchedModels = models
            callback(models)
        }
    }

    internal fun getFileModificationsSchema(): String = AiPayloadHelper.getFileModificationsSchema()
    internal fun getMinimalFilesSchema(): String = AiPayloadHelper.getMinimalFilesSchema()
    fun extractTextFromApiResponse(response: JSONObject): String = AiPayloadHelper.extractTextFromApiResponse(response)
    fun parseFileModificationsResponse(jsonText: String): FileModifications? = AiPayloadHelper.parseFileModificationsResponse(jsonText)
    fun parseMinimalFilesResponse(jsonText: String): Map<String, String>? = AiPayloadHelper.parseMinimalFilesResponse(jsonText)

    fun sendApiRequest(
        contents: List<JSONObject>,
        callback: (JSONObject) -> Unit,
        modelIdentifierOverride: String? = null,
        responseSchemaJson: String? = null,
        responseMimeTypeOverride: String? = "application/json",
        onErrorOverride: ((String, Exception?) -> Unit)? = null
    ) {
        isRequestCancelled = false
        val reportError = onErrorOverride ?: errorHandlerCallback
        val apiKey = apiKeyProvider()
        if (apiKey.isBlank()) {
            uiThreadExecutor { reportError("API Key is not set.", null) }
            return
        }

        val initialModelId = modelIdentifierOverride ?: currentModelIdentifier

        fun buildRequestForModel(modelId: String): Pair<Request, OkHttpClient>? {
            val provider = AiModelCatalog.resolveProviderForModel(modelId, currentProvider)
            val jsonMediaType = "application/json; charset=utf-8".toMediaType()

            return when (provider) {
                PROVIDER_GOOGLE -> {
                    val requestJson = AiPayloadHelper.buildGeminiRequest(
                        contents = contents,
                        responseSchemaJson = responseSchemaJson,
                        responseMimeTypeOverride = responseMimeTypeOverride,
                        effectiveModelIdentifier = modelId,
                        onSchemaError = { msg, ex -> uiThreadExecutor { reportError(msg, ex) } }
                    ) ?: return null
                    val url = "https://generativelanguage.googleapis.com/v1beta/models/${modelId}:generateContent?key=$apiKey"
                    val req = Request.Builder()
                        .url(url)
                        .post(requestJson.toString().toRequestBody(jsonMediaType))
                        .build()
                    req to clientForModel()
                }
                PROVIDER_ANTHROPIC -> {
                    val requestJson = AiPayloadHelper.buildAnthropicRequest(modelId, contents)
                    val req = Request.Builder()
                        .url("https://api.anthropic.com/v1/messages")
                        .addHeader("x-api-key", apiKey)
                        .addHeader("anthropic-version", "2023-06-01")
                        .post(requestJson.toString().toRequestBody(jsonMediaType))
                        .build()
                    req to clientForModel()
                }
                else -> {
                    val isGroq = provider == PROVIDER_GROQ
                    val url = when (provider) {
                        PROVIDER_GROQ -> "https://api.groq.com/openai/v1/chat/completions"
                        PROVIDER_XAI -> "https://api.x.ai/v1/chat/completions"
                        else -> "https://api.openai.com/v1/chat/completions"
                    }
                    val requestJson = AiPayloadHelper.buildOpenAiCompatibleRequest(
                        modelId = modelId,
                        provider = provider,
                        geminiContents = contents,
                        responseSchemaJson = responseSchemaJson,
                        isGroq = isGroq
                    )
                    val req = Request.Builder()
                        .url(url)
                        .addHeader("Authorization", "Bearer $apiKey")
                        .post(requestJson.toString().toRequestBody(jsonMediaType))
                        .build()
                    req to clientForModel()
                }
            }
        }

        fun enqueueWithRetry(modelId: String, attempt: Int, fallbackUsed: Boolean) {
            if (isRequestCancelled) return
            val pair = buildRequestForModel(modelId) ?: return
            val (req, http) = pair

            uiThreadExecutor { onRequestFired(modelId) }

            val call = http.newCall(req)
            activeCall = call
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled() || isRequestCancelled) {
                        activeCall = null
                        return
                    }
                    val retryableNet = (e is SocketTimeoutException) || (e is UnknownHostException)
                    if (retryableNet && attempt < MAX_HTTP_RETRIES) {
                        val delay = backoffDelayMs(attempt)
                        uiThreadExecutor {
                            retryLogger?.invoke("⏳ Network timeout on $modelId. Retrying in ${delay / 1000}s (Attempt ${attempt + 1}/$MAX_HTTP_RETRIES)...\n")
                        }
                        Thread {
                            try { Thread.sleep(delay) } catch (_: InterruptedException) {}
                            if (!call.isCanceled() && !isRequestCancelled) {
                                enqueueWithRetry(modelId, attempt + 1, fallbackUsed)
                            }
                        }.start()
                        return
                    }
                    activeCall = null
                    uiThreadExecutor { reportError("API Network Error ($modelId): ${e.message}", e) }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (call.isCanceled() || isRequestCancelled) {
                        response.body?.close()
                        activeCall = null
                        return
                    }
                    val responseBody = response.body?.string()
                    try {
                        if (!response.isSuccessful || responseBody == null) {
                            var detail = responseBody ?: "No error body"
                            val code = response.code
                            try {
                                val j = JSONObject(responseBody ?: "")
                                detail = j.optJSONObject("error")?.optString("message", detail) ?: j.optString("message", detail)
                            } catch (_: Exception) {}

                            val isQuotaOrOverloadOrNotFound = code == 429 || code == 503 || code == 404
                            val resolvedProvider = AiModelCatalog.resolveProviderForModel(modelId, currentProvider)
                            if (isQuotaOrOverloadOrNotFound && allowDowngradePrompt && resolvedProvider == PROVIDER_GOOGLE) {
                                val reason = classifyHttpFailureReason(code, detail)
                                val chain = AiModelCatalog.GEMINI_FALLBACK_CHAIN
                                val staticIndex = chain.indexOfFirst { modelId.equals(it, ignoreCase = true) }
                                val nextModel = when {
                                    staticIndex != -1 && staticIndex < chain.lastIndex -> chain[staticIndex + 1]
                                    staticIndex == -1 && !modelId.equals(DEFAULT_GEMINI_MODEL, ignoreCase = true) -> DEFAULT_GEMINI_MODEL
                                    else -> null
                                }

                                if (nextModel != null && !isRequestCancelled) {
                                    uiThreadExecutor {
                                        onDowngradeSuggested(DowngradeData(modelId, nextModel, reason) {
                                            setModel(nextModel)
                                            enqueueWithRetry(nextModel, 0, fallbackUsed = true)
                                        })
                                    }
                                    return
                                }
                            }

                            if (RETRYABLE_HTTP_CODES.contains(code) && attempt < MAX_HTTP_RETRIES) {
                                val delay = backoffDelayMs(attempt)
                                val retryReason = classifyHttpFailureReason(code, detail)
                                uiThreadExecutor {
                                    retryLogger?.invoke("⏳ $retryReason (HTTP $code on $modelId). Retrying in ${delay / 1000}s (Attempt ${attempt + 1}/$MAX_HTTP_RETRIES)...\n")
                                }
                                Thread {
                                    try { Thread.sleep(delay) } catch (_: InterruptedException) {}
                                    if (!call.isCanceled() && !isRequestCancelled) {
                                        enqueueWithRetry(modelId, attempt + 1, fallbackUsed)
                                    }
                                }.start()
                                return
                            }

                            activeCall = null
                            uiThreadExecutor { reportError(formatHttpError(modelId, code, detail), null) }
                            return
                        }

                        activeCall = null
                        val jsonResponse = JSONObject(responseBody)
                        uiThreadExecutor { callback(jsonResponse) }
                    } catch (e: Exception) {
                        activeCall = null
                        uiThreadExecutor { reportError("Error processing API response ($modelId): ${e.message}", e) }
                    } finally {
                        response.body?.close()
                    }
                }
            })
        }

        enqueueWithRetry(initialModelId, attempt = 0, fallbackUsed = false)
    }

    private fun clientForModel(): OkHttpClient {
        return baseClient.newBuilder()
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .connectTimeout(60, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
    }
}