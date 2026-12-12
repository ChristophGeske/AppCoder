package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.FileEditorViewModel
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore.Companion.VERSION_TEMP_FAILED

class FileEditorIntentHandler(
    private val context: Context,
    private val settings: AppCoderSettingsStore,
    private val viewModel: FileEditorViewModel,
    private val scrollController: FileEditorScrollController,
    private val projectController: FileEditorProjectController,
    private val spotlightProvider: () -> FileEditorSpotlightHelper,
    private val onShowBanner: (title: String, body: String) -> Unit,
    private val onTriggerAutoFix: () -> Unit,
    private val isActivityAlive: () -> Boolean
) {
    fun applyIncomingExtras(incoming: Intent?) {
        incoming ?: return
        val prefillName = incoming.getStringExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME)
        val prefillDesc = incoming.getStringExtra(FileEditorActivity.EXTRA_PREFILL_APP_DESCRIPTION)
        val prefillError = incoming.getStringExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT)
        val autoFixDesc = incoming.getStringExtra(FileEditorActivity.EXTRA_INITIAL_APP_DESCRIPTION_FOR_AUTO_FIX)
        val focusPaste = incoming.getBooleanExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, false)
        val awaitingErrorFix = incoming.getBooleanExtra(FileEditorActivity.EXTRA_AWAITING_ERROR_FIX, false)

        val appForSlot = if (!prefillName.isNullOrBlank()) {
            projectController.setAppNameFromExternal(prefillName, markExisting = settings.hasTempFailedVersion(prefillName))
            prefillName.trim()
        } else {
            projectController.activeAppKey
        }

        val targetVersion = when {
            !prefillError.isNullOrBlank() || settings.hasTempFailedVersion(appForSlot) -> VERSION_TEMP_FAILED
            else -> settings.getLastSelectedVersion(appForSlot) ?: projectController.activeVersionKey
        }

        if (!prefillError.isNullOrBlank()) {
            settings.markTempFailedVersion(appForSlot, prefillError)
            projectController.setDraftState(inDraft = false, baseKey = null)
        }

        if (awaitingErrorFix) {
            settings.setAwaitingErrorFix(appForSlot, targetVersion, true)
            settings.setVersionPastedResponse(appForSlot, targetVersion, "")
        }

        if (!autoFixDesc.isNullOrBlank()) {
            settings.setVersionDescription(appForSlot, targetVersion, autoFixDesc)
        } else if (!prefillDesc.isNullOrBlank()) {
            settings.setVersionDescription(appForSlot, targetVersion, prefillDesc)
        }

        val spotlightStep = when {
            focusPaste -> SpotlightStep.PASTE_OUTPUT
            !prefillError.isNullOrBlank() -> SpotlightStep.FIX_ERROR
            else -> null
        }

        if (!prefillName.isNullOrBlank() || !prefillError.isNullOrBlank() || focusPaste) {
            scrollController.selectSection(FileEditorScrollController.SECTION_SETUP)
            projectController.loadVersionSlot(appForSlot, targetVersion, autoScroll = true, preferredSpotlight = spotlightStep)
        }

        if (!prefillError.isNullOrBlank() && !focusPaste) {
            val actionLabel = if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
                "'Fix in ${settings.browserProvider.shortName} (Keep Thread)'"
            } else {
                "'Fix Error with API'"
            }
            AppCoderHintDialog.showIfEnabled(
                context = context,
                settings = settings,
                key = HintKey.ERROR_BOX,
                title = "Build Error Loaded",
                message = "The compiler error for '$appForSlot' was automatically saved in the highlighted Error Box under '⚠️ Failed Build (Temporary)'.\n\n" +
                        "What to do next:\n" +
                        "1. Tap $actionLabel inside the Error Box to send the error to your AI model.\n" +
                        "2. Or pick an earlier working version in the Version dropdown to discard this failed build."
            )
        }
    }

    fun handleDevBridgeIntent(intent: Intent?) {
        intent ?: return
        val prefillApp = intent.getStringExtra("EXTRA_PREFILL_APP_NAME")
            ?: intent.getStringExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME)
        if (!prefillApp.isNullOrBlank()) {
            projectController.setAppNameFromExternal(prefillApp, markExisting = true)
            projectController.refreshExistingProjectsDropdown()
        }

        if (!intent.getBooleanExtra("EXTRA_FROM_DEV_BRIDGE", false)) return
        val isCrash = intent.getBooleanExtra("EXTRA_IS_RUNTIME_CRASH", false)
        val crashStack = intent.getStringExtra("EXTRA_RUNTIME_CRASH_STACK").orEmpty()
        val logcat = intent.getStringExtra("EXTRA_RUNTIME_LOGCAT").orEmpty()
        intent.removeExtra("EXTRA_FROM_DEV_BRIDGE")

        val appKey = projectController.activeAppKey.ifBlank { prefillApp ?: "Your App" }

        if (isCrash) {
            com.itsaky.androidide.services.DevBridgeReportReceiver.cancelCrashNotification(context)
            projectController.setPendingRuntimeLogcat(null)
            val crashHeadline = crashStack.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: "Unhandled runtime exception"
            val crashText = buildString {
                append("Runtime crash in $appKey:\n\n")
                append("=== CRASH STACK TRACE ===\n").append(crashStack.take(2000))
                if (logcat.isNotBlank()) append("\n\n=== RECENT LOGCAT ===\n").append(logcat.takeLast(1500))
            }
            settings.markTempFailedVersion(appKey, crashText)
            projectController.setDraftState(inDraft = false, baseKey = null)
            scrollController.selectSection(FileEditorScrollController.SECTION_SETUP)
            projectController.loadVersionSlot(appKey, VERSION_TEMP_FAILED, autoScroll = true, preferredSpotlight = SpotlightStep.FIX_ERROR)
            viewModel.onProjectNameSelected(appKey)

            onShowBanner(
                "💥 Crash Captured from $appKey",
                "Crash stack & Logcat saved in the Error Box. Tap the Fix button below."
            )

            val fixButtonLabel = if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
                "'Fix in ${settings.browserProvider.shortName} (Keep Thread)'"
            } else {
                "'Fix Error with API'"
            }
            AppCoderHintDialog.showIfEnabled(
                context = context,
                settings = settings,
                key = HintKey.DEV_BRIDGE_CRASH,
                title = "💥 Runtime Crash Captured",
                message = "Your app '$appKey' crashed and automatically sent its diagnostics back to AppCoder.\n\n" +
                        "Data captured:\n" +
                        "• Crash: $crashHeadline\n" +
                        "• Full stack trace + recent Logcat saved in the Error Box\n\n" +
                        "Next step:\n" +
                        "Tap $fixButtonLabel inside the highlighted Error Box below."
            )

            if (settings.executionMode == ExecutionMode.API && settings.autoFixEnabled) {
                Handler(Looper.getMainLooper()).postDelayed({
                    if (isActivityAlive()) onTriggerAutoFix()
                }, 600)
            }
        } else {
            val allLogLines = logcat.lines().filter { it.isNotBlank() }
            val errorLines = allLogLines.filter {
                it.contains(" E/") || it.contains(" E ") || it.contains("Exception") || it.contains("Error")
            }.takeLast(25)

            projectController.enterLatestWorkingModificationDraft(focusInput = true, showModifyHint = false)

            val dataSummary = if (errorLines.isNotEmpty()) {
                val joinedErrors = errorLines.joinToString("\n")
                projectController.setPendingRuntimeLogcat("\n\n=== RUNTIME LOGCAT ERRORS ===\n$joinedErrors")
                projectController.setErrorTextInActiveSlot(joinedErrors)
                spotlightProvider().apply(SpotlightStep.WRITE_PROMPT, autoScroll = false)
                "• Project loaded: $appKey\n• Captured ${allLogLines.size} runtime log lines (${errorLines.size} error/warning lines found and attached automatically to your next prompt & Error Box)."
            } else {
                projectController.setPendingRuntimeLogcat(null)
                "• Project loaded: $appKey\n• Checked ${allLogLines.size} runtime log lines — no crashes or errors found (clean modification mode)."
            }

            scrollController.selectSection(FileEditorScrollController.SECTION_SETUP)
            onShowBanner(
                "🐞 Returned from $appKey",
                if (errorLines.isNotEmpty()) "${errorLines.size} runtime error line(s) attached. Describe what to fix or change below."
                else "No runtime errors found. Describe what you want to change or add below."
            )

            val nextStepAction = if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
                "Tap 'Copy Modify Prompt & Open ${settings.browserProvider.shortName}' at the bottom."
            } else {
                "Tap 'Modify App (API)' at the bottom."
            }

            AppCoderHintDialog.showIfEnabled(
                context = context,
                settings = settings,
                key = HintKey.DEV_BRIDGE_FIX,
                title = "🐞 Returned from '$appKey'",
                message = "The floating 'AI Fix' button brought you back to AppCoder to modify or fix your running app.\n\n" +
                        "What was captured:\n$dataSummary\n\n" +
                        "What to do next:\n" +
                        "1. Type what looked wrong or what you want to change in the highlighted Description box.\n" +
                        "2. $nextStepAction"
            )
        }
    }
}