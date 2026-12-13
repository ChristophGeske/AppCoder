package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.FileEditorViewModel
import com.itsaky.androidide.dialogs.ProjectFileUtils
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore.Companion.VERSION_DRAFT
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore.Companion.VERSION_TEMP_FAILED
import java.io.File

class FileEditorProjectController(
    private val context: Context,
    private val settings: AppCoderSettingsStore,
    private val viewModel: FileEditorViewModel,
    private val scrollController: FileEditorScrollController,
    private val spotlightProvider: () -> FileEditorSpotlightHelper,
    private val appNameAutocomplete: AutoCompleteTextView,
    private val btnNewApp: Button,
    private val btnBrowseProjects: Button,
    private val appVersionLayout: LinearLayout,
    private val appVersionSpinner: Spinner,
    private val btnStartModifyVersion: Button,
    private val btnShareVersionApk: Button,
    private val modificationDraftBanner: LinearLayout,
    private val tvModificationDraftTitle: TextView,
    private val btnCancelModifyDraft: Button,
    private val appDescriptionLayout: TextInputLayout,
    private val appDescriptionInput: TextInputEditText,
    private val etPastedResponse: TextInputEditText,
    private val etErrorOutput: TextInputEditText,
    private val onShowBanner: (title: String, body: String) -> Unit,
    private val onHideBanner: () -> Unit,
    private val onRefreshActionState: () -> Unit,
    private val isProgrammaticSyncProvider: () -> Boolean,
    private val setProgrammaticSync: (Boolean) -> Unit
) {
    var activeAppKey: String = ""
        private set
    var activeVersionKey: String = VERSION_DRAFT
        private set
    var draftBaseVersionKey: String? = null
        private set
    var isInModificationDraftMode: Boolean = false
        private set

    private var activeAppWasExisting: Boolean = false
    private var lastConfirmedExistingAppName: String? = null
    private var isRenameOrNewDialogShowing: Boolean = false
    private var isWrongFieldDialogShowing: Boolean = false
    private var currentVersionOptions: List<FileEditorViewModel.VersionOption> = emptyList()
    private var pendingRuntimeLogcatContext: String? = null

    fun setupListeners() {
        btnNewApp.setOnClickListener {
            settings.clearExternalChatHandoff(activeAppKey, activeVersionKey)
            setProgrammaticSync(true)
            appNameAutocomplete.text?.clear()
            setProgrammaticSync(false)
            isInModificationDraftMode = false
            draftBaseVersionKey = null
            activeAppWasExisting = false
            lastConfirmedExistingAppName = null
            settings.clearVersionState("", VERSION_DRAFT)
            viewModel.clearBrowserBatchState("", VERSION_DRAFT)
            clearVersionsUiImmediately()
            viewModel.updateIsModifyingProjectFlag(false)
            viewModel.onProjectNameClearedOrNew()
            loadVersionSlot("", VERSION_DRAFT)
            onHideBanner()
            appNameAutocomplete.requestFocus()
            Toast.makeText(context, "Ready for a new app.", Toast.LENGTH_SHORT).show()
        }

        btnBrowseProjects.setOnClickListener {
            ProjectPickerSheet.show(
                context = context,
                projectsBaseDir = viewModel.projectsBaseDir,
                settings = settings,
                activeAppName = activeAppKey,
                onProjectSelected = { selectedName ->
                    selectExistingProject(selectedName)
                },
                onNewAppRequested = {
                    btnNewApp.performClick()
                },
                onImportRequested = {
                    (context as? FileEditorActivity)?.findViewById<Button>(com.itsaky.androidide.R.id.btn_import_project_bundle)?.performClick()
                },
                onShareProjectBundle = { targetApp ->
                    viewModel.bundleAndDocsDelegate.exportProjectAsTextBundle(
                        appName = targetApp,
                        selectedVersion = null,
                        fallbackDescription = ""
                    )
                }
            )
        }

        btnStartModifyVersion.setOnClickListener {
            val baseKey = (appVersionSpinner.selectedItem as? FileEditorViewModel.VersionOption)?.key
                ?: activeVersionKey.takeIf { it.startsWith("_v") }
                ?: return@setOnClickListener
            enterModificationDraftMode(baseKey, focusInput = true)
        }

        btnShareVersionApk.setOnClickListener {
            val verKey = activeVersionKey.takeIf { it.startsWith("_v") } ?: return@setOnClickListener
            val appName = activeAppKey.ifBlank { getResolvedAppName() }
            val cached = ApkShareHelper.getCachedShareableApk(viewModel.projectsBaseDir, appName, verKey)
            if (cached != null) {
                ApkShareHelper.showShareReadyDialog(context, cached, appName, verKey)
            } else {
                MaterialAlertDialogBuilder(context)
                    .setTitle("Build Shareable APK ($verKey)")
                    .setMessage(
                        "Build a clean APK of '$appName' ($verKey) without the floating 'AI Fix' button or AppCoder dev tools?\n\n" +
                                "Once built, you can send it directly via WhatsApp, Quick Share, or save it to Downloads."
                    )
                    .setPositiveButton("Build Clean APK") { _, _ ->
                        viewModel.buildShareableApkForVersion(appName, verKey)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        btnCancelModifyDraft.setOnClickListener {
            exitModificationDraftMode()
        }

        appVersionSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isProgrammaticSyncProvider()) return
                val chosen = currentVersionOptions.getOrNull(position) ?: return
                if (chosen.key == activeVersionKey && !isInModificationDraftMode) return

                if (!chosen.isTempFailed && settings.hasTempFailedVersion(activeAppKey)) {
                    isInModificationDraftMode = false
                    draftBaseVersionKey = null
                    viewModel.overrideTempFailedWithVersion(activeAppKey, chosen.key) {
                        loadVersionSlot(activeAppKey, chosen.key)
                        onShowBanner(
                            "Restored ${chosen.key}",
                            "The temporary failed version was overridden and discarded."
                        )
                    }
                    return
                }

                isInModificationDraftMode = false
                draftBaseVersionKey = null
                settings.setDraftBaseVersion(activeAppKey, null)
                loadVersionSlot(activeAppKey, chosen.key)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        appNameAutocomplete.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isProgrammaticSyncProvider()) {
                    evaluateEnteredProjectName(s?.toString().orEmpty())
                }
            }
        })

        appNameAutocomplete.setOnItemClickListener { _, _, _, _ ->
            val selected = appNameAutocomplete.text.toString().trim()
            activeAppWasExisting = true
            lastConfirmedExistingAppName = selected
            isInModificationDraftMode = false
            draftBaseVersionKey = null
            activeAppKey = selected
            settings.lastAppName = selected
            viewModel.updateIsModifyingProjectFlag(true)
            viewModel.onProjectNameSelected(selected)
            scrollController.hideKeyboard()
            appNameAutocomplete.clearFocus()
        }

        appNameAutocomplete.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && !isProgrammaticSyncProvider()) {
                confirmNewAppNameIfNeeded {}
            }
        }

        appDescriptionInput.addTextChangedListener(textWatcher { text ->
            val kind = BrowserAiBridge.detectPastedContentKind(text)
            if (kind == BrowserAiBridge.PastedContentKind.ERROR_FIX || kind == BrowserAiBridge.PastedContentKind.APP_CODE) {
                promptMoveFromWrongFieldToPaste(sourceField = "App Description", pastedText = text, kind = kind) {
                    setDescriptionInActiveSlot(settings.getVersionState(activeAppKey, activeVersionKey).description)
                }
                return@textWatcher
            }
            settings.setVersionDescription(activeAppKey, activeVersionKey, text)
            onRefreshActionState()
        })

        etPastedResponse.addTextChangedListener(textWatcher { text ->
            val kind = BrowserAiBridge.detectPastedContentKind(text)
            if (kind == BrowserAiBridge.PastedContentKind.OWN_PROMPT) {
                promptClearPastedOwnPrompt()
                return@textWatcher
            }
            if (kind == BrowserAiBridge.PastedContentKind.COMPILER_ERROR) {
                promptMoveCompilerErrorToErrorBox(text)
                return@textWatcher
            }
            settings.setVersionPastedResponse(activeAppKey, activeVersionKey, text)
            onRefreshActionState()
        })
        etPastedResponse.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) spotlightProvider().apply(SpotlightStep.PASTE_OUTPUT, autoScroll = false)
        }

        etErrorOutput.addTextChangedListener(textWatcher { text ->
            val kind = BrowserAiBridge.detectPastedContentKind(text)
            if (kind == BrowserAiBridge.PastedContentKind.ERROR_FIX || kind == BrowserAiBridge.PastedContentKind.APP_CODE) {
                promptMoveFromWrongFieldToPaste(sourceField = "Error Box", pastedText = text, kind = kind) {
                    setErrorTextInActiveSlot(settings.getVersionState(activeAppKey, activeVersionKey).errorText)
                }
                return@textWatcher
            }
            if (text.isBlank()) {
                settings.clearVersionError(activeAppKey, activeVersionKey)
            } else {
                settings.setVersionError(activeAppKey, activeVersionKey, text)
            }
            onRefreshActionState()
        })
    }

    private fun promptMoveFromWrongFieldToPaste(
        sourceField: String,
        pastedText: String,
        kind: BrowserAiBridge.PastedContentKind,
        onRestoreSourceField: () -> Unit
    ) {
        if (isWrongFieldDialogShowing) return
        isWrongFieldDialogShowing = true

        val label = if (kind == BrowserAiBridge.PastedContentKind.ERROR_FIX) "an AI Error Fix" else "AI-generated App Code"
        MaterialAlertDialogBuilder(context)
            .setTitle("Wrong Text Field")
            .setMessage(
                "You pasted $label into the '$sourceField' box.\n\n" +
                        "It belongs in the 'Paste AI Code & Error Fixes' box below. Move it there automatically?"
            )
            .setPositiveButton("Move to Paste Box") { _, _ ->
                isWrongFieldDialogShowing = false
                onRestoreSourceField()
                setPastedResponseInActiveSlot(pastedText)
                spotlightProvider().apply(SpotlightStep.PASTE_OUTPUT, autoScroll = true)
                onRefreshActionState()
            }
            .setNegativeButton("Keep Here") { _, _ ->
                isWrongFieldDialogShowing = false
            }
            .setOnCancelListener { isWrongFieldDialogShowing = false }
            .show()
    }

    private fun promptMoveCompilerErrorToErrorBox(errorText: String) {
        if (isWrongFieldDialogShowing) return
        isWrongFieldDialogShowing = true

        MaterialAlertDialogBuilder(context)
            .setTitle("Wrong Text Field")
            .setMessage(
                "That looks like a compiler/crash error rather than AI code.\n\n" +
                        "Move it to the Error Box so you can send it to your AI model to fix?"
            )
            .setPositiveButton("Move to Error Box") { _, _ ->
                isWrongFieldDialogShowing = false
                setPastedResponseInActiveSlot("")
                setErrorTextInActiveSlot(errorText)
                spotlightProvider().apply(SpotlightStep.FIX_ERROR, autoScroll = true)
                onRefreshActionState()
            }
            .setNegativeButton("Keep Here") { _, _ ->
                isWrongFieldDialogShowing = false
            }
            .setOnCancelListener { isWrongFieldDialogShowing = false }
            .show()
    }

    private fun promptClearPastedOwnPrompt() {
        if (isWrongFieldDialogShowing) return
        isWrongFieldDialogShowing = true

        MaterialAlertDialogBuilder(context)
            .setTitle("That's AppCoder's Prompt")
            .setMessage(
                "You pasted the prompt AppCoder generated instead of the AI's reply.\n\n" +
                        "Clear this box, then copy and paste the AI's generated code response instead."
            )
            .setPositiveButton("Clear Box") { _, _ ->
                isWrongFieldDialogShowing = false
                setPastedResponseInActiveSlot("")
            }
            .setNegativeButton("Keep") { _, _ ->
                isWrongFieldDialogShowing = false
            }
            .setOnCancelListener { isWrongFieldDialogShowing = false }
            .show()
    }

    private fun textWatcher(onUserEdit: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            if (!isProgrammaticSyncProvider()) {
                onUserEdit(s?.toString().orEmpty())
            }
        }
    }

    fun restoreLastOpenedApp() {
        if (restoreExternalChatHandoffIfActive()) return

        val lastApp = settings.lastAppName
        setProgrammaticSync(true)
        if (lastApp.isNotBlank()) appNameAutocomplete.setText(lastApp)
        setProgrammaticSync(false)

        activeAppKey = lastApp
        val savedBase = settings.getDraftBaseVersion(lastApp)
        val lastVer = settings.getLastSelectedVersion(lastApp)

        when {
            lastApp.isNotBlank() && settings.hasTempFailedVersion(lastApp) -> {
                isInModificationDraftMode = false
                draftBaseVersionKey = null
                loadVersionSlot(lastApp, VERSION_TEMP_FAILED)
            }
            lastApp.isNotBlank() && !savedBase.isNullOrBlank() && settings.hasDraftContent(lastApp) -> {
                isInModificationDraftMode = true
                draftBaseVersionKey = savedBase
                loadVersionSlot(lastApp, VERSION_DRAFT)
            }
            lastApp.isNotBlank() && !lastVer.isNullOrBlank() -> {
                isInModificationDraftMode = false
                draftBaseVersionKey = null
                loadVersionSlot(lastApp, lastVer)
            }
            else -> {
                isInModificationDraftMode = false
                draftBaseVersionKey = null
                loadVersionSlot(lastApp, VERSION_DRAFT)
            }
        }
    }

    /**
     * Restores the exact app, version slot (including modification `_draft` + base version),
     * and Paste Output screen whenever an external LLM chat handoff is still active.
     */
    fun restoreExternalChatHandoffIfActive(): Boolean {
        val handoff = settings.getPendingExternalChatHandoff() ?: return false
        val appName = handoff.appName
        val verKey = handoff.versionKey.ifBlank { VERSION_DRAFT }
        val (shouldBeDraft, resolvedBase) =
            com.itsaky.androidide.appcoder.handoff.ExternalChatHandoffPolicy.resolveModificationDraft(
                state = handoff,
                storedDraftBaseVersion = settings.getDraftBaseVersion(appName)
            )

        val alreadyInExactState = activeAppKey.equals(appName, ignoreCase = true) &&
                activeVersionKey == verKey &&
                isInModificationDraftMode == shouldBeDraft &&
                draftBaseVersionKey == resolvedBase &&
                spotlightProvider().currentStep == SpotlightStep.PASTE_OUTPUT

        if (alreadyInExactState) {
            viewModel.loadBatchStateFor(activeAppKey, activeVersionKey)
            onRefreshActionState()
            return true
        }

        setProgrammaticSync(true)
        appNameAutocomplete.setText(appName)
        setProgrammaticSync(false)

        activeAppKey = appName
        settings.lastAppName = appName

        val existsOnDisk = viewModel.projectsBaseDir?.let { File(it, appName).isDirectory } == true
        activeAppWasExisting = existsOnDisk
        if (existsOnDisk) {
            lastConfirmedExistingAppName = appName
        }
        viewModel.updateIsModifyingProjectFlag(existsOnDisk)

        isInModificationDraftMode = shouldBeDraft
        draftBaseVersionKey = resolvedBase
        if (shouldBeDraft && !resolvedBase.isNullOrBlank()) {
            settings.setDraftBaseVersion(appName, resolvedBase)
        }

        loadVersionSlot(
            appName = appName,
            versionKey = verKey,
            autoScroll = false,
            preferredSpotlight = SpotlightStep.PASTE_OUTPUT
        )
        if (existsOnDisk) {
            viewModel.onProjectNameSelected(appName)
        }
        return true
    }

    fun doesActiveProjectExistOnDisk(): Boolean {
        val name = appNameAutocomplete.text?.toString()?.trim().orEmpty()
        if (name.isBlank()) return false
        val baseDir = viewModel.projectsBaseDir ?: return false
        val dir = File(baseDir, name)
        return dir.exists() && dir.isDirectory
    }

    private fun clearVersionsUiImmediately() {
        currentVersionOptions = emptyList()
        setProgrammaticSync(true)
        appVersionSpinner.adapter = null
        setProgrammaticSync(false)
        appVersionLayout.visibility = View.GONE
        btnStartModifyVersion.visibility = View.GONE
        btnShareVersionApk.visibility = View.GONE
    }

    fun selectExistingProject(selected: String) {
        val clean = selected.trim()
        if (clean.isBlank()) return
        settings.clearExternalChatHandoff(activeAppKey, activeVersionKey)
        setProgrammaticSync(true)
        appNameAutocomplete.setText(clean)
        setProgrammaticSync(false)
        activeAppWasExisting = true
        lastConfirmedExistingAppName = clean
        isInModificationDraftMode = false
        draftBaseVersionKey = null
        activeAppKey = clean
        settings.lastAppName = clean
        viewModel.updateIsModifyingProjectFlag(true)
        viewModel.onProjectNameSelected(clean)
        scrollController.hideKeyboard()
        appNameAutocomplete.clearFocus()
    }

    fun refreshExistingProjectsDropdown() {
        val baseDir = viewModel.projectsBaseDir ?: return
        val names = ProjectCatalog.listProjects(
            projectsBaseDir = baseDir,
            hasTempFailed = { settings.hasTempFailedVersion(it) },
            sortOrder = settings.projectSortOrder
        ).map { it.name }

        appNameAutocomplete.setAdapter(ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, names))

        val currentName = appNameAutocomplete.text?.toString()?.trim().orEmpty()
        if (currentName.isNotBlank()) {
            val matched = names.firstOrNull { it.equals(currentName, ignoreCase = true) }
            activeAppWasExisting = matched != null
            if (matched != null) lastConfirmedExistingAppName = matched
            viewModel.updateIsModifyingProjectFlag(matched != null)
            if (matched != null) viewModel.onProjectNameSelected(matched) else viewModel.onProjectNameClearedOrNew()
        }
    }

    fun onExistingProjectNamesUpdated(names: List<String>) {
        appNameAutocomplete.setAdapter(ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, names))
        val currentName = appNameAutocomplete.text?.toString().orEmpty()
        if (currentName.isNotBlank()) {
            evaluateEnteredProjectName(currentName, fromProjectListRefresh = true)
        }
    }

    fun onProjectVersionsUpdated(options: List<FileEditorViewModel.VersionOption>) {
        if (!activeAppWasExisting || activeAppKey.isBlank()) {
            clearVersionsUiImmediately()
            return
        }
        currentVersionOptions = options
        appVersionLayout.visibility = if (options.isNotEmpty()) View.VISIBLE else View.GONE
        appVersionSpinner.isEnabled = (viewModel.isLoading.value != true) && options.isNotEmpty()

        setProgrammaticSync(true)
        appVersionSpinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, options).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        if (options.isNotEmpty()) {
            val preferredKey = when {
                isInModificationDraftMode && !draftBaseVersionKey.isNullOrBlank() -> draftBaseVersionKey!!
                settings.hasTempFailedVersion(activeAppKey) -> VERSION_TEMP_FAILED
                else -> settings.getLastSelectedVersion(activeAppKey)
                    ?.takeIf { saved -> options.any { it.key == saved } }
                    ?: options.first().key
            }
            val idx = options.indexOfFirst { it.key == preferredKey }.coerceAtLeast(0)
            appVersionSpinner.setSelection(idx, false)
            setProgrammaticSync(false)

            val chosenKey = options[idx].key
            val stayingOnPaste = spotlightProvider().currentStep == SpotlightStep.PASTE_OUTPUT ||
                    settings.isAwaitingCodePaste(activeAppKey, activeVersionKey) ||
                    settings.isAwaitingErrorFix(activeAppKey, activeVersionKey)

            if (isInModificationDraftMode || stayingOnPaste) {
                updateModificationBannerAndHints()
                onRefreshActionState()
            } else if (chosenKey == activeVersionKey) {
                val latestErr = settings.getVersionState(activeAppKey, chosenKey).errorText
                if (etErrorOutput.text?.toString().orEmpty() != latestErr) {
                    setProgrammaticSync(true)
                    etErrorOutput.setText(latestErr)
                    setProgrammaticSync(false)
                }
                updateModificationBannerAndHints()
                onRefreshActionState()
            } else {
                loadVersionSlot(activeAppKey, chosenKey)
            }
        } else {
            setProgrammaticSync(false)
            val stayingOnPaste = spotlightProvider().currentStep == SpotlightStep.PASTE_OUTPUT ||
                    settings.isAwaitingCodePaste(activeAppKey, activeVersionKey) ||
                    settings.isAwaitingErrorFix(activeAppKey, activeVersionKey)

            if (!isInModificationDraftMode && !stayingOnPaste) {
                if (activeVersionKey == VERSION_DRAFT) {
                    updateModificationBannerAndHints()
                    onRefreshActionState()
                } else {
                    loadVersionSlot(activeAppKey, VERSION_DRAFT)
                }
            }
        }
    }

    fun setProcessingEnabled(enabled: Boolean) {
        appNameAutocomplete.isEnabled = enabled
        appVersionSpinner.isEnabled = enabled && appVersionLayout.visibility == View.VISIBLE
        btnStartModifyVersion.isEnabled = enabled
        btnShareVersionApk.isEnabled = enabled
    }

    fun loadVersionSlot(
        appName: String,
        versionKey: String,
        autoScroll: Boolean = false,
        preferredSpotlight: SpotlightStep? = null
    ) {
        activeAppKey = appName.trim()
        activeVersionKey = versionKey
        settings.lastAppName = activeAppKey
        if (activeAppKey.isNotBlank()) {
            settings.setLastSelectedVersion(activeAppKey, versionKey)
        }

        val state = if (activeAppKey.isNotBlank()) {
            settings.getVersionState(activeAppKey, versionKey)
        } else {
            VersionTextState()
        }

        setProgrammaticSync(true)
        appDescriptionInput.setText(state.description)
        etPastedResponse.setText(state.pastedResponse)
        etErrorOutput.setText(state.errorText)
        setProgrammaticSync(false)

        viewModel.loadBatchStateFor(activeAppKey, activeVersionKey)
        val hasPendingBatch = settings.getBatchState(activeAppKey, activeVersionKey) != null

        updateModificationBannerAndHints()

        val hasError = state.errorText.isNotBlank()
        val awaitingPaste = settings.isAwaitingCodePaste(activeAppKey, activeVersionKey) ||
                settings.isAwaitingErrorFix(activeAppKey, activeVersionKey)
        val step = preferredSpotlight ?: when {
            hasPendingBatch || awaitingPaste -> SpotlightStep.PASTE_OUTPUT
            hasError && versionKey == VERSION_TEMP_FAILED -> SpotlightStep.FIX_ERROR
            isInModificationDraftMode -> SpotlightStep.WRITE_PROMPT
            else -> SpotlightStep.PROJECT_HUB
        }
        spotlightProvider().apply(step, autoScroll)
        onRefreshActionState()
    }

    fun enterModificationDraftMode(
        baseVersionKey: String,
        focusInput: Boolean = true,
        showModifyHint: Boolean = true
    ) {
        isInModificationDraftMode = true
        draftBaseVersionKey = baseVersionKey
        settings.setDraftBaseVersion(activeAppKey, baseVersionKey)

        loadVersionSlot(activeAppKey, VERSION_DRAFT, autoScroll = true, preferredSpotlight = SpotlightStep.WRITE_PROMPT)

        if (showModifyHint) {
            AppCoderHintDialog.showIfEnabled(
                context = context,
                settings = settings,
                key = HintKey.MODIFY_VERSION,
                title = "Modifying $baseVersionKey",
                message = "The input fields were intentionally cleared for your new changes—your working $baseVersionKey stays safely saved in the Version dropdown.\n\n" +
                        "1. Describe only what you want to add or change.\n" +
                        "2. Tap the bottom button to generate the updated version."
            )
        }

        if (focusInput) {
            appDescriptionInput.requestFocus()
            appDescriptionInput.post {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(appDescriptionInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    fun enterLatestWorkingModificationDraft(
        focusInput: Boolean = true,
        showModifyHint: Boolean = true
    ): Boolean {
        val latestWorking = currentVersionOptions.firstOrNull { !it.isTempFailed }?.key ?: return false
        enterModificationDraftMode(latestWorking, focusInput, showModifyHint)
        return true
    }


    fun exitModificationDraftMode() {
        val returnVersion = draftBaseVersionKey
            ?: currentVersionOptions.firstOrNull()?.key
            ?: VERSION_DRAFT
        settings.clearExternalChatHandoff(activeAppKey, VERSION_DRAFT)
        isInModificationDraftMode = false
        draftBaseVersionKey = null
        settings.setDraftBaseVersion(activeAppKey, null)
        loadVersionSlot(activeAppKey, returnVersion, autoScroll = true, preferredSpotlight = SpotlightStep.PROJECT_HUB)
    }

    fun setDraftState(inDraft: Boolean, baseKey: String?) {
        isInModificationDraftMode = inDraft
        draftBaseVersionKey = baseKey
    }

    fun setPendingRuntimeLogcat(logcatContext: String?) {
        pendingRuntimeLogcatContext = logcatContext
    }

    fun getResolvedAppName(): String {
        val name = appNameAutocomplete.text?.toString()?.trim().orEmpty()
        return if (name.isBlank()) {
            setProgrammaticSync(true)
            appNameAutocomplete.setText("TetrisGame")
            setProgrammaticSync(false)
            activeAppKey = "TetrisGame"
            settings.lastAppName = "TetrisGame"
            "TetrisGame"
        } else name
    }

    fun hasDescriptionText(): Boolean =
        appDescriptionInput.text?.toString()?.isNotBlank() == true

    fun hasPastedResponseText(): Boolean =
        etPastedResponse.text?.toString()?.isNotBlank() == true

    fun hasErrorText(): Boolean =
        etErrorOutput.text?.toString()?.isNotBlank() == true

    fun getResolvedDescription(): String {
        var effective = appDescriptionInput.text?.toString()?.trim().orEmpty()
        pendingRuntimeLogcatContext?.let { extraLogs ->
            if (effective.isNotBlank() && !effective.contains("RUNTIME LOGCAT")) effective += extraLogs
            pendingRuntimeLogcatContext = null
        }
        return effective
    }

    fun getEffectiveBaseVersionForWorkflow(): String? {
        if (viewModel.isModifyingProject.value != true) return null
        if (isInModificationDraftMode) return draftBaseVersionKey
        val selected = appVersionSpinner.selectedItem as? FileEditorViewModel.VersionOption ?: return null
        return if (selected.key.startsWith("_v")) selected.key else null
    }

    fun setAppNameFromExternal(name: String, markExisting: Boolean = false) {
        val trimmed = name.trim()
        setProgrammaticSync(true)
        appNameAutocomplete.setText(trimmed)
        setProgrammaticSync(false)
        activeAppKey = trimmed
        settings.lastAppName = trimmed
        if (markExisting) {
            activeAppWasExisting = true
            lastConfirmedExistingAppName = trimmed
        }
    }

    fun setErrorTextInActiveSlot(errorText: String) {
        setProgrammaticSync(true)
        etErrorOutput.setText(errorText)
        settings.setVersionError(activeAppKey, activeVersionKey, errorText)
        setProgrammaticSync(false)
        onRefreshActionState()
    }

    fun setPastedResponseInActiveSlot(text: String) {
        setProgrammaticSync(true)
        etPastedResponse.setText(text)
        settings.setVersionPastedResponse(activeAppKey, activeVersionKey, text)
        setProgrammaticSync(false)
        onRefreshActionState()
    }

    fun setDescriptionInActiveSlot(text: String) {
        setProgrammaticSync(true)
        appDescriptionInput.setText(text)
        settings.setVersionDescription(activeAppKey, activeVersionKey, text)
        setProgrammaticSync(false)
        onRefreshActionState()
    }

    fun confirmNewAppNameIfNeeded(onReady: () -> Unit) {
        val oldName = lastConfirmedExistingAppName
        val typedName = appNameAutocomplete.text?.toString()?.trim().orEmpty()
        val existingList = viewModel.existingProjectNames.value ?: emptyList()
        val matchesExisting = existingList.any { it.equals(typedName, ignoreCase = true) }

        if (oldName.isNullOrBlank() || typedName.isBlank() || typedName.equals(oldName, ignoreCase = true) || matchesExisting) {
            onReady()
            return
        }
        if (isRenameOrNewDialogShowing) return
        isRenameOrNewDialogShowing = true

        MaterialAlertDialogBuilder(context)
            .setTitle("New App Name: '$typedName'")
            .setMessage("You were working on '$oldName'. Create a new app named '$typedName', or rename '$oldName' to '$typedName'?")
            .setPositiveButton("Create New App") { _, _ ->
                isRenameOrNewDialogShowing = false
                lastConfirmedExistingAppName = null
                activeAppWasExisting = false
                isInModificationDraftMode = false
                draftBaseVersionKey = null
                settings.clearVersionState(typedName, VERSION_DRAFT)
                viewModel.clearBrowserBatchState(typedName, VERSION_DRAFT)
                clearVersionsUiImmediately()
                viewModel.updateIsModifyingProjectFlag(false)
                viewModel.onProjectNameClearedOrNew()
                loadVersionSlot(typedName, VERSION_DRAFT)
                onReady()
            }
            .setNeutralButton("Rename '$oldName'") { _, _ ->
                isRenameOrNewDialogShowing = false
                viewModel.renameExistingProject(oldName, typedName) { success, err ->
                    if (success) {
                        lastConfirmedExistingAppName = typedName
                        activeAppKey = typedName
                        activeAppWasExisting = true
                        refreshExistingProjectsDropdown()
                        onShowBanner("App Renamed", "'$oldName' was renamed to '$typedName'.")
                        onReady()
                    } else {
                        revertAppNameTo(oldName)
                        Toast.makeText(context, err ?: "Rename failed.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                isRenameOrNewDialogShowing = false
                revertAppNameTo(oldName)
            }
            .setOnCancelListener {
                isRenameOrNewDialogShowing = false
                revertAppNameTo(oldName)
            }
            .show()
    }

    private fun revertAppNameTo(originalName: String) {
        setProgrammaticSync(true)
        appNameAutocomplete.setText(originalName)
        appNameAutocomplete.setSelection(originalName.length)
        setProgrammaticSync(false)
        activeAppKey = originalName
        activeAppWasExisting = true
        lastConfirmedExistingAppName = originalName
        settings.lastAppName = originalName
        viewModel.updateIsModifyingProjectFlag(true)
        viewModel.onProjectNameSelected(originalName)
    }

    private fun evaluateEnteredProjectName(rawName: String, fromProjectListRefresh: Boolean = false) {
        val enteredName = rawName.trim()
        val existingList = viewModel.existingProjectNames.value ?: emptyList()
        val matchedName = existingList.firstOrNull { it.equals(enteredName, ignoreCase = true) }

        if (matchedName != null) {
            val changedApp = !matchedName.equals(activeAppKey, ignoreCase = true)
            viewModel.updateIsModifyingProjectFlag(true)
            activeAppKey = matchedName
            activeAppWasExisting = true
            lastConfirmedExistingAppName = matchedName
            settings.lastAppName = matchedName
            if (changedApp) {
                isInModificationDraftMode = false
                draftBaseVersionKey = null
            }
            viewModel.onProjectNameSelected(matchedName)
            return
        }

        // Ignore transient empty/incomplete async refreshes for the currently active project
        if (fromProjectListRefresh &&
            enteredName.equals(activeAppKey, ignoreCase = true) &&
            (existingList.isEmpty() || doesActiveProjectExistOnDisk())
        ) {
            return
        }

        viewModel.updateIsModifyingProjectFlag(false)
        activeAppWasExisting = false
        clearVersionsUiImmediately()
        viewModel.onProjectNameClearedOrNew()
        isInModificationDraftMode = false
        draftBaseVersionKey = null
        if (!enteredName.equals(activeAppKey, ignoreCase = true)) {
            loadVersionSlot(enteredName, VERSION_DRAFT)
        }
    }

    private fun updateModificationBannerAndHints() {
        if (isInModificationDraftMode && !draftBaseVersionKey.isNullOrBlank()) {
            modificationDraftBanner.visibility = View.VISIBLE
            tvModificationDraftTitle.text = "✨ Modifying $activeAppKey (from $draftBaseVersionKey) — enter new changes below"
            btnStartModifyVersion.visibility = View.GONE
            btnShareVersionApk.visibility = View.GONE
            appDescriptionLayout.hint = "What do you want to change or add to $draftBaseVersionKey?"
            appDescriptionInput.hint = "Example: Add a high-score screen and sound toggle..."
        } else {
            modificationDraftBanner.visibility = View.GONE
            val isVerifiedVersion = activeVersionKey.startsWith("_v")
            btnStartModifyVersion.visibility = if (isVerifiedVersion) View.VISIBLE else View.GONE
            btnStartModifyVersion.text = if (isVerifiedVersion) "✨ Modify $activeVersionKey" else "✨ Modify"
            btnShareVersionApk.visibility = if (isVerifiedVersion) View.VISIBLE else View.GONE
            val hasCachedApk = isVerifiedVersion &&
                    ApkShareHelper.getCachedShareableApk(viewModel.projectsBaseDir, activeAppKey, activeVersionKey) != null
            btnShareVersionApk.text = if (hasCachedApk) "📤 Share $activeVersionKey APK" else "📤 Export $activeVersionKey APK"
            appDescriptionLayout.hint = when {
                activeVersionKey == VERSION_TEMP_FAILED -> "Prompt that produced this failed build (editable)"
                activeVersionKey.startsWith("_v") -> "Saved prompt for $activeVersionKey (tap '✨ Modify' for new changes)"
                else -> "Describe the new app you want to build"
            }
            appDescriptionInput.hint = FileEditorActivity.DEFAULT_TETRIS_DESCRIPTION
        }
    }
}