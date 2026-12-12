package com.itsaky.androidide.appcoder.testing

import com.itsaky.androidide.dialogs.ai.ExecutionMode

data class AutoTestEvaluationContext(
    val autoTestEnabled: Boolean,
    val executionMode: ExecutionMode,
    val apiAutoFixEnabled: Boolean,
    val currentApiRetryCount: Int,
    val maxApiRetries: Int = AutoTestConfig.MAX_API_AUTO_FIX_RETRIES,
    val report: AutoTestRunReport
)

sealed class AutoTestDecision {
    /** Tests passed (silent — 0 tokens sent to LLM) or Auto-Test is disabled. */
    data object ProceedToInstall : AutoTestDecision()

    /** Browser / AI App mode: always ask user before copying/opening any external chat. */
    data class ShowBrowserFixPrompt(val report: AutoTestRunReport) : AutoTestDecision()

    /** API mode with Auto-Fix OFF: show confirmation popup before spending any extra API tokens. */
    data class AskApiTokenConfirmation(val report: AutoTestRunReport) : AutoTestDecision()

    /** API mode with Auto-Fix ON and within the 3-retry budget: automatically send failures to LLM. */
    data class AutoSendApiFix(
        val report: AutoTestRunReport,
        val nextAttemptNumber: Int,
        val maxAttempts: Int
    ) : AutoTestDecision()

    /** API mode with Auto-Fix ON reached max retry limit: stop auto-looping and hand control back to user. */
    data class ApiRetryLimitReached(
        val report: AutoTestRunReport,
        val maxAttempts: Int
    ) : AutoTestDecision()
}

object AutoTestPolicy {

    fun decide(context: AutoTestEvaluationContext): AutoTestDecision {
        if (!context.autoTestEnabled || context.report.passed) {
            return AutoTestDecision.ProceedToInstall
        }

        if (context.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
            return AutoTestDecision.ShowBrowserFixPrompt(context.report)
        }

        if (!context.apiAutoFixEnabled) {
            return AutoTestDecision.AskApiTokenConfirmation(context.report)
        }

        val safeMax = context.maxApiRetries.coerceAtLeast(1)
        return if (context.currentApiRetryCount < safeMax) {
            AutoTestDecision.AutoSendApiFix(
                report = context.report,
                nextAttemptNumber = context.currentApiRetryCount + 1,
                maxAttempts = safeMax
            )
        } else {
            AutoTestDecision.ApiRetryLimitReached(
                report = context.report,
                maxAttempts = safeMax
            )
        }
    }
}