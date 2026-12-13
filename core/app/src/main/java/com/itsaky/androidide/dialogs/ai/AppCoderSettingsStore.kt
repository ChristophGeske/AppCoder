package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.content.SharedPreferences
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.DEFAULT_GEMINI_MODEL
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.PROVIDER_GOOGLE
import org.json.JSONArray
import org.json.JSONObject

enum class ExecutionMode {
    BROWSER_SUBSCRIPTION,
    API
}

enum class BrowserProvider(
    val displayName: String,
    val shortName: String,
    val url: String,
    val tipTitle: String,
    val tipBody: String,
    val supportsStructuredOutputSchema: Boolean = false,
    val knownAppPackages: List<String> = emptyList(),
    val isCopyOnly: Boolean = false
) {
    GEMINI_APP(
        displayName = "Gemini App",
        shortName = "Gemini",
        url = "https://gemini.google.com/app",
        tipTitle = "Gemini Tip",
        tipBody = "Prompt copies automatically. Paste in Gemini, pick Thinking High (e.g., Argon), and copy the ===APPCODER_START=== block back.",
        knownAppPackages = listOf("com.google.android.apps.bard")
    ),
    AI_STUDIO(
        displayName = "Google AI Studio",
        shortName = "AI Studio",
        url = "https://aistudio.google.com/",
        tipTitle = "AI Studio Tip",
        tipBody = "Paste directly for === markers, or enable Structured Outputs and paste the JSON Schema below.",
        supportsStructuredOutputSchema = true
    ),
    OPENAI(
        displayName = "ChatGPT (OpenAI)",
        shortName = "ChatGPT",
        url = "https://chatgpt.com/",
        tipTitle = "ChatGPT Tip",
        tipBody = "Prompt copies automatically. Paste in ChatGPT and copy the ===APPCODER_START=== ... ===APPCODER_END=== block back.",
        knownAppPackages = listOf("com.openai.chatgpt")
    ),
    ANTHROPIC(
        displayName = "Claude (Anthropic)",
        shortName = "Claude",
        url = "https://claude.ai/",
        tipTitle = "Claude Tip",
        tipBody = "Prompt copies automatically. Paste in Claude and copy the raw ===APPCODER_START=== ... ===APPCODER_END=== text back.",
        knownAppPackages = listOf("com.anthropic.claude")
    ),
    GENERAL(
        displayName = "General (Any Chat — Copy Only)",
        shortName = "Any Chat",
        url = "",
        tipTitle = "General Mode (Copy Only)",
        tipBody = "Copies the complete formatted prompt to your clipboard without opening any app. Paste into any AI chat you want, then paste the ===APPCODER_START=== reply back.",
        isCopyOnly = true
    )
}

data class VersionTextState(
    val description: String = "",
    val pastedResponse: String = "",
    val errorText: String = ""
)

data class PersistedBatchState(
    val completedBatches: Int,
    val nextBatchNumber: Int,
    val appliedFilesSoFar: List<String>,
    val remainingFiles: List<String>,
    val batchOutputs: List<String> = emptyList()
)

enum class BatchSizePreset(
    val shortLabel: String,
    val dropdownLabel: String,
    val description: String,
    val maxFiles: Int,
    val maxLines: Int,
    val tokenHint: String,
    val isOneShot: Boolean = false
) {
    ONE_SHOT(
        shortLabel = "One-Shot",
        dropdownLabel = "One-Shot / Whole App (Default — All files at once)",
        description = "Default & simplest workflow: requests the entire app in a single reply. Only lower this if your model times out or cuts off mid-file.",
        maxFiles = 999,
        maxLines = 9999,
        tokenHint = "No soft limit",
        isOneShot = true
    ),
    LARGE(
        shortLabel = "Large",
        dropdownLabel = "Large (~10 files, ~900 lines)",
        description = "Splits very large apps into fewer batches.",
        maxFiles = 10,
        maxLines = 900,
        tokenHint = "~9,000–12,000 tokens"
    ),
    MEDIUM(
        shortLabel = "Medium",
        dropdownLabel = "Medium (~6 files, ~500 lines)",
        description = "Balanced batch size when One-Shot hits output limits or timeouts.",
        maxFiles = 6,
        maxLines = 500,
        tokenHint = "~5,000–7,000 tokens"
    ),
    SMALL(
        shortLabel = "Small",
        dropdownLabel = "Small / Safe (~3 files, ~250 lines)",
        description = "Lowest timeout risk, more requests. Best when a model frequently times out or truncates code.",
        maxFiles = 3,
        maxLines = 250,
        tokenHint = "~2,500–3,500 tokens"
    )
}

