package com.itsaky.androidide.dialogs.ai

import com.itsaky.androidide.dialogs.GeminiHelper.Companion.DEFAULT_GEMINI_MODEL
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_ANTHROPIC
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_GOOGLE
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_GROQ
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_OPENAI
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_XAI
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object AiModelCatalog {

    val CURATED_GEMINI_CODING_MODELS = listOf(
        "gemini-3.8-flash",
        "gemini-4-argon",
        "gemini-3.1-pro-preview",
        "gemini-3.6-flash",
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
        "gemini-3-flash-preview"
    )

    val GEMINI_FALLBACK_CHAIN = listOf(
        "gemini-4-argon",
        "gemini-3.1-pro-preview",
        "gemini-3.8-flash",
        "gemini-3.6-flash",
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite"
    )

    fun getAvailableProviders(freeOnly: Boolean): List<String> = if (freeOnly) {
        listOf(PROVIDER_GOOGLE, PROVIDER_GROQ)
    } else {
        listOf(PROVIDER_GOOGLE, PROVIDER_GROQ, PROVIDER_OPENAI, PROVIDER_ANTHROPIC, PROVIDER_XAI)
    }

    fun hasFreeTier(provider: String): Boolean =
        provider == PROVIDER_GOOGLE || provider == PROVIDER_GROQ

    /**
     * Offline fallback lists only.
     * gemini-4-hydrogen is intentionally NOT hardcoded so seeing it in Settings
     * proves the live free API query succeeded.
     */
    fun getOfflineFallbackModels(provider: String, freeOnly: Boolean): List<String> = when (provider) {
        PROVIDER_GOOGLE -> if (freeOnly) {
            listOf(
                "gemini-3.8-flash",
                "gemini-3.6-flash",
                "gemini-3.5-flash-lite",
                "gemini-3.1-flash-lite"
            )
        } else {
            listOf(
                "gemini-3.8-flash",
                "gemini-3.6-flash",
                "gemini-3.5-flash-lite",
                "gemini-3.1-flash-lite",
                "gemini-3.1-pro-preview",
                "gemini-4-carbon",
                "gemini-4-neon"
            )
        }
        PROVIDER_GROQ -> listOf(
            "llama-3.3-70b-versatile",
            "qwen-2.5-coder-32b",
            "deepseek-r1-distill-llama-70b",
            "llama-3.1-8b-instant"
        )
        PROVIDER_OPENAI -> listOf("gpt-4.1", "gpt-4.1-mini", "o4-mini", "gpt-4o")
        PROVIDER_ANTHROPIC -> listOf("claude-sonnet-4-20250514", "claude-3-7-sonnet-latest", "claude-3-5-haiku-latest")
        PROVIDER_XAI -> listOf("grok-3", "grok-3-mini")
        else -> listOf(DEFAULT_GEMINI_MODEL)
    }

    fun isLikelyFreeModel(provider: String, modelId: String): Boolean {
        val m = modelId.lowercase()
        return when (provider) {
            PROVIDER_GOOGLE -> {
                val paidOnly = m.contains("pro") || m.contains("ultra") ||
                        m.contains("carbon") || m.contains("neon") || m.contains("argon")
                !paidOnly
            }
            PROVIDER_GROQ -> true
            else -> true
        }
    }

    fun normalizeModelId(modelId: String): String = when (modelId.trim()) {
        "", "gemini-3.5-flash", "gemini-2.5-pro" -> DEFAULT_GEMINI_MODEL
        "gemini-3.7-flash" -> "gemini-3.6-flash"
        "gemini-2.5-flash" -> "gemini-3.5-flash-lite"
        "gemini-3.1-pro" -> "gemini-3.1-pro-preview"
        else -> modelId.trim()
    }

    fun resolveProviderForModel(modelId: String, currentProvider: String): String {
        val id = modelId.lowercase()
        return when {
            id.startsWith("gemini") || id.startsWith("gemma") -> PROVIDER_GOOGLE
            id.startsWith("claude") -> PROVIDER_ANTHROPIC
            id.startsWith("grok") -> PROVIDER_XAI
            id.startsWith("gpt-") || id.startsWith("o1") || id.startsWith("o3") ||
                    id.startsWith("o4") || id.startsWith("o5") || id.startsWith("codex") -> PROVIDER_OPENAI
            id.contains("qwen") || id.contains("deepseek") || id.contains("llama") -> PROVIDER_GROQ
            else -> currentProvider
        }
    }

    /**
     * Queries each provider's free GET /models metadata endpoint (0 tokens charged).
     * Returns an empty list on blank key, offline state, or auth failure so callers can
     * cleanly display cached/offline fallback status.
     */
    fun fetchAvailableModels(
        provider: String,
        apiKey: String,
        uiThreadExecutor: (block: () -> Unit) -> Unit,
        callback: (List<String>) -> Unit
    ) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) {
            uiThreadExecutor { callback(emptyList()) }
            return
        }

        val reqBuilder = when (provider) {
            PROVIDER_GOOGLE -> Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models?key=$trimmedKey&pageSize=1000")
                .get()
            PROVIDER_ANTHROPIC -> Request.Builder()
                .url("https://api.anthropic.com/v1/models?limit=100")
                .addHeader("x-api-key", trimmedKey)
                .addHeader("anthropic-version", "2023-06-01")
                .get()
            PROVIDER_GROQ -> Request.Builder()
                .url("https://api.groq.com/openai/v1/models")
                .addHeader("Authorization", "Bearer $trimmedKey")
                .get()
            PROVIDER_XAI -> Request.Builder()
                .url("https://api.x.ai/v1/models")
                .addHeader("Authorization", "Bearer $trimmedKey")
                .get()
            PROVIDER_OPENAI -> Request.Builder()
                .url("https://api.openai.com/v1/models")
                .addHeader("Authorization", "Bearer $trimmedKey")
                .get()
            else -> {
                uiThreadExecutor { callback(emptyList()) }
                return
            }
        }

        val quickClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        quickClient.newCall(reqBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                uiThreadExecutor { callback(emptyList()) }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string()
                response.body?.close()
                if (!response.isSuccessful || body.isNullOrBlank()) {
                    uiThreadExecutor { callback(emptyList()) }
                    return
                }
                val parsed = parseLiveModelsResponse(provider, body)
                uiThreadExecutor { callback(parsed) }
            }
        })
    }

    private fun parseLiveModelsResponse(provider: String, jsonBody: String): List<String> {
        return try {
            val root = JSONObject(jsonBody)
            val result = linkedSetOf<String>()

            if (provider == PROVIDER_GOOGLE) {
                val arr = root.optJSONArray("models") ?: return emptyList()
                val excludedKeywords = listOf(
                    "embedding", "aqa", "imagen", "veo", "tts", "live", "audio",
                    "image", "banana", "transcribe", "translate", "robotics",
                    "omni", "computer-use", "vision", "bisection", "learnlm",
                    "gemini-2.0", "gemini-1."
                )
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val methods = obj.optJSONArray("supportedGenerationMethods")
                    var supportsGenerate = false
                    if (methods != null) {
                        for (m in 0 until methods.length()) {
                            if (methods.optString(m) == "generateContent") {
                                supportsGenerate = true
                                break
                            }
                        }
                    }
                    if (!supportsGenerate) continue

                    val id = obj.optString("name", "").removePrefix("models/").trim()
                    val lower = id.lowercase()
                    if (id.isBlank()) continue
                    if (!lower.startsWith("gemini-") && !lower.startsWith("gemma-")) continue
                    if (excludedKeywords.any { lower.contains(it) }) continue
                    result.add(id)
                }

                result.sortedWith(
                    compareBy<String>(
                        { id ->
                            val l = id.lowercase()
                            when {
                                l.startsWith("gemini-4-") -> 0
                                l.startsWith("gemini-3.") || l.startsWith("gemini-3-") -> 1
                                l.startsWith("gemini-2.") || l.startsWith("gemini-2-") -> 2
                                l.startsWith("gemma-") -> 3
                                else -> 4
                            }
                        },
                        { id ->
                            val num = Regex("""gemini-(\d+(?:\.\d+)?)""").find(id.lowercase())
                                ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                            -num
                        },
                        { it }
                    )
                )
            } else {
                val arr = root.optJSONArray("data") ?: return emptyList()
                val excluded = listOf(
                    "whisper", "tts", "audio", "realtime", "dall-e", "embedding",
                    "moderation", "transcribe", "image", "imagine", "video", "sora",
                    "guard", "playai", "orpheus", "search", "voice", "babbage", "davinci"
                )
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val lower = id.lowercase()
                    if (id.isBlank()) continue
                    if (excluded.any { lower.contains(it) }) continue
                    if (provider == PROVIDER_OPENAI) {
                        val validOpenAi = lower.startsWith("gpt-") || lower.startsWith("o1") ||
                                lower.startsWith("o3") || lower.startsWith("o4") || lower.startsWith("o5") ||
                                lower.startsWith("codex") || lower.startsWith("chatgpt")
                        if (!validOpenAi) continue
                    }
                    result.add(id)
                }
                result.sortedDescending()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}