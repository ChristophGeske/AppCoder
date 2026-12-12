// AutoFixStateManager.kt
package com.itsaky.androidide.dialogs // Assuming this is your package

import android.util.Log

object AutoFixStateManager {
    private const val DEBUG_TAG = "AutoFixDebug"

    var isAutoFixModeGloballyActive: Boolean = false
        private set
    var initialAppDescriptionForGlobalAutoFix: String? = null
        private set
    var autoFixAttemptsRemainingGlobal: Int = 0
        private set

    var activeProjectName: String? = null

    const val MAX_GLOBAL_AUTO_FIX_ATTEMPTS =
        com.itsaky.androidide.appcoder.testing.AutoTestConfig.MAX_API_AUTO_FIX_RETRIES

    fun attemptsUsed(): Int {
        if (!isAutoFixModeGloballyActive) return 0
        return (MAX_GLOBAL_AUTO_FIX_ATTEMPTS - autoFixAttemptsRemainingGlobal).coerceAtLeast(0)
    }

    fun isAutoFixActiveForProject(projectName: String): Boolean {
        return isAutoFixModeGloballyActive &&
                (activeProjectName == null || activeProjectName.equals(projectName.substringBeforeLast("_v"), ignoreCase = true))
    }

    fun enableAutoFixMode(initialDescription: String) {
        if (initialDescription.isBlank()) {
            Log.w(DEBUG_TAG, "AutoFixStateManager: Attempted to enable with blank description. Not enabling.")
            if (isAutoFixModeGloballyActive) disableAutoFixMode()
            return
        }
        Log.i(DEBUG_TAG, "AutoFixStateManager: Enabling auto-fix globally. Attempts set to $MAX_GLOBAL_AUTO_FIX_ATTEMPTS.")
        isAutoFixModeGloballyActive = true
        initialAppDescriptionForGlobalAutoFix = initialDescription
        autoFixAttemptsRemainingGlobal = MAX_GLOBAL_AUTO_FIX_ATTEMPTS
    }

    fun disableAutoFixMode() {
        if (!isAutoFixModeGloballyActive && initialAppDescriptionForGlobalAutoFix == null && autoFixAttemptsRemainingGlobal == 0) {
            return
        }
        Log.i(DEBUG_TAG, "AutoFixStateManager: Disabling auto-fix globally. Resetting attempts and description.")
        isAutoFixModeGloballyActive = false
        initialAppDescriptionForGlobalAutoFix = null
        autoFixAttemptsRemainingGlobal = 0
    }

    fun consumeAttempt(): Boolean {
        if (isAutoFixModeGloballyActive && autoFixAttemptsRemainingGlobal > 0) {
            autoFixAttemptsRemainingGlobal--
            Log.i(DEBUG_TAG, "AutoFixStateManager: Consumed an auto-fix attempt. Remaining: $autoFixAttemptsRemainingGlobal")
            return true
        }
        Log.w(DEBUG_TAG, "AutoFixStateManager: Could NOT consume attempt. Active: $isAutoFixModeGloballyActive, Remaining: $autoFixAttemptsRemainingGlobal")
        return false
    }

    fun canAttemptAutoFix(): Boolean {
        val canAttempt = isAutoFixModeGloballyActive &&
                autoFixAttemptsRemainingGlobal > 0 &&
                !initialAppDescriptionForGlobalAutoFix.isNullOrBlank()
        if (!canAttempt) {
            Log.d(DEBUG_TAG, "AutoFixStateManager: canAttemptAutoFix is FALSE. Active: $isAutoFixModeGloballyActive, Remaining: $autoFixAttemptsRemainingGlobal, DescSet: ${!initialAppDescriptionForGlobalAutoFix.isNullOrBlank()}")
        }
        return canAttempt
    }
}