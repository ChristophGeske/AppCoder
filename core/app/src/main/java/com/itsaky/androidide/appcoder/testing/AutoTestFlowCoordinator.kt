package com.itsaky.androidide.appcoder.testing

import android.app.Activity
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.itsaky.androidide.dialogs.AutoFixStateManager
import com.itsaky.androidide.dialogs.ProjectFileUtils
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.BrowserAiBridge
import com.itsaky.androidide.utils.DialogUtils
import java.io.File

object AutoTestFlowCoordinator {

    private const val UNIT_TEST_SRC_RELATIVE_DIR = "app/src/test"
    private const val BROWSER_HANDOFF_DELAY_MS = 180L

    /** Returns true only when the project actually contains Kotlin/Java unit test files to run. */
    fun hasUnitTestsToRun(projectDir: File?): Boolean {
        if (projectDir == null || !projectDir.isDirectory) return false
        val testRoot = File(projectDir, UNIT_TEST_SRC_RELATIVE_DIR)
        if (!testRoot.isDirectory) return false
        return testRoot.walkTopDown().any { file ->
            file.isFile && (file.extension.equals("kt", ignoreCase = true) || file.extension.equals("java", ignoreCase = true))
        }
    }

    fun isAutoTestTaskList(tasks: List<String?>): Boolean {
        return tasks.any { it?.contains("testDebugUnitTest", ignoreCase = true) == true }
    }

    fun handleTestFailure(
        activity: Activity,
        projectDir: File?,
        capturedLog: String,
        onInstallAnyway: (testFailureReport: String?) -> Unit,
        onOpenAiMenu: (projectName: String, projectsBaseDir: String, errorText: String, focusPaste: Boolean, awaitingFix: Boolean) -> Unit,
        onAutoRetryApiFix: (projectName: String, projectsBaseDir: String, combinedPrompt: String) -> Unit,
        onUpdateAutoFixIndicator: () -> Unit
    ) {
        val appName = projectDir?.name?.substringBeforeLast("_v") ?: "AppCoder"
        val projectsBaseDir = projectDir?.parentFile?.absolutePath
        val settings = AppCoderSettingsStore(activity)

        val report = if (projectDir != null) {
            AutoTestOutputParser.parseProjectTestResults(
                projectDir = projectDir,
                gradleConsoleOutput = capturedLog,
                taskSucceeded = false
            )
        } else {
            AutoTestRunReport(
                totalTests = 0,
                failedTests = emptyList(),
                compileOrRunnerError = capturedLog.ifBlank { "Automated tests failed." }
            )
        }

        val apiAutoFixActive = settings.autoFixEnabled && AutoFixStateManager.isAutoFixModeGloballyActive
        val decision = AutoTestPolicy.decide(
            AutoTestEvaluationContext(
                autoTestEnabled = settings.autoTestGeneratedApps,
                executionMode = settings.executionMode,
                apiAutoFixEnabled = apiAutoFixActive,
                currentApiRetryCount = AutoFixStateManager.attemptsUsed(),
                maxApiRetries = AutoTestConfig.MAX_API_AUTO_FIX_RETRIES,
                report = report
            )
        )

        val llmErrorReport = AutoTestOutputParser.formatFailuresForLlm(report)
            .ifBlank { capturedLog.ifBlank { "Automated unit tests failed." } }

        settings.lastAppName = appName
        settings.markTempFailedVersion(appName, llmErrorReport, isTestFailure = true)

        when (decision) {
            AutoTestDecision.ProceedToInstall -> {
                onInstallAnyway(null)
            }

            is AutoTestDecision.AutoSendApiFix -> {
                if (projectsBaseDir != null && AutoFixStateManager.consumeAttempt()) {
                    Toast.makeText(
                        activity,
                        "Auto-fixing failed test(s) (Attempt ${decision.nextAttemptNumber}/${decision.maxAttempts})...",
                        Toast.LENGTH_SHORT
                    ).show()
                    val combinedPrompt = buildString {
                        appendLine("Original App Description:")
                        appendLine(AutoFixStateManager.initialAppDescriptionForGlobalAutoFix.orEmpty())
                        appendLine()
                        appendLine("---")
                        appendLine("The app compiled, but automated unit tests failed. Fix the bug(s) while keeping the original app goals:")
                        append(llmErrorReport)
                    }
                    onAutoRetryApiFix(appName, projectsBaseDir, combinedPrompt)
                } else {
                    AutoFixStateManager.disableAutoFixMode()
                    onUpdateAutoFixIndicator()
                    showApiTokenConfirmationDialog(
                        activity = activity,
                        title = "Automated Tests Failed",
                        intro = "${report.shortHeadline()}\n\nSend the failing test details to AI to fix? (Uses 1 API request — you stay in full control of token usage.)",
                        llmErrorReport = llmErrorReport,
                        appName = appName,
                        projectsBaseDir = projectsBaseDir,
                        onInstallAnyway = onInstallAnyway,
                        onOpenAiMenu = onOpenAiMenu,
                        onUpdateAutoFixIndicator = onUpdateAutoFixIndicator
                    )
                }
            }

            is AutoTestDecision.AskApiTokenConfirmation -> {
                AutoFixStateManager.disableAutoFixMode()
                onUpdateAutoFixIndicator()
                showApiTokenConfirmationDialog(
                    activity = activity,
                    title = "Automated Tests Failed — Ask AI to Fix?",
                    intro = "${report.shortHeadline()}\n\nYour app compiled, so you can either send ONLY the failed test details back to the AI (uses 1 API call) or install the APK anyway.",
                    llmErrorReport = llmErrorReport,
                    appName = appName,
                    projectsBaseDir = projectsBaseDir,
                    onInstallAnyway = onInstallAnyway,
                    onOpenAiMenu = onOpenAiMenu,
                    onUpdateAutoFixIndicator = onUpdateAutoFixIndicator
                )
            }

            is AutoTestDecision.ApiRetryLimitReached -> {
                AutoFixStateManager.disableAutoFixMode()
                onUpdateAutoFixIndicator()
                showApiTokenConfirmationDialog(
                    activity = activity,
                    title = "Auto-Fix Limit Reached (${decision.maxAttempts}/${decision.maxAttempts})",
                    intro = "${report.shortHeadline()}\n\nAuto-Fix stopped after ${decision.maxAttempts} attempts to protect your API tokens. You can still inspect/fix manually or install the APK anyway.",
                    llmErrorReport = llmErrorReport,
                    appName = appName,
                    projectsBaseDir = projectsBaseDir,
                    onInstallAnyway = onInstallAnyway,
                    onOpenAiMenu = onOpenAiMenu,
                    onUpdateAutoFixIndicator = onUpdateAutoFixIndicator
                )
            }

            is AutoTestDecision.ShowBrowserFixPrompt -> {
                AutoFixStateManager.disableAutoFixMode()
                onUpdateAutoFixIndicator()
                showBrowserTestFailureDialog(
                    activity = activity,
                    settings = settings,
                    projectDir = projectDir,
                    appName = appName,
                    projectsBaseDir = projectsBaseDir,
                    report = report,
                    llmErrorReport = llmErrorReport,
                    onInstallAnyway = onInstallAnyway,
                    onOpenAiMenu = onOpenAiMenu
                )
            }
        }
    }

