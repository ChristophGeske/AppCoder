package com.itsaky.androidide.dialogs

import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_ANTHROPIC
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_GOOGLE
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_GROQ
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_OPENAI
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_XAI

data class ModelEntry(
    val id: String,
    val provider: String,
    val isFreeTier: Boolean
)

object AiModelCatalog {
    val allProviders = listOf(
        PROVIDER_GOOGLE to true,
        PROVIDER_GROQ to true,
        PROVIDER_ANTHROPIC to false,
        PROVIDER_OPENAI to false,
        PROVIDER_XAI to false
    )

    val predefinedModels = listOf(
        ModelEntry("gemini-3.8-flash", PROVIDER_GOOGLE, isFreeTier = true),
        ModelEntry("gemini-4-argon", PROVIDER_GOOGLE, isFreeTier = false),
        ModelEntry("gemini-3.1-pro-preview", PROVIDER_GOOGLE, isFreeTier = false),
        ModelEntry("gemini-3.6-flash", PROVIDER_GOOGLE, isFreeTier = true),
        ModelEntry("gemini-3.5-flash-lite", PROVIDER_GOOGLE, isFreeTier = true),
        ModelEntry("gemini-3.1-flash-lite", PROVIDER_GOOGLE, isFreeTier = true),
        ModelEntry("qwen/qwen3.8-27b", PROVIDER_GROQ, isFreeTier = true),
        ModelEntry("deepseek-r1-distill-llama-70b", PROVIDER_GROQ, isFreeTier = true),
        ModelEntry("qwen-qwq-32b", PROVIDER_GROQ, isFreeTier = true),
        ModelEntry("llama-3.3-70b-versatile", PROVIDER_GROQ, isFreeTier = true),
        ModelEntry("claude-3-7-sonnet-latest", PROVIDER_ANTHROPIC, isFreeTier = false),
        ModelEntry("claude-3-5-sonnet-latest", PROVIDER_ANTHROPIC, isFreeTier = false),
        ModelEntry("claude-3-5-haiku-latest", PROVIDER_ANTHROPIC, isFreeTier = false),
        ModelEntry("gpt-6-astra", PROVIDER_OPENAI, isFreeTier = false),
        ModelEntry("gpt-6.1-sol", PROVIDER_OPENAI, isFreeTier = false),
        ModelEntry("gpt-6-luna", PROVIDER_OPENAI, isFreeTier = false),
        ModelEntry("gpt-4o", PROVIDER_OPENAI, isFreeTier = false),
        ModelEntry("o3-mini", PROVIDER_OPENAI, isFreeTier = false),
        ModelEntry("grok-3-latest", PROVIDER_XAI, isFreeTier = false),
        ModelEntry("grok-3-mini-latest", PROVIDER_XAI, isFreeTier = false)
    )

    fun isModelForProvider(modelId: String, provider: String): Boolean {
        val predefined = predefinedModels.find { it.id.equals(modelId, ignoreCase = true) }
        if (predefined != null) return predefined.provider == provider

        val id = modelId.lowercase()
        return when (provider) {
            PROVIDER_GOOGLE -> id.contains("gemini")
            PROVIDER_GROQ -> id.contains("qwen") || id.contains("deepseek") || id.contains("llama") || id.contains("mixtral")
            PROVIDER_ANTHROPIC -> id.contains("claude")
            PROVIDER_OPENAI -> id.contains("gpt") || id.startsWith("o1") || id.startsWith("o3")
            PROVIDER_XAI -> id.contains("grok")
            else -> true
        }
    }

    fun isModelFreeForProvider(modelId: String, provider: String): Boolean {
        val predefined = predefinedModels.find { it.id.equals(modelId, ignoreCase = true) && it.provider == provider }
        if (predefined != null) return predefined.isFreeTier

        val id = modelId.lowercase()
        return when (provider) {
            PROVIDER_GOOGLE -> id.contains("flash") && !id.contains("pro")
            PROVIDER_GROQ -> true
            else -> false
        }
    }
}