class AppCoderSettingsStore internal constructor(
    private val prefs: SharedPreferences
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    companion object {
        const val PREFS_NAME = "GeminiPrefs_AppCoder_VM"

        const val VERSION_DRAFT = "_draft"
        const val VERSION_TEMP_FAILED = "_temp_failed"

        private const val PREFIX_HINT_DISMISSED = "ac_hint_dismissed_"

        private const val KEY_BATCH_SIZE_PRESET = "appcoder_batch_size_preset"

        private const val KEY_ONBOARDING_DONE = "appcoder_onboarding_done"
        private const val KEY_EXECUTION_MODE = "appcoder_execution_mode"
        private const val KEY_BROWSER_PROVIDER = "appcoder_browser_provider"
        private const val KEY_LAST_APP_NAME = "appcoder_last_app_name"

        private const val PREFIX_DESC = "ac_vdesc_"
        private const val PREFIX_PASTE = "ac_vpaste_"
        private const val PREFIX_ERROR = "ac_verr_"

        private const val PREFIX_IS_TEST_FAILURE = "ac_is_test_fail_"
        private const val PREFIX_PREV_PASTE = "ac_prev_paste_"
        private const val PREFIX_AWAITING_FIX = "ac_awaiting_fix_"
        private const val PREFIX_AWAITING_PASTE = "ac_awaiting_paste_"
        private const val KEY_PENDING_EXT_RETURN_APP = "ac_pending_ext_return_app"
        private const val KEY_PENDING_EXT_RETURN_TIME = "ac_pending_ext_return_time"

        private const val KEY_PENDING_EXT_RETURN_VER = "ac_pending_ext_return_ver"
        private const val KEY_PENDING_EXT_RETURN_DRAFT_BASE = "ac_pending_ext_return_draft_base"
        private const val PREFIX_BATCH = "ac_vbatch_"
        private const val PREFIX_HAS_TEMP_FAILED = "ac_has_temp_failed_"
        private const val PREFIX_LAST_VERSION = "ac_last_ver_"
        private const val PREFIX_DRAFT_BASE = "ac_draft_base_"

        private const val KEY_LEGACY_GOOGLE_API_KEY = "gemini_api_key_vm"
        private const val KEY_SELECTED_PROVIDER = "selected_provider_vm"
        private const val KEY_SELECTED_MODEL = "gemini_selected_model_vm"
        private const val KEY_DEV_BUILD_ENABLED = "dev_build_enabled"

        private const val KEY_USE_CUSTOM_MODEL = "appcoder_use_custom_model"
        private const val KEY_CUSTOM_MODEL_PREFIX = "appcoder_custom_model_"
        private const val KEY_PROVIDER_MODEL_PREFIX = "appcoder_provider_model_"
        private const val KEY_LIVE_MODELS_CACHE_PREFIX = "appcoder_live_models_"
        private const val KEY_FREE_PROVIDERS_ONLY = "appcoder_free_providers_only"
        private const val KEY_FREE_MODELS_ONLY = "appcoder_free_models_only"
        private const val KEY_AUTO_DOWNGRADE = "appcoder_auto_downgrade"
        private const val KEY_AUTO_FIX = "appcoder_auto_fix"
        private const val KEY_AUTO_TEST_GENERATED_APPS = "appcoder_auto_test_generated_apps"
        private const val KEY_GRADLE_CACHE_WARMED_UP = "appcoder_gradle_cache_warmed_up"
        private const val KEY_GRADLE_CACHE_WARMUP_DISMISSED = "appcoder_gradle_cache_warmup_dismissed"
        private const val KEY_GRADLE_CACHE_WARMUP_CANCELLED_BY_USER = "appcoder_gradle_cache_warmup_cancelled_by_user"
        private const val KEY_PROJECT_SORT_ORDER = "appcoder_project_sort_order"
        private const val KEY_HIDE_IMPORT_GUIDE_DIALOG = "appcoder_hide_import_guide_dialog"

        private const val KEY_PERMISSIONS_FLOW_DONE = "appcoder_permissions_flow_done"
        private const val PREFIX_PERM_PROMPTED = "ac_perm_prompted_"
        private const val KEY_AUTO_WARMUP_TRIGGERED_ONCE = "appcoder_auto_warmup_triggered_once"
        private const val KEY_LAST_SEEN_APP_VERSION = "appcoder_last_seen_app_version"
        private const val KEY_PENDING_WHATS_NEW_VERSION = "appcoder_pending_whats_new_ver"
        private const val KEY_PENDING_WHATS_NEW_NOTES = "appcoder_pending_whats_new_notes"
        private const val KEY_LAST_INSTALLED_RELEASE_NOTES = "appcoder_last_installed_release_notes"
        private const val KEY_SKIPPED_UPDATE_TAG = "appcoder_skipped_update_tag"
        private const val KEY_LAST_PROMPTED_UPDATE_TAG = "appcoder_last_prompted_update_tag"
        private const val KEY_LAST_UPDATE_CHECK_TIME = "appcoder_last_update_check_time"
        private const val KEY_CACHED_LATEST_TAG = "appcoder_cached_latest_tag"
        private const val KEY_CACHED_LATEST_TITLE = "appcoder_cached_latest_title"
        private const val KEY_CACHED_LATEST_NOTES = "appcoder_cached_latest_notes"
        private const val KEY_CACHED_LATEST_URL = "appcoder_cached_latest_url"
        private const val KEY_CACHED_LATEST_ASSETS = "appcoder_cached_latest_assets"
    }

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    var executionMode: ExecutionMode
        get() = runCatching {
            ExecutionMode.valueOf(
                prefs.getString(KEY_EXECUTION_MODE, ExecutionMode.BROWSER_SUBSCRIPTION.name)!!
            )
        }.getOrDefault(ExecutionMode.BROWSER_SUBSCRIPTION)
        set(value) = prefs.edit().putString(KEY_EXECUTION_MODE, value.name).apply()

    var browserProvider: BrowserProvider
        get() = runCatching {
            BrowserProvider.valueOf(
                prefs.getString(KEY_BROWSER_PROVIDER, BrowserProvider.GEMINI_APP.name)!!
            )
        }.getOrDefault(BrowserProvider.GEMINI_APP)
        set(value) = prefs.edit().putString(KEY_BROWSER_PROVIDER, value.name).apply()

    var lastAppName: String
        get() = prefs.getString(KEY_LAST_APP_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_APP_NAME, value).apply()

    fun isHintDismissed(hintId: String): Boolean =
        prefs.getBoolean("$PREFIX_HINT_DISMISSED$hintId", false)

    fun setHintDismissed(hintId: String, dismissed: Boolean) {
        prefs.edit().putBoolean("$PREFIX_HINT_DISMISSED$hintId", dismissed).apply()
    }

    fun dismissedHintCount(): Int =
        prefs.all.keys.count { key ->
            key.startsWith(PREFIX_HINT_DISMISSED) && prefs.getBoolean(key, false)
        }

    fun resetAllHints(): Int {
        val dismissedKeys = prefs.all.keys.filter { key ->
            key.startsWith(PREFIX_HINT_DISMISSED) && prefs.getBoolean(key, false)
        }
        val editor = prefs.edit()
        dismissedKeys.forEach { editor.remove(it) }
        editor.apply()
        return dismissedKeys.size
    }

    fun renameAppState(oldAppName: String, newAppName: String) {
        if (oldAppName.isBlank() || newAppName.isBlank()) return
        val oldSlug = appSlug(oldAppName)
        val newSlug = appSlug(newAppName)
        if (oldSlug == newSlug) return

        val editor = prefs.edit()
        for ((key, value) in prefs.all) {
            val newKey = when {
                key.startsWith("${PREFIX_DESC}${oldSlug}__") -> key.replaceFirst("${PREFIX_DESC}${oldSlug}__", "${PREFIX_DESC}${newSlug}__")
                key.startsWith("${PREFIX_PASTE}${oldSlug}__") -> key.replaceFirst("${PREFIX_PASTE}${oldSlug}__", "${PREFIX_PASTE}${newSlug}__")
                key.startsWith("${PREFIX_ERROR}${oldSlug}__") -> key.replaceFirst("${PREFIX_ERROR}${oldSlug}__", "${PREFIX_ERROR}${newSlug}__")
                key.startsWith("${PREFIX_IS_TEST_FAILURE}${oldSlug}__") -> key.replaceFirst("${PREFIX_IS_TEST_FAILURE}${oldSlug}__", "${PREFIX_IS_TEST_FAILURE}${newSlug}__")
                key.startsWith("${PREFIX_PREV_PASTE}${oldSlug}__") -> key.replaceFirst("${PREFIX_PREV_PASTE}${oldSlug}__", "${PREFIX_PREV_PASTE}${newSlug}__")
                key.startsWith("${PREFIX_AWAITING_FIX}${oldSlug}__") -> key.replaceFirst("${PREFIX_AWAITING_FIX}${oldSlug}__", "${PREFIX_AWAITING_FIX}${newSlug}__")
                key.startsWith("${PREFIX_AWAITING_PASTE}${oldSlug}__") -> key.replaceFirst("${PREFIX_AWAITING_PASTE}${oldSlug}__", "${PREFIX_AWAITING_PASTE}${newSlug}__")
                key.startsWith("${PREFIX_BATCH}${oldSlug}__") -> key.replaceFirst("${PREFIX_BATCH}${oldSlug}__", "${PREFIX_BATCH}${newSlug}__")
                key == "${PREFIX_HAS_TEMP_FAILED}$oldSlug" -> "${PREFIX_HAS_TEMP_FAILED}$newSlug"
                key == "${PREFIX_LAST_VERSION}$oldSlug" -> "${PREFIX_LAST_VERSION}$newSlug"
                key == "${PREFIX_DRAFT_BASE}$oldSlug" -> "${PREFIX_DRAFT_BASE}$newSlug"
                else -> null
            }
            if (newKey != null) {
                when (value) {
                    is String -> editor.putString(newKey, value)
                    is Boolean -> editor.putBoolean(newKey, value)
                }
                editor.remove(key)
            }
        }
        editor.putString(KEY_LAST_APP_NAME, newAppName).apply()
    }

    // =========================================================================
    // Per-(App, Version) Persistent Inputs & Persistent Multi-Batch State
    // =========================================================================

    private fun appSlug(appName: String): String =
        appName.trim().lowercase().replace(Regex("[^a-z0-9]"), "_").ifBlank { "_default" }

    private fun slotKey(appName: String, versionKey: String): String {
        val ver = versionKey.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").ifBlank { VERSION_DRAFT }
        return "${appSlug(appName)}__$ver"
    }

    fun getVersionState(appName: String, versionKey: String): VersionTextState {
        val k = slotKey(appName, versionKey)
        return VersionTextState(
            description = prefs.getString("$PREFIX_DESC$k", "") ?: "",
            pastedResponse = prefs.getString("$PREFIX_PASTE$k", "") ?: "",
            errorText = prefs.getString("$PREFIX_ERROR$k", "") ?: ""
        )
    }

    fun setVersionDescription(appName: String, versionKey: String, text: String) {
        val k = slotKey(appName, versionKey)
        prefs.edit().putString("$PREFIX_DESC$k", text).apply()
    }

    fun setVersionPastedResponse(appName: String, versionKey: String, text: String) {
        val k = slotKey(appName, versionKey)
        prefs.edit().putString("$PREFIX_PASTE$k", text).apply()
    }

    fun setVersionError(appName: String, versionKey: String, text: String) {
        val k = slotKey(appName, versionKey)
        prefs.edit().putString("$PREFIX_ERROR$k", text).apply()
    }

    fun isVersionErrorFromTests(appName: String, versionKey: String): Boolean {
        if (appName.isBlank()) return false
        return prefs.getBoolean("$PREFIX_IS_TEST_FAILURE${slotKey(appName, versionKey)}", false)
    }

    fun saveVersionError(
        appName: String,
        versionKey: String,
        errorText: String,
        isTestFailure: Boolean
    ) {
        if (appName.isBlank()) return
        val k = slotKey(appName, versionKey)
        prefs.edit()
            .putString("$PREFIX_ERROR$k", errorText)
            .putBoolean("$PREFIX_IS_TEST_FAILURE$k", isTestFailure && errorText.isNotBlank())
            .apply()
    }

    fun clearVersionError(appName: String, versionKey: String) {
        if (appName.isBlank()) return
        val k = slotKey(appName, versionKey)
        prefs.edit()
            .putString("$PREFIX_ERROR$k", "")
            .remove("$PREFIX_IS_TEST_FAILURE$k")
            .apply()
    }

    fun getPreviousPastedResponse(appName: String, versionKey: String): String =
        prefs.getString("$PREFIX_PREV_PASTE${slotKey(appName, versionKey)}", "") ?: ""

    fun setPreviousPastedResponse(appName: String, versionKey: String, text: String) {
        prefs.edit().putString("$PREFIX_PREV_PASTE${slotKey(appName, versionKey)}", text).apply()
    }

    fun isAwaitingErrorFix(appName: String, versionKey: String): Boolean =
        prefs.getBoolean("$PREFIX_AWAITING_FIX${slotKey(appName, versionKey)}", false)

    fun setAwaitingErrorFix(appName: String, versionKey: String, awaiting: Boolean) {
        prefs.edit().putBoolean("$PREFIX_AWAITING_FIX${slotKey(appName, versionKey)}", awaiting).apply()
    }

    /**
     * Archives the current pasted code (if any), clears the active paste box so the user
     * lands in a fresh input field, and flags that AppCoder is expecting a new error fix.
     */
    fun prepareForErrorFixPaste(appName: String, versionKey: String) {
        val currentPaste = getVersionState(appName, versionKey).pastedResponse
        if (currentPaste.isNotBlank()) {
            setPreviousPastedResponse(appName, versionKey, currentPaste)
        }
        setVersionPastedResponse(appName, versionKey, "")
        setAwaitingErrorFix(appName, versionKey, true)
        markExternalChatHandoff(appName, versionKey)
    }

    fun isAwaitingCodePaste(appName: String, versionKey: String): Boolean =
        prefs.getBoolean("$PREFIX_AWAITING_PASTE${slotKey(appName, versionKey)}", false)

    fun setAwaitingCodePaste(appName: String, versionKey: String, awaiting: Boolean) {
        prefs.edit().putBoolean("$PREFIX_AWAITING_PASTE${slotKey(appName, versionKey)}", awaiting).apply()
    }

    fun markExternalChatHandoff(
        appName: String,
        versionKey: String,
        draftBaseVersionKey: String? = null
    ) {
        val k = slotKey(appName, versionKey)
        val editor = prefs.edit()
            .putBoolean("$PREFIX_AWAITING_PASTE$k", true)
            .putString(KEY_PENDING_EXT_RETURN_APP, appName.trim())
            .putString(KEY_PENDING_EXT_RETURN_VER, versionKey.trim().ifBlank { VERSION_DRAFT })
            .putLong(KEY_PENDING_EXT_RETURN_TIME, System.currentTimeMillis())

        val resolvedBase = draftBaseVersionKey?.trim()?.takeIf { it.isNotBlank() }
            ?: if (versionKey == VERSION_DRAFT) getDraftBaseVersion(appName) else null

        if (resolvedBase != null) {
            editor.putString(KEY_PENDING_EXT_RETURN_DRAFT_BASE, resolvedBase)
        } else {
            editor.remove(KEY_PENDING_EXT_RETURN_DRAFT_BASE)
        }
        editor.apply()
    }

    fun clearExternalChatHandoff(appName: String, versionKey: String) {
        val k = slotKey(appName, versionKey)
        prefs.edit()
            .remove("$PREFIX_AWAITING_PASTE$k")
            .remove(KEY_PENDING_EXT_RETURN_APP)
            .remove(KEY_PENDING_EXT_RETURN_VER)
            .remove(KEY_PENDING_EXT_RETURN_DRAFT_BASE)
            .remove(KEY_PENDING_EXT_RETURN_TIME)
            .apply()
    }

    fun getPendingExternalChatHandoff(
        maxAgeMs: Long = com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffConfig.DEFAULT_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis()
    ): com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffState? {
        val app = prefs.getString(KEY_PENDING_EXT_RETURN_APP, null)?.trim()
        val ts = prefs.getLong(KEY_PENDING_EXT_RETURN_TIME, 0L)
        if (app.isNullOrBlank()) return null

        if (com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffPolicy.isExpired(ts, nowMs, maxAgeMs)) {
            prefs.edit()
                .remove(KEY_PENDING_EXT_RETURN_APP)
                .remove(KEY_PENDING_EXT_RETURN_VER)
                .remove(KEY_PENDING_EXT_RETURN_DRAFT_BASE)
                .remove(KEY_PENDING_EXT_RETURN_TIME)
                .apply()
            return null
        }

        val ver = prefs.getString(KEY_PENDING_EXT_RETURN_VER, VERSION_DRAFT)
            ?.trim()
            ?.ifBlank { VERSION_DRAFT }
            ?: VERSION_DRAFT
        val draftBase = prefs.getString(KEY_PENDING_EXT_RETURN_DRAFT_BASE, null)?.trim()?.ifBlank { null }

        return com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffState(
            appName = app,
            versionKey = ver,
            draftBaseVersionKey = draftBase,
            timestampMs = ts
        )
    }

    fun hasPendingExternalChatReturn(
        maxAgeMs: Long = com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffConfig.DEFAULT_MAX_AGE_MS
    ): Boolean = getPendingExternalChatHandoff(maxAgeMs) != null

    fun consumePendingExternalChatReturnApp(
        maxAgeMs: Long = com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffConfig.DEFAULT_MAX_AGE_MS
    ): String? {
        val handoff = getPendingExternalChatHandoff(maxAgeMs)
        prefs.edit()
            .remove(KEY_PENDING_EXT_RETURN_APP)
            .remove(KEY_PENDING_EXT_RETURN_VER)
            .remove(KEY_PENDING_EXT_RETURN_DRAFT_BASE)
            .remove(KEY_PENDING_EXT_RETURN_TIME)
            .apply()
        return handoff?.appName
    }

    fun getBatchState(appName: String, versionKey: String): PersistedBatchState? {
        val raw = prefs.getString("$PREFIX_BATCH${slotKey(appName, versionKey)}", null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val applied = mutableListOf<String>()
            val appliedArr = json.optJSONArray("applied")
            if (appliedArr != null) {
                for (i in 0 until appliedArr.length()) {
                    val item = appliedArr.optString(i, "")
                    if (item.isNotBlank()) applied.add(item)
                }
            }
            val remaining = mutableListOf<String>()
            val remArr = json.optJSONArray("remaining")
            if (remArr != null) {
                for (i in 0 until remArr.length()) {
                    val item = remArr.optString(i, "")
                    if (item.isNotBlank()) remaining.add(item)
                }
            }
            val outputs = mutableListOf<String>()
            val outArr = json.optJSONArray("outputs")
            if (outArr != null) {
                for (i in 0 until outArr.length()) {
                    outputs.add(outArr.optString(i, ""))
                }
            }
            val completed = json.optInt("completed", 0).coerceAtLeast(0)
            val nextBatch = json.optInt("nextBatch", completed + 1).coerceAtLeast(1)
            PersistedBatchState(
                completedBatches = completed,
                nextBatchNumber = nextBatch,
                appliedFilesSoFar = applied,
                remainingFiles = remaining,
                batchOutputs = outputs
            )
        }.getOrNull()
    }

    fun saveBatchState(appName: String, versionKey: String, state: PersistedBatchState?) {
        val key = "$PREFIX_BATCH${slotKey(appName, versionKey)}"
        val editor = prefs.edit()
        if (state == null) {
            editor.remove(key)
        } else {
            val cappedOutputs = state.batchOutputs.map { it.take(40_000) }
            val json = JSONObject().apply {
                put("completed", state.completedBatches)
                put("nextBatch", state.nextBatchNumber)
                put("applied", JSONArray(state.appliedFilesSoFar))
                put("remaining", JSONArray(state.remainingFiles))
                put("outputs", JSONArray(cappedOutputs))
            }
            editor.putString(key, json.toString())
        }
        editor.apply()
    }

    fun clearVersionState(appName: String, versionKey: String) {
        val k = slotKey(appName, versionKey)
        prefs.edit()
            .remove("$PREFIX_DESC$k")
            .remove("$PREFIX_PASTE$k")
            .remove("$PREFIX_ERROR$k")
            .remove("$PREFIX_IS_TEST_FAILURE$k")
            .remove("$PREFIX_PREV_PASTE$k")
            .remove("$PREFIX_AWAITING_FIX$k")
            .remove("$PREFIX_AWAITING_PASTE$k")
            .remove("$PREFIX_BATCH$k")
            .apply()
    }

    fun hasDraftContent(appName: String): Boolean {
        if (appName.isBlank()) return false
        val state = getVersionState(appName, VERSION_DRAFT)
        return state.description.isNotBlank() ||
                state.pastedResponse.isNotBlank() ||
                state.errorText.isNotBlank() ||
                isAwaitingCodePaste(appName, VERSION_DRAFT) ||
                getBatchState(appName, VERSION_DRAFT) != null
    }

    fun hasTempFailedVersion(appName: String): Boolean {
        if (appName.isBlank()) return false
        return prefs.getBoolean("$PREFIX_HAS_TEMP_FAILED${appSlug(appName)}", false)
    }

    fun getLastSelectedVersion(appName: String): String? {
        if (appName.isBlank()) return null
        return prefs.getString("$PREFIX_LAST_VERSION${appSlug(appName)}", null)
    }

    fun setLastSelectedVersion(appName: String, versionKey: String) {
        if (appName.isBlank()) return
        prefs.edit().putString("$PREFIX_LAST_VERSION${appSlug(appName)}", versionKey).apply()
    }

    fun getDraftBaseVersion(appName: String): String? {
        if (appName.isBlank()) return null
        return prefs.getString("$PREFIX_DRAFT_BASE${appSlug(appName)}", null)
    }

    fun setDraftBaseVersion(appName: String, baseVersionKey: String?) {
        if (appName.isBlank()) return
        val editor = prefs.edit()
        if (baseVersionKey.isNullOrBlank()) {
            editor.remove("$PREFIX_DRAFT_BASE${appSlug(appName)}")
        } else {
            editor.putString("$PREFIX_DRAFT_BASE${appSlug(appName)}", baseVersionKey)
        }
        editor.apply()
    }

    fun markTempFailedVersion(appName: String, errorText: String, isTestFailure: Boolean = false) {
        if (appName.isBlank()) return
        val slug = appSlug(appName)
        val draft = getVersionState(appName, VERSION_DRAFT)
        val existingFailed = getVersionState(appName, VERSION_TEMP_FAILED)
        val carriedBatch = getBatchState(appName, VERSION_DRAFT) ?: getBatchState(appName, VERSION_TEMP_FAILED)

        val finalDesc = draft.description.ifBlank { existingFailed.description }
        val finalPaste = draft.pastedResponse.ifBlank { existingFailed.pastedResponse }

        val failedKey = slotKey(appName, VERSION_TEMP_FAILED)
        val draftKey = slotKey(appName, VERSION_DRAFT)
        prefs.edit()
            .putString("$PREFIX_DESC$failedKey", finalDesc)
            .putString("$PREFIX_PASTE$failedKey", finalPaste)
            .putString("$PREFIX_ERROR$failedKey", errorText)
            .putBoolean("$PREFIX_IS_TEST_FAILURE$failedKey", isTestFailure)
            .putBoolean("$PREFIX_HAS_TEMP_FAILED$slug", true)
            .putString("$PREFIX_LAST_VERSION$slug", VERSION_TEMP_FAILED)
            .remove("$PREFIX_DESC$draftKey")
            .remove("$PREFIX_PASTE$draftKey")
            .remove("$PREFIX_ERROR$draftKey")
            .remove("$PREFIX_IS_TEST_FAILURE$draftKey")
            .remove("$PREFIX_PREV_PASTE$draftKey")
            .remove("$PREFIX_AWAITING_FIX$draftKey")
            .remove("$PREFIX_BATCH$draftKey")
            .apply()

        saveBatchState(appName, VERSION_TEMP_FAILED, carriedBatch)
    }

    fun clearTempFailedVersion(appName: String) {
        if (appName.isBlank()) return
        val slug = appSlug(appName)
        clearVersionState(appName, VERSION_TEMP_FAILED)
        prefs.edit()
            .putBoolean("$PREFIX_HAS_TEMP_FAILED$slug", false)
            .apply()
    }

    fun promoteDraftToVerifiedVersion(appName: String, verifiedVersionKey: String) {
        if (appName.isBlank() || verifiedVersionKey.isBlank()) return
        val slug = appSlug(appName)
        val draft = getVersionState(appName, VERSION_DRAFT)
        val failed = getVersionState(appName, VERSION_TEMP_FAILED)

        val finalDesc = draft.description.ifBlank { failed.description }
        val finalPaste = draft.pastedResponse.ifBlank { failed.pastedResponse }

        val targetKey = slotKey(appName, verifiedVersionKey)
        val draftKey = slotKey(appName, VERSION_DRAFT)
        val failedKey = slotKey(appName, VERSION_TEMP_FAILED)

        prefs.edit()
            .putString("$PREFIX_DESC$targetKey", finalDesc)
            .putString("$PREFIX_PASTE$targetKey", finalPaste)
            .putString("$PREFIX_ERROR$targetKey", "")
            .remove("$PREFIX_PREV_PASTE$targetKey")
            .remove("$PREFIX_AWAITING_FIX$targetKey")
            .remove("$PREFIX_BATCH$targetKey")
            .putBoolean("$PREFIX_HAS_TEMP_FAILED$slug", false)
            .putString("$PREFIX_LAST_VERSION$slug", verifiedVersionKey)
            .remove("$PREFIX_DRAFT_BASE$slug")
            .remove("$PREFIX_DESC$draftKey")
            .remove("$PREFIX_PASTE$draftKey")
            .remove("$PREFIX_ERROR$draftKey")
            .remove("$PREFIX_PREV_PASTE$draftKey")
            .remove("$PREFIX_AWAITING_FIX$draftKey")
            .remove("$PREFIX_BATCH$draftKey")
            .remove("$PREFIX_DESC$failedKey")
            .remove("$PREFIX_PASTE$failedKey")
            .remove("$PREFIX_ERROR$failedKey")
            .remove("$PREFIX_PREV_PASTE$failedKey")
            .remove("$PREFIX_AWAITING_FIX$failedKey")
            .remove("$PREFIX_AWAITING_PASTE$targetKey")
            .remove("$PREFIX_AWAITING_PASTE$draftKey")
            .remove("$PREFIX_AWAITING_PASTE$failedKey")
            .remove(KEY_PENDING_EXT_RETURN_APP)
            .remove(KEY_PENDING_EXT_RETURN_VER)
            .remove(KEY_PENDING_EXT_RETURN_DRAFT_BASE)
            .remove(KEY_PENDING_EXT_RETURN_TIME)
            .remove("$PREFIX_BATCH$failedKey")
            .remove("$PREFIX_IS_TEST_FAILURE$targetKey")
            .remove("$PREFIX_IS_TEST_FAILURE$draftKey")
            .remove("$PREFIX_IS_TEST_FAILURE$failedKey")
            .apply()
    }

    var lastErrorText: String
        get() {
            val app = lastAppName
            val ver = getLastSelectedVersion(app) ?: VERSION_DRAFT
            return getVersionState(app, ver).errorText
        }
        set(value) {
            val app = lastAppName
            val ver = getLastSelectedVersion(app) ?: VERSION_DRAFT
            setVersionError(app, ver, value)
        }

    // =========================================================================
    // API & Advanced Settings
    // =========================================================================

    var selectedApiProvider: String
        get() = prefs.getString(KEY_SELECTED_PROVIDER, PROVIDER_GOOGLE) ?: PROVIDER_GOOGLE
        set(value) = prefs.edit().putString(KEY_SELECTED_PROVIDER, value).apply()

    var selectedApiModel: String
        get() = prefs.getString(KEY_SELECTED_MODEL, DEFAULT_GEMINI_MODEL) ?: DEFAULT_GEMINI_MODEL
        set(value) = prefs.edit().putString(KEY_SELECTED_MODEL, value).apply()

    var useCustomModel: Boolean
        get() = prefs.getBoolean(KEY_USE_CUSTOM_MODEL, false)
        set(value) = prefs.edit().putBoolean(KEY_USE_CUSTOM_MODEL, value).apply()

    var freeProvidersOnly: Boolean
        get() = prefs.getBoolean(KEY_FREE_PROVIDERS_ONLY, true)
        set(value) = prefs.edit().putBoolean(KEY_FREE_PROVIDERS_ONLY, value).apply()

    var freeModelsOnly: Boolean
        get() = prefs.getBoolean(KEY_FREE_MODELS_ONLY, true)
        set(value) = prefs.edit().putBoolean(KEY_FREE_MODELS_ONLY, value).apply()

    var autoDowngradeEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DOWNGRADE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_DOWNGRADE, value).apply()

    var autoFixEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FIX, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_FIX, value).apply()

    var autoTestGeneratedApps: Boolean
        get() = prefs.getBoolean(
            KEY_AUTO_TEST_GENERATED_APPS,
            com.itsaky.androidide.appcoder.testing.AutoTestConfig.DEFAULT_AUTO_TEST_ENABLED
        )
        set(value) = prefs.edit().putBoolean(KEY_AUTO_TEST_GENERATED_APPS, value).apply()

    var batchSizePreset: BatchSizePreset
        get() = runCatching {
            BatchSizePreset.valueOf(
                prefs.getString(KEY_BATCH_SIZE_PRESET, BatchSizePreset.ONE_SHOT.name)!!
            )
        }.getOrDefault(BatchSizePreset.ONE_SHOT)
        set(value) = prefs.edit().putString(KEY_BATCH_SIZE_PRESET, value.name).apply()

    var devBuildEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEV_BUILD_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_DEV_BUILD_ENABLED, value).apply()

    var gradleCacheWarmedUp: Boolean
        get() = prefs.getBoolean(KEY_GRADLE_CACHE_WARMED_UP, false)
        set(value) = prefs.edit().putBoolean(KEY_GRADLE_CACHE_WARMED_UP, value).apply()

    var gradleCacheWarmupDismissed: Boolean
        get() = prefs.getBoolean(KEY_GRADLE_CACHE_WARMUP_DISMISSED, false)
        set(value) = prefs.edit().putBoolean(KEY_GRADLE_CACHE_WARMUP_DISMISSED, value).apply()

    var gradleCacheWarmupCancelledByUser: Boolean
        get() = prefs.getBoolean(KEY_GRADLE_CACHE_WARMUP_CANCELLED_BY_USER, false)
        set(value) = prefs.edit().putBoolean(KEY_GRADLE_CACHE_WARMUP_CANCELLED_BY_USER, value).apply()
    var projectSortOrder: ProjectSortOrder
        get() = runCatching {
            ProjectSortOrder.valueOf(
                prefs.getString(KEY_PROJECT_SORT_ORDER, ProjectSortOrder.LAST_MODIFIED.name)!!
            )
        }.getOrDefault(ProjectSortOrder.LAST_MODIFIED)
        set(value) = prefs.edit().putString(KEY_PROJECT_SORT_ORDER, value.name).apply()

    var hideImportGuideDialog: Boolean
        get() = prefs.getBoolean(KEY_HIDE_IMPORT_GUIDE_DIALOG, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_IMPORT_GUIDE_DIALOG, value).apply()

    var permissionsFlowCompleted: Boolean
        get() = prefs.getBoolean(KEY_PERMISSIONS_FLOW_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_PERMISSIONS_FLOW_DONE, value).apply()

    var autoWarmupTriggeredOnce: Boolean
        get() = prefs.getBoolean(KEY_AUTO_WARMUP_TRIGGERED_ONCE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_WARMUP_TRIGGERED_ONCE, value).apply()

    fun isPermissionPrompted(stepId: String): Boolean =
        prefs.getBoolean("$PREFIX_PERM_PROMPTED$stepId", false)

    fun markPermissionPrompted(stepId: String) {
        prefs.edit().putBoolean("$PREFIX_PERM_PROMPTED$stepId", true).apply()
    }

    var lastSeenAppVersion: String
        get() = prefs.getString(KEY_LAST_SEEN_APP_VERSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_SEEN_APP_VERSION, value).apply()

    var pendingWhatsNewVersion: String
        get() = prefs.getString(KEY_PENDING_WHATS_NEW_VERSION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PENDING_WHATS_NEW_VERSION, value).apply()

    var pendingWhatsNewNotes: String
        get() = prefs.getString(KEY_PENDING_WHATS_NEW_NOTES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PENDING_WHATS_NEW_NOTES, value).apply()

    var lastInstalledReleaseNotes: String
        get() = prefs.getString(KEY_LAST_INSTALLED_RELEASE_NOTES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_INSTALLED_RELEASE_NOTES, value).apply()

    var skippedUpdateTag: String
        get() = prefs.getString(KEY_SKIPPED_UPDATE_TAG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SKIPPED_UPDATE_TAG, value).apply()

    var lastPromptedUpdateTag: String
        get() = prefs.getString(KEY_LAST_PROMPTED_UPDATE_TAG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_PROMPTED_UPDATE_TAG, value).apply()

    var lastUpdateCheckTimeMs: Long
        get() = prefs.getLong(KEY_LAST_UPDATE_CHECK_TIME, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_TIME, value).apply()

    var cachedLatestReleaseTag: String
        get() = prefs.getString(KEY_CACHED_LATEST_TAG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CACHED_LATEST_TAG, value).apply()

    var cachedLatestReleaseTitle: String
        get() = prefs.getString(KEY_CACHED_LATEST_TITLE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CACHED_LATEST_TITLE, value).apply()

    var cachedLatestReleaseNotes: String
        get() = prefs.getString(KEY_CACHED_LATEST_NOTES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CACHED_LATEST_NOTES, value).apply()

    var cachedLatestReleaseUrl: String
        get() = prefs.getString(KEY_CACHED_LATEST_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CACHED_LATEST_URL, value).apply()

    var cachedLatestReleaseAssetsJson: String
        get() = prefs.getString(KEY_CACHED_LATEST_ASSETS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CACHED_LATEST_ASSETS, value).apply()
    private fun providerSlug(provider: String): String =
        provider.lowercase().replace(Regex("[^a-z0-9]"), "_")

    fun getApiKeyForProvider(provider: String): String {
        val specific = prefs.getString("api_key_${providerSlug(provider)}", null)
        if (!specific.isNullOrBlank()) return specific
        return if (provider == PROVIDER_GOOGLE) {
            prefs.getString(KEY_LEGACY_GOOGLE_API_KEY, "") ?: ""
        } else ""
    }

    fun setApiKeyForProvider(provider: String, apiKey: String) {
        val trimmed = apiKey.trim()
        prefs.edit()
            .putString("api_key_${providerSlug(provider)}", trimmed)
            .apply {
                if (provider == PROVIDER_GOOGLE) putString(KEY_LEGACY_GOOGLE_API_KEY, trimmed)
            }
            .apply()
    }

    fun getCustomModelForProvider(provider: String): String =
        prefs.getString("$KEY_CUSTOM_MODEL_PREFIX${providerSlug(provider)}", "") ?: ""

    fun setCustomModelForProvider(provider: String, customModelId: String) {
        prefs.edit()
            .putString("$KEY_CUSTOM_MODEL_PREFIX${providerSlug(provider)}", customModelId.trim())
            .apply()
    }

    /**
     * Single source of truth for the exact model that will be sent to the API.
     */
    fun getEffectiveApiModel(provider: String = selectedApiProvider): String {
        if (useCustomModel) {
            val custom = getCustomModelForProvider(provider)
            if (custom.isNotBlank()) return custom
        }
        val perProvider = prefs.getString("$KEY_PROVIDER_MODEL_PREFIX${providerSlug(provider)}", "")
        if (!perProvider.isNullOrBlank()) return perProvider
        return selectedApiModel.ifBlank { DEFAULT_GEMINI_MODEL }
    }

    /**
     * Updates the active model everywhere (per-provider slot, legacy key, and custom toggle)
     * so Settings, the ActionBar, and API calls always agree—including after a downgrade.
     */
    fun setActiveApiModel(provider: String, modelId: String, isCustom: Boolean = false) {
        val clean = modelId.trim().ifBlank { DEFAULT_GEMINI_MODEL }
        val editor = prefs.edit()
            .putString(KEY_SELECTED_PROVIDER, provider)
            .putString(KEY_SELECTED_MODEL, clean)
            .putString("$KEY_PROVIDER_MODEL_PREFIX${providerSlug(provider)}", clean)
            .putBoolean(KEY_USE_CUSTOM_MODEL, isCustom)
        if (isCustom) {
            editor.putString("$KEY_CUSTOM_MODEL_PREFIX${providerSlug(provider)}", clean)
        }
        editor.apply()
    }

    fun getCachedLiveModels(provider: String): List<String> {
        val raw = prefs.getString("$KEY_LIVE_MODELS_CACHE_PREFIX${providerSlug(provider)}", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveCachedLiveModels(provider: String, models: List<String>) {
        if (models.isEmpty()) return
        prefs.edit()
            .putString("$KEY_LIVE_MODELS_CACHE_PREFIX${providerSlug(provider)}", JSONArray(models).toString())
            .apply()
    }

    fun applyOnboardingChoice(
        mode: ExecutionMode,
        preferredBrowser: BrowserProvider? = null,
        preferFreeApiOnly: Boolean = true
    ) {
        executionMode = mode
        if (preferredBrowser != null) browserProvider = preferredBrowser
        if (mode == ExecutionMode.API) {
            freeProvidersOnly = preferFreeApiOnly
            freeModelsOnly = preferFreeApiOnly
        }
        onboardingCompleted = true
    }
}