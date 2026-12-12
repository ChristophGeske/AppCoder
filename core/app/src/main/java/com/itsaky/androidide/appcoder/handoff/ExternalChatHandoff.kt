package com.itsaky.androidide.appcoder.handoff

import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore

object ExternalChatHandoffConfig {
    const val DEFAULT_MAX_AGE_MS: Long = 20L * 60L * 1000L // 20 minutes
    const val BROWSER_SWITCH_UI_COMMIT_DELAY_MS: Long = 80L
}

data class ExternalChatHandoffState(
    val appName: String,
    val versionKey: String,
    val draftBaseVersionKey: String?,
    val timestampMs: Long
) {
    val isModificationDraft: Boolean
        get() = versionKey == AppCoderSettingsStore.VERSION_DRAFT && !draftBaseVersionKey.isNullOrBlank()
}

object ExternalChatHandoffPolicy {

    fun isExpired(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = ExternalChatHandoffConfig.DEFAULT_MAX_AGE_MS
    ): Boolean {
        if (timestampMs <= 0L) return true
        val elapsed = nowMs - timestampMs
        return elapsed < 0L || elapsed > maxAgeMs
    }

    /**
     * Resolves whether a restored handoff should enter modification-draft mode and which base version it builds upon.
     */
    fun resolveModificationDraft(
        state: ExternalChatHandoffState,
        storedDraftBaseVersion: String?
    ): Pair<Boolean, String?> {
        if (state.versionKey != AppCoderSettingsStore.VERSION_DRAFT) {
            return false to null
        }
        val base = state.draftBaseVersionKey?.takeIf { it.isNotBlank() }
            ?: storedDraftBaseVersion?.takeIf { it.isNotBlank() }
        return (base != null) to base
    }
}