    private fun showApiTokenConfirmationDialog(
        activity: Activity,
        title: String,
        intro: String,
        llmErrorReport: String,
        appName: String,
        projectsBaseDir: String?,
        onInstallAnyway: (String?) -> Unit,
        onOpenAiMenu: (String, String, String, Boolean, Boolean) -> Unit,
        onUpdateAutoFixIndicator: () -> Unit
    ) {
        activity.runOnUiThread {
            val view = buildScrollableReportView(activity, intro, llmErrorReport)
            DialogUtils.newMaterialDialogBuilder(activity)
                .setTitle(title)
                .setView(view)
                .setPositiveButton("Fix with AI") { dialog, _ ->
                    dialog.dismiss()
                    AutoFixStateManager.disableAutoFixMode()
                    onUpdateAutoFixIndicator()
                    if (projectsBaseDir != null) {
                        onOpenAiMenu(appName, projectsBaseDir, llmErrorReport, false, false)
                    } else {
                        Toast.makeText(activity, "Could not open AI menu (project path missing).", Toast.LENGTH_LONG).show()
                    }
                }
                .setNeutralButton("Install Anyway") { dialog, _ ->
                    dialog.dismiss()
                    onInstallAnyway(llmErrorReport)
                }
                .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                    dialog.dismiss()
                }
                .setCancelable(true)
                .show()
        }
    }

    private fun showBrowserTestFailureDialog(
        activity: Activity,
        settings: AppCoderSettingsStore,
        projectDir: File?,
        appName: String,
        projectsBaseDir: String?,
        report: AutoTestRunReport,
        llmErrorReport: String,
        onInstallAnyway: (String?) -> Unit,
        onOpenAiMenu: (String, String, String, Boolean, Boolean) -> Unit
    ) {
        val provider = settings.browserProvider
        val pkgName = ProjectFileUtils.findCommonPackageName(projectDir, appName, emptyList())
        val intro = "${report.shortHeadline()}\n\nYour app compiled cleanly, so you can send the failed test details to ${provider.shortName} to fix, or install the APK anyway (the test report stays saved under this version in Project Hub so you can view or fix it later)."

        activity.runOnUiThread {
            val view = buildScrollableReportView(activity, intro, llmErrorReport)
            DialogUtils.newMaterialDialogBuilder(activity)
                .setTitle("🧪 Automated Tests Failed")
                .setView(view)
                .setPositiveButton(
                    if (provider.isCopyOnly) "Copy Fix Prompt" else "Copy Fix & Open ${provider.shortName}"
                ) { dialog, _ ->
                    dialog.dismiss()
                    val fixPrompt = BrowserAiBridge.buildThreadErrorFixPrompt(
                        appName = appName,
                        packageName = pkgName,
                        errorLog = llmErrorReport
                    )
                    BrowserAiBridge.copyToClipboard(activity, "AppCoder Test Fix Prompt", fixPrompt)
                    settings.prepareForErrorFixPaste(appName, AppCoderSettingsStore.VERSION_TEMP_FAILED)

                    if (projectsBaseDir != null) {
                        onOpenAiMenu(appName, projectsBaseDir, llmErrorReport, true, true)
                    }
                    if (!provider.isCopyOnly) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            BrowserAiBridge.copyPromptAndOpenBrowser(
                                context = activity,
                                provider = provider,
                                promptText = fixPrompt,
                                preferExistingThread = true
                            )
                        }, BROWSER_HANDOFF_DELAY_MS)
                    }
                }
                .setNeutralButton("Install Anyway") { dialog, _ ->
                    dialog.dismiss()
                    onInstallAnyway(llmErrorReport)
                }
                .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                    dialog.dismiss()
                }
                .setCancelable(true)
                .show()
        }
    }

    private fun buildScrollableReportView(activity: Activity, intro: String, reportBody: String): ScrollView {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        container.addView(
            TextView(activity).apply {
                text = intro
                textSize = 13f
                setPadding(0, 0, 0, dp(10))
            }
        )

        container.addView(
            TextView(activity).apply {
                text = reportBody
                typeface = Typeface.MONOSPACE
                textSize = 12f
                setTextIsSelectable(true)
            }
        )

        return ScrollView(activity).apply { addView(container) }
    }
}