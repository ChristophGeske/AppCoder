package com.itsaky.androidide.dialogs.ai

import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.itsaky.androidide.dialogs.AutoFixStateManager
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.FileEditorViewModel
import com.itsaky.androidide.dialogs.ProjectFileUtils
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore.Companion.VERSION_TEMP_FAILED
import java.io.File

class FileEditorBrowserFlowController(
    private val activity: AppCompatActivity,
    private val settings: AppCoderSettingsStore,
    private val viewModel: FileEditorViewModel,
    private val scrollController: FileEditorScrollController,
    private val projectControllerProvider: () -> FileEditorProjectController,
    private val spotlightProvider: () -> FileEditorSpotlightHelper,
    private val btnHubModelPicker: Button,
    private val btnPhaseModelPicker: Button,
    private val btnOpenAdvancedSettings: Button,
    private val etPastedResponse: TextInputEditText,
    private val btnPasteResponse: Button,
    private val btnClearPastedResponse: Button,
    private val btnRestorePreviousPaste: Button,
    private val batchContinuationBox: LinearLayout,
    private val tvBatchStatus: TextView,
    private val btnBatchPrev: Button,
    private val tvSelectedBatchLabel: TextView,
    private val btnBatchNext: Button,
    private val btnResetBatch: Button,
    private val btnCopyNextBatchPrompt: Button,
    private val btnSwitchModelBatch: Button,
    private val btnCopyError: Button,
    private val btnClearError: Button,
    private val etErrorOutput: TextInputEditText,
    private val loadingIndicator: ProgressBar,
    private val requestCounterText: TextView,
    private val onShowBanner: (title: String, body: String) -> Unit,
    private val onHideBanner: () -> Unit,
    private val onRefreshActionState: () -> Unit,
    private val onStartFullAuto: () -> Unit,
    private val onFinishWithResult: (Intent) -> Unit,
    private val onRequestPickUserAssets: (UserAssetRequest, (List<android.net.Uri>) -> Unit) -> Unit,
    private val setProgrammaticSync: (Boolean) -> Unit
) {
    private val fetchedModelList = mutableListOf<String>()
    private val originalPasteKeyListener = etPastedResponse.keyListener
    private var viewingHistoryIndex: Int? = null
    private var stashedLivePasteDraft: String = ""

    fun isViewingBatchHistory(): Boolean = viewingHistoryIndex != null

    private fun prepareHandoffAndOpenExternalChat(
        appName: String,
        versionKey: String,
        draftBaseVersionKey: String?,
        provider: BrowserProvider,
        promptText: String,
        preferExistingThread: Boolean,
        bannerTitle: String,
        bannerBody: String
    ) {
        // 1. Persist exact return target (app + active version slot + modification base)
        settings.markExternalChatHandoff(appName, versionKey, draftBaseVersionKey)

        // 2. Copy synchronously so clipboard is guaranteed ready before switching apps
        BrowserAiBridge.copyToClipboard(activity, "AppCoder Prompt", promptText)

        // 3. Switch AppCoder to the Paste Output screen first so it stays waiting in the background
        spotlightProvider().apply(SpotlightStep.PASTE_OUTPUT)
        updatePasteErrorFixUi()
        onShowBanner(bannerTitle, bannerBody)

        // 4. Open external AI app/browser right after the Paste UI frame has committed
        if (!provider.isCopyOnly && provider.url.isNotBlank()) {
            activity.window.decorView.postDelayed(
                {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        BrowserAiBridge.copyPromptAndOpenBrowser(
                            context = activity,
                            provider = provider,
                            promptText = promptText,
                            preferExistingThread = preferExistingThread
                        )
                    }
                },
                com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffConfig.BROWSER_SWITCH_UI_COMMIT_DELAY_MS
            )
        }
    }

    fun updatePasteErrorFixUi() {
        val proj = projectControllerProvider()
        val awaitingFix = settings.isAwaitingErrorFix(proj.activeAppKey, proj.activeVersionKey)
        spotlightProvider().applyPasteErrorFixHighlight(awaitingFix)

        val hasPrev = settings.getPreviousPastedResponse(proj.activeAppKey, proj.activeVersionKey).isNotBlank()
        btnRestorePreviousPaste.visibility = if (hasPrev && viewingHistoryIndex == null) View.VISIBLE else View.GONE
    }

    fun setupListeners() {
        val openModelPicker = {
            ModelPickerSheet.show(
                context = activity,
                settings = settings,
                viewModel = viewModel,
                onSelectionChanged = { syncUiFromSettings() },
                onOpenAdvancedSettings = { openAdvancedSettings() }
            )
        }
        btnHubModelPicker.setOnClickListener { openModelPicker() }
        btnPhaseModelPicker.setOnClickListener { openModelPicker() }
        btnOpenAdvancedSettings.setOnClickListener { openAdvancedSettings() }

        btnPasteResponse.setOnClickListener {
            val clip = BrowserAiBridge.readFromClipboard(activity)
            if (clip.isBlank()) {
                Toast.makeText(activity, "Clipboard is empty.", Toast.LENGTH_SHORT).show()
            } else if (BrowserAiBridge.detectPastedContentKind(clip) == BrowserAiBridge.PastedContentKind.OWN_PROMPT) {
                val provider = settings.browserProvider
                MaterialAlertDialogBuilder(activity)
                    .setTitle("That's AppCoder's Prompt")
                    .setMessage(
                        "Your clipboard still has the prompt AppCoder copied for you—not the AI's reply.\n\n" +
                                "Switch to ${provider.displayName}, copy the AI's generated code block, then come back and tap Paste again."
                    )
                    .setPositiveButton(if (provider.isCopyOnly) "OK" else "Back to ${provider.shortName}") { _, _ ->
                        if (!provider.isCopyOnly) {
                            BrowserAiBridge.copyPromptAndOpenBrowser(
                                context = activity,
                                provider = provider,
                                promptText = clip,
                                preferExistingThread = true
                            )
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                projectControllerProvider().setPastedResponseInActiveSlot(clip)
                onHideBanner()
                onRefreshActionState()
                Toast.makeText(activity, "Pasted from clipboard.", Toast.LENGTH_SHORT).show()
            }
        }

        btnClearPastedResponse.setOnClickListener {
            projectControllerProvider().setPastedResponseInActiveSlot("")
        }

        btnRestorePreviousPaste.setOnClickListener {
            val proj = projectControllerProvider()
            val prev = settings.getPreviousPastedResponse(proj.activeAppKey, proj.activeVersionKey)
            if (prev.isBlank()) {
                Toast.makeText(activity, "No previous pasted code saved.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val preview = prev.take(600) + if (prev.length > 600) "\n\n... (${prev.length} chars total)" else ""
            MaterialAlertDialogBuilder(activity)
                .setTitle("Previous Pasted Code")
                .setMessage(preview)
                .setPositiveButton("Copy to Clipboard") { _, _ ->
                    BrowserAiBridge.copyToClipboard(activity, "Previous AI Code", prev)
                    Toast.makeText(activity, "Previous code copied to clipboard.", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Restore to Box") { _, _ ->
                    proj.setPastedResponseInActiveSlot(prev)
                    Toast.makeText(activity, "Restored previous pasted code.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Close", null)
                .show()
        }

        btnBatchPrev.setOnClickListener {
            val cur = viewModel.browserBatchState.value ?: return@setOnClickListener
            if (cur.batchOutputs.isEmpty()) return@setOnClickListener
            val targetIdx = if (viewingHistoryIndex == null) {
                stashedLivePasteDraft = etPastedResponse.text?.toString().orEmpty()
                cur.batchOutputs.lastIndex
            } else {
                (viewingHistoryIndex!! - 1).coerceAtLeast(0)
            }
            viewingHistoryIndex = targetIdx
            renderBatchHistoryViewer(cur)
        }

        btnBatchNext.setOnClickListener {
            val cur = viewModel.browserBatchState.value ?: return@setOnClickListener
            val currentIdx = viewingHistoryIndex ?: return@setOnClickListener
            viewingHistoryIndex = if (currentIdx < cur.batchOutputs.lastIndex) currentIdx + 1 else null
            renderBatchHistoryViewer(cur)
        }

        btnResetBatch.setOnClickListener { showBatchOptionsDialog() }

        btnCopyNextBatchPrompt.setOnClickListener { triggerCopyNextBatch() }

        btnSwitchModelBatch.setOnClickListener { showModelSwitchBatchDialog() }

        btnCopyError.setOnClickListener {
            val err = etErrorOutput.text?.toString().orEmpty()
            if (err.isBlank()) Toast.makeText(activity, "No error text to copy.", Toast.LENGTH_SHORT).show()
            else {
                BrowserAiBridge.copyToClipboard(activity, "AppCoder Error", err)
                Toast.makeText(activity, "Error copied.", Toast.LENGTH_SHORT).show()
            }
        }

        btnClearError.setOnClickListener {
            projectControllerProvider().setErrorTextInActiveSlot("")
            spotlightProvider().apply(SpotlightStep.PROJECT_HUB, autoScroll = true)
        }
    }

    fun setProcessingEnabled(enabled: Boolean) {
        btnHubModelPicker.isEnabled = enabled
        btnPhaseModelPicker.isEnabled = enabled
        btnOpenAdvancedSettings.isEnabled = enabled
        btnPasteResponse.isEnabled = enabled && viewingHistoryIndex == null
    }

    fun syncUiFromSettings() {
        val isBrowser = settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION
        val chipLabel = ModelPickerSheet.formatActiveModelChipLabel(settings)

        btnHubModelPicker.text = "AI: $chipLabel"
        btnPhaseModelPicker.text = chipLabel
        requestCounterText.visibility = if (isBrowser) View.GONE else View.VISIBLE

        val batchLabel = settings.batchSizePreset.shortLabel
        activity.supportActionBar?.subtitle = if (isBrowser) {
            "${settings.browserProvider.shortName} • $batchLabel"
        } else {
            "API • ${settings.getEffectiveApiModel()} • $batchLabel"
        }

        onRefreshActionState()
    }

    fun openAdvancedSettings(onAfterSync: () -> Unit = { syncUiFromSettings() }) {
        AiAdvancedSettingsDialog.show(activity, settings, viewModel, fetchedModelList) {
            onAfterSync()
            viewModel.logModelSwitch(
                if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) settings.browserProvider.displayName
                else settings.selectedApiProvider,
                if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) "Browser Mode"
                else settings.getEffectiveApiModel()
            )
        }
    }

    fun onBatchStateUpdated(batch: FileEditorViewModel.BrowserBatchState?) {
        if (batch == null) {
            exitBatchHistoryViewerIfActive(restoreDraft = false)
            batchContinuationBox.visibility = View.GONE
            tvBatchStatus.text = ""
            tvSelectedBatchLabel.text = ""
        } else {
            batchContinuationBox.visibility = View.VISIBLE
            val remText = if (batch.remainingFiles.isNotEmpty()) {
                "Remaining: ${batch.remainingFiles.joinToString(", ")}"
            } else "Waiting for Batch #${batch.nextBatchNumber} (more files needed)."
            tvBatchStatus.text = "✅ ${batch.completedBatches} batch(es) applied (${batch.appliedFilesSoFar.size} file(s)). $remText"

            val provider = settings.browserProvider
            btnCopyNextBatchPrompt.text = if (provider.isCopyOnly) {
                "Copy Batch #${batch.nextBatchNumber} Prompt (Any Chat)"
            } else {
                "Copy Batch #${batch.nextBatchNumber} Prompt (Same ${provider.shortName} Thread)"
            }

            if (viewingHistoryIndex != null && viewingHistoryIndex!! >= batch.batchOutputs.size) {
                viewingHistoryIndex = null
            }
            renderBatchHistoryViewer(batch)
        }
        onRefreshActionState()
    }

    fun getCurrentApplyButtonLabel(): String {
        if (viewingHistoryIndex != null) return "Tap ▶ to Return to Batch Input"
        val batch = viewModel.browserBatchState.value
        if (batch != null) return "Apply Batch #${batch.nextBatchNumber}"
        val pastedText = etPastedResponse.text?.toString().orEmpty()
        val kind = BrowserAiBridge.detectPastedContentKind(pastedText)
        val isFixContext = kind == BrowserAiBridge.PastedContentKind.ERROR_FIX ||
                (projectControllerProvider().activeVersionKey == VERSION_TEMP_FAILED && kind == BrowserAiBridge.PastedContentKind.APP_CODE)
        return if (isFixContext) "Apply Error Fix & Build" else "Apply Code & Build"
    }

    fun triggerApplyPastedOutput() {
        if (viewingHistoryIndex != null || etPastedResponse.text?.toString()?.isBlank() != false) return
        projectControllerProvider().confirmNewAppNameIfNeeded {
            handleApplyPastedBrowserOutput()
        }
    }

    fun triggerCopyNextBatch() {
        exitBatchHistoryViewerIfActive()
        val proj = projectControllerProvider()
        val provider = settings.browserProvider
        viewModel.buildNextBatchPromptAsync { batchNum, nextPrompt ->
            val msg = if (provider.isCopyOnly) {
                "Batch #$batchNum copied! Paste into your AI chat, then paste the reply below."
            } else {
                "Paste into your EXISTING ${provider.displayName} chat thread, then paste the reply below."
            }
            prepareHandoffAndOpenExternalChat(
                appName = proj.getResolvedAppName(),
                versionKey = proj.activeVersionKey,
                draftBaseVersionKey = proj.draftBaseVersionKey,
                provider = provider,
                promptText = nextPrompt,
                preferExistingThread = true,
                bannerTitle = "Batch #$batchNum Prompt Copied",
                bannerBody = msg
            )
        }
    }

    fun performPrimaryAction(
        isTriggeredForImmediateReturn: Boolean = false,
        isIncomingAutoRetry: Boolean = false
    ) {
        if (!isTriggeredForImmediateReturn && viewModel.isLoading.value == true) return
        val proj = projectControllerProvider()
        val appName = proj.getResolvedAppName()

        if (!isTriggeredForImmediateReturn && proj.activeVersionKey.startsWith("_v") && !proj.isInModificationDraftMode) {
            proj.enterModificationDraftMode(proj.activeVersionKey, focusInput = true)
            return
        }

        val description = proj.getResolvedDescription()
        if (!isTriggeredForImmediateReturn && description.isBlank()) {
            onShowBanner("Description Required", "Type what you want to build or change first.")
            return
        }

        if (isTriggeredForImmediateReturn) {
            val resultIntent = Intent().apply {
                putExtra(FileEditorActivity.EXTRA_APP_NAME, appName)
                viewModel.currentProjectDirVM.value?.let { putExtra(FileEditorActivity.RESULT_EXTRA_PROJECT_PATH, it.absolutePath) }
                if (isIncomingAutoRetry) putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, true)
                putExtra(FileEditorActivity.EXTRA_ENABLE_AUTO_FIX, AutoFixStateManager.isAutoFixModeGloballyActive)
                AutoFixStateManager.initialAppDescriptionForGlobalAutoFix?.let {
                    if (AutoFixStateManager.isAutoFixModeGloballyActive) putExtra(FileEditorActivity.EXTRA_INITIAL_APP_DESCRIPTION_FOR_AUTO_FIX, it)
                }
            }
            onFinishWithResult(resultIntent)
            return
        }

        scrollController.hideKeyboard()
        settings.setVersionDescription(appName, proj.activeVersionKey, description)

        if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
            val provider = settings.browserProvider
            viewModel.buildBrowserPromptAsync(appName, proj.activeVersionKey, description, errorContext = null) { prompt ->
                val launchAndJump = {
                    val msg = if (provider.isCopyOnly) {
                        "Prompt copied! Paste it into any AI chat you want, copy the ===APPCODER_START=== reply, and tap Paste below."
                    } else {
                        "Prompt copied! Paste into ${provider.displayName}, copy the ===APPCODER_START=== reply, and tap Paste below."
                    }
                    prepareHandoffAndOpenExternalChat(
                        appName = appName,
                        versionKey = proj.activeVersionKey,
                        draftBaseVersionKey = proj.draftBaseVersionKey,
                        provider = provider,
                        promptText = prompt,
                        preferExistingThread = proj.activeVersionKey == VERSION_TEMP_FAILED,
                        bannerTitle = "Prompt Copied",
                        bannerBody = msg
                    )
                }

                val btnLabel = if (provider.isCopyOnly) "Copy Prompt" else "Copy & Open ${provider.shortName}"
                val shown = AppCoderHintDialog.showIfEnabled(
                    context = activity,
                    settings = settings,
                    key = HintKey.BROWSER_HANDOFF,
                    title = if (provider.isCopyOnly) "Copy Prompt for Any Chat" else "Sending Prompt to ${provider.displayName}",
                    message = if (provider.isCopyOnly) {
                        "1. AppCoder copies the formatted prompt to your clipboard.\n" +
                                "2. Switch to any AI chat app or website and paste it.\n" +
                                "3. Copy the ===APPCODER_START=== ... ===APPCODER_END=== reply and paste it back here."
                    } else {
                        "1. AppCoder copies the prompt and opens ${provider.displayName}.\n" +
                                "2. Paste it into the chat.\n" +
                                "3. Copy the ===APPCODER_START=== ... ===APPCODER_END=== reply and paste it back here."
                    },
                    positiveButtonText = btnLabel,
                    onPositive = launchAndJump
                )
                if (!shown) launchAndJump()
            }
            return
        }

        val provider = settings.selectedApiProvider
        val apiKey = settings.getApiKeyForProvider(provider).trim()
        val selectedModelId = settings.getEffectiveApiModel(provider)

        if (apiKey.isBlank()) {
            onShowBanner("API Key Missing", "Please add your API key for $provider in Settings.")
            openAdvancedSettings()
            return
        }

        onRefreshActionState()
        loadingIndicator.visibility = View.VISIBLE

        if (!isIncomingAutoRetry) {
            if (settings.autoFixEnabled) {
                AutoFixStateManager.enableAutoFixMode(description)
                onStartFullAuto()
            } else {
                AutoFixStateManager.disableAutoFixMode()
            }
        }

        viewModel.saveProviderAndApiKey(provider, apiKey)
        viewModel.saveSelectedModel(selectedModelId)
        viewModel.initiateWorkflow(appName, description, apiKey, selectedModelId, proj.getEffectiveBaseVersionForWorkflow())
    }

    fun handleFixErrorFromErrorBox() {
        val errorText = etErrorOutput.text?.toString()?.trim().orEmpty()
        if (errorText.isBlank()) {
            onShowBanner("No Error Found", "The Error Box is currently empty.")
            return
        }

        val proj = projectControllerProvider()
        val appName = proj.getResolvedAppName()
        val description = proj.getResolvedDescription()
        scrollController.hideKeyboard()

        if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
            val provider = settings.browserProvider
            val projectDir = viewModel.projectsBaseDir?.let { File(it, appName) }
            val pkgName = ProjectFileUtils.findCommonPackageName(projectDir, appName, emptyList())
            val fixPrompt = BrowserAiBridge.buildThreadErrorFixPrompt(appName, pkgName, errorText)
            settings.prepareForErrorFixPaste(appName, proj.activeVersionKey)
            proj.setPastedResponseInActiveSlot("")

            val msg = if (provider.isCopyOnly) {
                "Fix prompt copied! Paste it into your existing AI chat thread (do NOT start a new thread), then tap Paste below."
            } else {
                "Paste into your EXISTING ${provider.displayName} chat thread (do NOT start a new thread), then copy the fixed code and tap Paste below."
            }
            prepareHandoffAndOpenExternalChat(
                appName = appName,
                versionKey = proj.activeVersionKey,
                draftBaseVersionKey = proj.draftBaseVersionKey,
                provider = provider,
                promptText = fixPrompt,
                preferExistingThread = true,
                bannerTitle = "Error-Fix Prompt Copied",
                bannerBody = msg
            )
        } else {
            val provider = settings.selectedApiProvider
            val apiKey = settings.getApiKeyForProvider(provider).trim()
            if (apiKey.isBlank()) {
                onShowBanner("API Key Missing", "Enter an API Key for $provider in Settings first.")
                openAdvancedSettings()
                return
            }
            val combinedPrompt = "Fix this error while keeping the original app goal.\n\nERROR:\n$errorText\n\nORIGINAL APP GOAL:\n$description"
            onRefreshActionState()
            loadingIndicator.visibility = View.VISIBLE
            viewModel.initiateWorkflow(appName, combinedPrompt, apiKey, settings.getEffectiveApiModel(provider), proj.getEffectiveBaseVersionForWorkflow())
        }
    }

    private fun renderBatchHistoryViewer(batch: FileEditorViewModel.BrowserBatchState) {
        val idx = viewingHistoryIndex
        if (idx == null) {
            tvSelectedBatchLabel.text = "Waiting for Batch #${batch.nextBatchNumber}"
            btnBatchPrev.isEnabled = batch.batchOutputs.isNotEmpty()
            btnBatchNext.isEnabled = false
            etPastedResponse.keyListener = originalPasteKeyListener
            btnPasteResponse.isEnabled = true
            btnClearPastedResponse.isEnabled = true
            if (stashedLivePasteDraft.isNotEmpty() && etPastedResponse.text?.toString().orEmpty() != stashedLivePasteDraft) {
                setProgrammaticSync(true)
                etPastedResponse.setText(stashedLivePasteDraft)
                setProgrammaticSync(false)
            }
        } else {
            val savedText = batch.batchOutputs.getOrElse(idx) { "" }
            tvSelectedBatchLabel.text = "Viewing Batch #${idx + 1} (read-only)"
            btnBatchPrev.isEnabled = idx > 0
            btnBatchNext.isEnabled = true
            setProgrammaticSync(true)
            etPastedResponse.setText(savedText)
            setProgrammaticSync(false)
            etPastedResponse.keyListener = null
            btnPasteResponse.isEnabled = false
            btnClearPastedResponse.isEnabled = false
        }
        onRefreshActionState()
    }

    private fun exitBatchHistoryViewerIfActive(restoreDraft: Boolean = true) {
        if (viewingHistoryIndex == null) return
        viewingHistoryIndex = null
        etPastedResponse.keyListener = originalPasteKeyListener
        btnPasteResponse.isEnabled = true
        btnClearPastedResponse.isEnabled = true
        if (restoreDraft) {
            setProgrammaticSync(true)
            etPastedResponse.setText(stashedLivePasteDraft)
            setProgrammaticSync(false)
        }
        stashedLivePasteDraft = ""
    }

    private fun showBatchOptionsDialog() {
        val proj = projectControllerProvider()
        val batch = viewModel.browserBatchState.value ?: return
        val choices = arrayOf(
            "Keep Written Files & Unlock Build\n(Files from Batch 1..${batch.completedBatches} stay on disk — only use if the app is complete)",
            "Discard Batches & Revert Files\n(Clears batch progress AND restores your last working version, or deletes incomplete new-app files)"
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle("Batch Options")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> {
                        exitBatchHistoryViewerIfActive()
                        viewModel.clearBrowserBatchState(proj.activeAppKey, proj.activeVersionKey)
                        onShowBanner("Build Unlocked (Files Kept)", "All files written in Batches 1..${batch.completedBatches} were kept on disk.")
                    }
                    1 -> {
                        exitBatchHistoryViewerIfActive(restoreDraft = false)
                        viewModel.discardIncompleteBatchesAndRevert(proj.activeAppKey, proj.activeVersionKey) { revertedTo ->
                            spotlightProvider().apply(SpotlightStep.PROJECT_HUB, autoScroll = true)
                            val msg = if (revertedTo != null) "Incomplete batch files were reverted cleanly back to $revertedTo."
                            else "Incomplete batch files were removed. Ready to start fresh."
                            onShowBanner("Incomplete Batches Discarded", msg)
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showModelSwitchBatchDialog() {
        exitBatchHistoryViewerIfActive()
        val proj = projectControllerProvider()
        val providers = BrowserProvider.entries
        val labels = providers.map { p ->
            if (p == settings.browserProvider && !p.isCopyOnly) "${p.displayName} (Start New Chat)" else p.displayName
        }.toTypedArray()

        MaterialAlertDialogBuilder(activity)
            .setTitle("🔄 Switch Model / New Chat (Full Context)")
            .setItems(labels) { _, which ->
                val chosenProvider = providers[which]
                settings.browserProvider = chosenProvider
                syncUiFromSettings()

                viewModel.buildModelSwitchBatchPromptAsync(proj.getResolvedDescription()) { batchNum, fullPrompt ->
                    prepareHandoffAndOpenExternalChat(
                        appName = proj.getResolvedAppName(),
                        versionKey = proj.activeVersionKey,
                        draftBaseVersionKey = proj.draftBaseVersionKey,
                        provider = chosenProvider,
                        promptText = fullPrompt,
                        preferExistingThread = false,
                        bannerTitle = "Full-Context Batch #$batchNum Copied",
                        bannerBody = "Includes your full App Description + all files already written. Paste into a NEW ${chosenProvider.displayName} chat, then paste the reply below."
                    )
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun handleApplyPastedBrowserOutput(bypassMissingFixWarning: Boolean = false) {
        val raw = etPastedResponse.text?.toString().orEmpty()
        val proj = projectControllerProvider()
        val appName = proj.getResolvedAppName()
        val versionKey = proj.activeVersionKey
        val description = proj.getResolvedDescription()
        scrollController.hideKeyboard()

        if (!bypassMissingFixWarning && settings.isAwaitingErrorFix(appName, versionKey)) {
            val prev = settings.getPreviousPastedResponse(appName, versionKey)
            val kind = BrowserAiBridge.detectPastedContentKind(raw)
            val isSameAsPrevious = prev.isNotBlank() && raw.trim() == prev.trim()
            val missingFixTag = kind != BrowserAiBridge.PastedContentKind.ERROR_FIX

            if (isSameAsPrevious || missingFixTag) {
                val warnMsg = if (isSameAsPrevious) {
                    "You requested an error fix from the AI, but the box still contains your previous code—no new fix was pasted.\n\nDo you want to clear the box and paste the new fix, or apply anyway?"
                } else {
                    "You requested an error fix, but this text isn't tagged as a new error fix (===TYPE: ERROR_FIX===). If your AI simply omitted the tag you can still apply it.\n\nContinue anyway?"
                }
                MaterialAlertDialogBuilder(activity)
                    .setTitle("No New Error Fix Detected")
                    .setMessage(warnMsg)
                    .setPositiveButton("Clear & Paste New Fix") { _, _ ->
                        proj.setPastedResponseInActiveSlot("")
                    }
                    .setNeutralButton("Apply Anyway") { _, _ ->
                        handleApplyPastedBrowserOutput(bypassMissingFixWarning = true)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                return
            }
        }

        settings.setVersionDescription(appName, versionKey, description)
        settings.setVersionPastedResponse(appName, versionKey, raw)

        viewModel.applyBrowserPastedResponse(
            appName = appName,
            versionKey = versionKey,
            appDescription = description,
            selectedVersion = proj.getEffectiveBaseVersionForWorkflow(),
            rawResponse = raw,
            autoBuildAfterFinalBatch = true,
            onBatchApplied = { batchNum, hasMore, remaining ->
                if (hasMore) {
                    proj.setPastedResponseInActiveSlot("")
                    spotlightProvider().apply(SpotlightStep.PASTE_OUTPUT, autoScroll = true)
                    val remText = if (remaining.isNotEmpty()) "\nRemaining: ${remaining.joinToString(", ")}" else ""
                    onShowBanner(
                        "Batch #$batchNum Saved — Next: Batch #${batchNum + 1}",
                        "Tap 'Copy Batch #${batchNum + 1}' below to continue.$remText"
                    )
                    AppCoderHintDialog.showIfEnabled(
                        context = activity,
                        settings = settings,
                        key = HintKey.MULTI_BATCH,
                        title = "Batch #$batchNum Saved — More Files Remaining",
                        message = "• Same chat: Tap 'Copy Batch #${batchNum + 1} Prompt' and paste into your open chat.\n" +
                                "• Switching models / new chat: Tap '🔄 Switch Model / New Chat (Full Context)' so AppCoder bundles your description and already-written files.\n" +
                                "• ◀ / ▶ arrows: Inspect earlier batches anytime."
                    )
                } else {
                    settings.setAwaitingErrorFix(appName, versionKey, false)
                    settings.clearExternalChatHandoff(appName, versionKey)
                    settings.setVersionPastedResponse(appName, versionKey, raw)
                    updatePasteErrorFixUi()
                    onHideBanner()
                }
            },
            onUserAssetsRequested = { _, assetReq ->
                handleLlmUserAssetsRequest(appName, versionKey, description, assetReq)
            }
        ) { failure ->
            val errMsg = "${failure.userTitle}\n\n${failure.userMessage}"
            proj.setErrorTextInActiveSlot(errMsg)
            spotlightProvider().apply(SpotlightStep.FIX_ERROR)
            onShowBanner(failure.userTitle, "Details saved in the Error Box below.")

            MaterialAlertDialogBuilder(activity)
                .setTitle(failure.userTitle)
                .setMessage(failure.userMessage)
                .setPositiveButton(
                    if (settings.browserProvider.isCopyOnly) "Copy Format-Fix Prompt"
                    else "Fix Format in ${settings.browserProvider.shortName}"
                ) { _, _ ->
                    prepareHandoffAndOpenExternalChat(
                        appName = appName,
                        versionKey = versionKey,
                        draftBaseVersionKey = proj.draftBaseVersionKey,
                        provider = settings.browserProvider,
                        promptText = failure.repairPrompt,
                        preferExistingThread = true,
                        bannerTitle = "Format-Fix Prompt Copied",
                        bannerBody = "Paste into your existing chat and paste the fixed reply below."
                    )
                }
                .setNeutralButton("Clear Pasted Box") { _, _ ->
                    proj.setPastedResponseInActiveSlot("")
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }
    private fun handleLlmUserAssetsRequest(
        appName: String,
        versionKey: String,
        appDescription: String,
        request: UserAssetRequest
    ) {
        val visualNote = if (request.includeImagesForModel) {
            "\n\nThe AI also asked to see the selected images visually, so after picking them you'll get a 1-tap Share button to send them into your chat."
        } else {
            "\n\nAppCoder will bundle them directly into your project and give the AI their exact R.drawable / file names (saving tokens)."
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle("🖼 AI Requests Your Images / Files")
            .setMessage("${request.prompt}$visualNote")
            .setPositiveButton("Pick from Gallery / Files") { _, _ ->
                onRequestPickUserAssets(request) { uris ->
                    if (uris.isEmpty()) {
                        Toast.makeText(activity, "No files selected.", Toast.LENGTH_SHORT).show()
                        return@onRequestPickUserAssets
                    }
                    viewModel.importUserAssetsAsync(
                        appName = appName,
                        appDescription = appDescription,
                        uris = uris,
                        targetDir = request.targetDir
                    ) { projectDir, savedFiles ->
                        if (savedFiles.isEmpty()) {
                            Toast.makeText(activity, "Could not import the selected files.", Toast.LENGTH_LONG).show()
                            return@importUserAssetsAsync
                        }

                        val replyPrompt = AssetManagerHelper.buildUserAssetsFulfillmentPrompt(
                            projectDir = projectDir,
                            savedFiles = savedFiles,
                            request = request
                        )
                        val provider = settings.browserProvider
                        settings.markExternalChatHandoff(
                            appName = appName,
                            versionKey = versionKey,
                            draftBaseVersionKey = projectControllerProvider().draftBaseVersionKey
                        )
                        projectControllerProvider().setPastedResponseInActiveSlot("")
                        spotlightProvider().apply(SpotlightStep.PASTE_OUTPUT)

                        if (request.includeImagesForModel) {
                            BrowserAiBridge.copyToClipboard(activity, "AppCoder Asset Reply", replyPrompt)
                            MaterialAlertDialogBuilder(activity)
                                .setTitle("✅ ${savedFiles.size} Asset(s) Added")
                                .setMessage(
                                    "The asset names reply is already copied to your clipboard.\n\n" +
                                            "Tap 'Share Images to Chat' to attach the pictures to ${provider.displayName}, then paste the copied message."
                                )
                                .setPositiveButton("📤 Share Images to Chat") { _, _ ->
                                    AssetManagerHelper.shareFilesToExternalChat(activity, savedFiles)
                                }
                                .setNeutralButton(
                                    if (provider.isCopyOnly) "OK" else "Open ${provider.shortName} (Text Only)"
                                ) { _, _ ->
                                    if (!provider.isCopyOnly) {
                                        BrowserAiBridge.copyPromptAndOpenBrowser(
                                            context = activity,
                                            provider = provider,
                                            promptText = replyPrompt,
                                            preferExistingThread = true
                                        )
                                    }
                                }
                                .show()
                        } else {
                            BrowserAiBridge.copyPromptAndOpenBrowser(
                                context = activity,
                                provider = provider,
                                promptText = replyPrompt,
                                preferExistingThread = true
                            )
                            onShowBanner(
                                "${savedFiles.size} Asset(s) Bundled",
                                "Exact resource names copied! Paste into your ${provider.displayName} thread, then paste the AI's code below."
                            )
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}