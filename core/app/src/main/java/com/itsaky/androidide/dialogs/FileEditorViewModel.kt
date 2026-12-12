package com.itsaky.androidide.dialogs

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.itsaky.androidide.dialogs.GeminiHelper.Companion.DEFAULT_GEMINI_MODEL
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.BatchSizePreset
import com.itsaky.androidide.dialogs.ai.BrowserAiBridge
import com.itsaky.androidide.dialogs.ai.PersistedBatchState
import com.itsaky.androidide.utils.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class FileEditorViewModel(application: Application) : AndroidViewModel(application), ViewModelFileEditorBridge {

    data class VersionOption(
        val key: String,        // "_temp_failed", "_v3", "_v2", ...
        val label: String,      // "⚠️ Failed Build (Temporary)", "_v3 (Latest working)", ...
        val isTempFailed: Boolean = false
    ) {
        override fun toString(): String = label
    }

    data class BrowserBatchState(
        val appName: String,
        val versionKey: String,
        val completedBatches: Int,
        val nextBatchNumber: Int,
        val appliedFilesSoFar: List<String>,
        val remainingFiles: List<String>,
        val batchOutputs: List<String> = emptyList()
    )

    companion object {
        private const val TAG = "FileEditorViewModel"
        private const val PREFS_NAME = AppCoderSettingsStore.PREFS_NAME
    }

    val settingsStore = AppCoderSettingsStore(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _workflowState = MutableLiveData(AiWorkflowState.IDLE)
    val workflowState: LiveData<AiWorkflowState> = _workflowState

    private val _logOutput = MutableLiveData(StringBuilder())
    private val _logOutputString = MutableLiveData<String>()
    val logOutputText: LiveData<String> = _logOutputString

    private val _aiConclusion = MutableLiveData<String?>()
    val aiConclusion: LiveData<String?> = _aiConclusion

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _isModifyingProject = MutableLiveData(false)
    val isModifyingProject: LiveData<Boolean> = _isModifyingProject

    private val _currentProjectDirVM = MutableLiveData<File?>()
    val currentProjectDirVM: LiveData<File?> = _currentProjectDirVM

    private val _statusText = MutableLiveData("Ready")
    val statusText: LiveData<String> = _statusText

    private val _actionButtonsVisible = MutableLiveData(false)
    val actionButtonsVisible: LiveData<Boolean> = _actionButtonsVisible

    private val _uiErrorEvent = MutableLiveData<String?>()
    val uiErrorEvent: LiveData<String?> = _uiErrorEvent

    private val _existingProjectNames = MutableLiveData<List<String>>(emptyList())
    val existingProjectNames: LiveData<List<String>> = _existingProjectNames

    private val _projectVersions = MutableLiveData<List<VersionOption>>()
    val projectVersions: LiveData<List<VersionOption>> = _projectVersions

    private val _versionsUiVisible = MutableLiveData(false)
    val versionsUiVisible: LiveData<Boolean> = _versionsUiVisible

    private val _browserBatchState = MutableLiveData<BrowserBatchState?>(null)
    val browserBatchState: LiveData<BrowserBatchState?> = _browserBatchState

    private var _storedProvider: String = settingsStore.selectedApiProvider
    val storedProvider: String get() = _storedProvider

    private var _storedApiKey: String = settingsStore.getApiKeyForProvider(_storedProvider)
    val storedApiKey: String get() = _storedApiKey

    private var _storedModelId: String = settingsStore.getEffectiveApiModel(_storedProvider)
    val storedModelId: String get() = _storedModelId

    private var workflowJob: kotlinx.coroutines.Job? = null

    private val _dailyRequestCount = MutableLiveData<Pair<String, Int>>()
    val dailyRequestCount: LiveData<Pair<String, Int>> = _dailyRequestCount

    private val _downgradePromptEvent = MutableLiveData<DowngradeData?>()
    val downgradePromptEvent: LiveData<DowngradeData?> = _downgradePromptEvent

    private var storedAppName: String? = null

    fun clearDowngradeEvent() {
        _downgradePromptEvent.value = null
    }

    fun setDowngradeEnabled(enabled: Boolean) {
        settingsStore.autoDowngradeEnabled = enabled
        geminiHelper.allowDowngradePrompt = enabled
    }

    private var _projectOperationsHandler: ProjectOperationsHandler? = null

    var projectsBaseDir: File? = null
        set(value) {
            val resolved = value ?: Environment.PROJECTS_DIR
            field = resolved
            _projectOperationsHandler = ProjectOperationsHandler(
                projectsBaseDir = resolved,
                directLogAppender = { msg -> appendToLogBridge(msg) },
                directErrorHandler = { message, e -> handleErrorBridge(message, e) },
                bridge = this
            )
            loadExistingProjectNames()
        }

    private val projectOperationsHandler: ProjectOperationsHandler
        get() {
            if (_projectOperationsHandler == null) {
                val resolved = projectsBaseDir ?: Environment.PROJECTS_DIR
                projectsBaseDir = resolved
            }
            return _projectOperationsHandler!!
        }

    override var currentProjectDirBridge: File?
        get() = _currentProjectDirVM.value
        set(value) { _currentProjectDirVM.postValue(value) }

    override val isModifyingExistingProjectBridge: Boolean
        get() = _isModifyingProject.value ?: false

    override fun updateStateBridge(newState: AiWorkflowState) {
        updateViewModelState(newState)
    }

    override fun appendToLogBridge(text: String) {
        appendToViewModelLog(text)
    }

    override fun displayAiConclusionBridge(conclusion: String?) {
        _aiConclusion.postValue(conclusion)
        AiSessionLogStore.updateConclusion(conclusion)
    }

    override fun handleErrorBridge(message: String, e: Exception?) {
        handleViewModelError(message, e)
    }

    override fun runOnUiThreadBridge(block: () -> Unit) {
        runOnMainThread(block)
    }

    override fun getContextBridge(): Context {
        return getApplication<Application>().applicationContext
    }

    override fun onTemplateProjectCreatedBridge(projectDir: File, appName: String, appDescription: String) {
        runOnMainThread {
            _currentProjectDirVM.value = projectDir
            loadExistingProjectNames()
            appendToViewModelLog("✅ Base project template created (via bridge): ${projectDir.absolutePath}\n")
            if (currentApiKeyForWorkflow.isNotBlank()) {
                geminiWorkflowCoordinator.startModificationFlow(
                    appName = appName,
                    appDescription = appDescription,
                    projectDir = projectDir,
                    autoBuild = true,
                    autoRun = true
                )
            } else {
                handleViewModelError("API Key not available when trying to start modification flow after template creation.", null)
            }
        }
    }

    override fun triggerBuildBridge(projectDir: File, runAfterBuild: Boolean) {
        runOnMainThread {
            try {
                BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)

                val staticCheck = com.itsaky.androidide.dialogs.ai.PreBuildStaticValidator.validate(projectDir)
                if (!staticCheck.isValid) {
                    val report = staticCheck.formatErrorReport()
                    val baseName = projectDir.name.substringBeforeLast("_v")
                    settingsStore.markTempFailedVersion(baseName, report)
                    handleViewModelError(report, null)
                    return@runOnMainThread
                }

                AppVersionStore.registerPendingBuild(projectDir)
                com.itsaky.androidide.projects.IProjectManager.getInstance().openProject(projectDir)

                val appCtx = getApplication<Application>().applicationContext
                val intent = android.content.Intent(
                    appCtx,
                    com.itsaky.androidide.activities.editor.EditorActivityKt::class.java
                ).apply {
                    putExtra(com.itsaky.androidide.activities.editor.EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, true)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                appCtx.startActivity(intent)
                appendToViewModelLog("🛠️ Auto-build started for '${projectDir.name}'. A version is saved only after it builds and installs successfully.\n")
            } catch (e: Exception) {
                handleViewModelError("Failed to trigger build: ${e.message}", e)
            }
        }
    }

    private val geminiHelper: GeminiHelper by lazy {
        GeminiHelper(
            apiKeyProvider = { _storedApiKey },
            errorHandlerCallback = { message, e -> handleViewModelError(message, e) },
            uiThreadExecutor = { block -> runOnMainThread(block) },
            onDowngradeSuggested = { data ->
                _downgradePromptEvent.postValue(data)
            },
            onRequestFired = { modelName ->
                incrementRequestCount(modelName)
            }
        ).apply {
            allowDowngradePrompt = settingsStore.autoDowngradeEnabled
            retryLogger = { retryMsg ->
                appendToViewModelLog(retryMsg)
                _statusText.postValue(retryMsg.trim())
            }
        }
    }

    private val geminiWorkflowCoordinator: GeminiWorkflowCoordinator by lazy {
        GeminiWorkflowCoordinator(
            geminiHelper = geminiHelper,
            directLogAppender = { msg -> appendToLogBridge(msg) },
            bridge = this,
            batchPresetProvider = { settingsStore.batchSizePreset },
            onBatchPresetSteppedDown = { newPreset ->
                settingsStore.batchSizePreset = newPreset
                appendToViewModelLog("📉 Batch Size automatically lowered to '${newPreset.shortLabel}' to avoid timeouts.\n")
            }
        )
    }

    private var currentApiKeyForWorkflow: String = ""

    init {
        ProjectFileUtils.isDevBuildEnabled = settingsStore.devBuildEnabled
        loadDailyRequestCount()
        geminiHelper.setProvider(_storedProvider)
        geminiHelper.setModel(_storedModelId)
    }

    private fun loadDailyRequestCount(modelId: String = storedModelId) {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        val count = prefs.getInt("req_${today}_$modelId", 0)
        _dailyRequestCount.postValue(Pair(modelId, count))
    }

    private fun incrementRequestCount(modelId: String) {
        runOnMainThread {
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
            val key = "req_${today}_$modelId"
            var count = prefs.getInt(key, 0)
            count++
            prefs.edit().putInt(key, count).apply()
            _dailyRequestCount.value = Pair(modelId, count)
        }
    }

    fun refreshExistingProjects() {
        loadExistingProjectNames()
    }

    private fun loadExistingProjectNames() {
        val baseDir = projectsBaseDir ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val names = BaseDirProjectScanner.listNames(baseDir)
            _existingProjectNames.postValue(names)
        }
    }

    private object BaseDirProjectScanner {
        fun listNames(baseDir: File): List<String> {
            return baseDir.listFiles { file -> file.isDirectory && !file.name.startsWith(".") }
                ?.map { it.name.substringBeforeLast("_v") }
                ?.filter { it.isNotBlank() }
                ?.distinct()
                ?.sorted()
                ?: emptyList()
        }
    }

    fun onProjectNameSelected(appName: String) {
        storedAppName = appName
        viewModelScope.launch(Dispatchers.IO) {
            val versions = projectOperationsHandler.findProjectVersions(appName)
            val hasTempFailed = settingsStore.hasTempFailedVersion(appName)
            withContext(Dispatchers.Main) {
                val options = mutableListOf<VersionOption>()
                if (hasTempFailed) {
                    options.add(
                        VersionOption(
                            key = AppCoderSettingsStore.VERSION_TEMP_FAILED,
                            label = "⚠️ Failed Build (Temporary)",
                            isTempFailed = true
                        )
                    )
                }
                if (versions.isNotEmpty()) {
                    val latestVersion = versions.last()
                    versions.reversed().forEach { v ->
                        val label = if (v == latestVersion) "_v$v (Latest working)" else "_v$v"
                        options.add(VersionOption(key = "_v$v", label = label, isTempFailed = false))
                    }
                }
                _projectVersions.value = options
                _versionsUiVisible.value = options.isNotEmpty()
            }
        }
    }

    fun overrideTempFailedWithVersion(appName: String, targetVersionKey: String, onDone: () -> Unit = {}) {
        settingsStore.clearTempFailedVersion(appName)
        settingsStore.setLastSelectedVersion(appName, targetVersionKey)
        viewModelScope.launch(Dispatchers.IO) {
            if (targetVersionKey.startsWith("_v")) {
                val allVersions = projectOperationsHandler.findProjectVersions(appName)
                val latest = allVersions.lastOrNull()
                val targetNum = targetVersionKey.substringAfter("_v")
                val shouldBranch = latest != null && targetNum != latest
                projectOperationsHandler.overwriteProjectWithVersion(
                    appName,
                    "${appName}${targetVersionKey}",
                    shouldBranch
                )
            }
            withContext(Dispatchers.Main) {
                onProjectNameSelected(appName)
                onDone()
            }
        }
    }

    fun onProjectNameClearedOrNew() {
        _versionsUiVisible.postValue(false)
    }

    fun getApiKeyForProvider(provider: String): String =
        settingsStore.getApiKeyForProvider(provider)

    fun setProvider(provider: String) {
        _storedProvider = provider
        _storedApiKey = settingsStore.getApiKeyForProvider(provider)
        settingsStore.selectedApiProvider = provider
        geminiHelper.setProvider(provider)
        val effectiveModel = settingsStore.getEffectiveApiModel(provider)
        _storedModelId = effectiveModel
        geminiHelper.setModel(effectiveModel)
        loadDailyRequestCount(effectiveModel)
    }

    fun saveProviderAndApiKey(provider: String, apiKey: String) {
        val trimmed = apiKey.trim()
        _storedProvider = provider
        _storedApiKey = trimmed
        settingsStore.selectedApiProvider = provider
        settingsStore.setApiKeyForProvider(provider, trimmed)
        geminiHelper.setProvider(provider)
    }

    fun saveApiKey(apiKey: String) {
        saveProviderAndApiKey(_storedProvider, apiKey)
    }

    fun saveSelectedModel(modelId: String, isCustom: Boolean = false) {
        val effective = modelId.trim().ifBlank { DEFAULT_GEMINI_MODEL }
        settingsStore.setActiveApiModel(_storedProvider, effective, isCustom)
        this._storedModelId = effective
        geminiHelper.setModel(effective)
        loadDailyRequestCount(effective)
    }

    fun updateIsModifyingProjectFlag(isModifying: Boolean) {
        if (_isModifyingProject.value != isModifying) {
            _isModifyingProject.postValue(isModifying)
        }
    }

    // =========================================================================
    // Browser Subscription Mode: Persistent Multi-Batch State, Prompt & Apply
    // =========================================================================

    fun loadBatchStateFor(appName: String, versionKey: String) {
        if (appName.isBlank()) {
            runOnMainThread { _browserBatchState.value = null }
            return
        }
        val persisted = settingsStore.getBatchState(appName, versionKey)
        val next = persisted?.let {
            BrowserBatchState(
                appName = appName,
                versionKey = versionKey,
                completedBatches = it.completedBatches,
                nextBatchNumber = it.nextBatchNumber,
                appliedFilesSoFar = it.appliedFilesSoFar,
                remainingFiles = it.remainingFiles,
                batchOutputs = it.batchOutputs
            )
        }
        runOnMainThread { _browserBatchState.value = next }
    }

    private fun persistAndPostBatchState(state: BrowserBatchState?) {
        if (state != null) {
            settingsStore.saveBatchState(
                state.appName,
                state.versionKey,
                PersistedBatchState(
                    completedBatches = state.completedBatches,
                    nextBatchNumber = state.nextBatchNumber,
                    appliedFilesSoFar = state.appliedFilesSoFar,
                    remainingFiles = state.remainingFiles,
                    batchOutputs = state.batchOutputs
                )
            )
        }
        _browserBatchState.postValue(state)
    }

    fun buildModelSwitchBatchPromptAsync(
        appDescription: String,
        onReady: (batchNumber: Int, prompt: String) -> Unit
    ) {
        val state = _browserBatchState.value ?: return
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }
        viewModelScope.launch(Dispatchers.IO) {
            val projectDir = File(projectsBaseDir!!, state.appName)
            val packageName = if (projectDir.exists()) {
                ProjectFileUtils.findCommonPackageName(projectDir, state.appName, emptyList())
            } else {
                projectOperationsHandler.createPackageName(state.appName)
            }
            val nextBatchNum = state.nextBatchNumber
            val prompt = BrowserAiBridge.buildModelSwitchBatchPrompt(
                appName = state.appName,
                appDescription = appDescription,
                batchNumber = nextBatchNum,
                appliedFilesSoFar = state.appliedFilesSoFar,
                remainingFiles = state.remainingFiles,
                packageName = packageName,
                projectDir = projectDir.takeIf { it.exists() },
                batchPreset = settingsStore.batchSizePreset
            )
            appendToViewModelLog(
                "\n=== [USER PROMPT / CONTENT SENT] Model-Switch Full-Context Batch #$nextBatchNum ===\n" +
                        prompt.take(3500) +
                        (if (prompt.length > 3500) "\n... (${prompt.length} chars total copied to clipboard)" else "") +
                        "\n=== [END USER PROMPT / CONTENT SENT] ===\n"
            )
            withContext(Dispatchers.Main) {
                onReady(nextBatchNum, prompt)
            }
        }
    }

    /**
     * Discards incomplete multi-batch progress AND reverts/removes the half-written files on disk.
     */
    fun discardIncompleteBatchesAndRevert(
        appName: String,
        versionKey: String,
        onDone: (revertedToVersion: String?) -> Unit
    ) {
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }
        clearBrowserBatchState(appName, versionKey)
        settingsStore.setVersionPastedResponse(appName, versionKey, "")

        viewModelScope.launch(Dispatchers.IO) {
            val versions = projectOperationsHandler.findProjectVersions(appName)
            val latestWorking = versions.lastOrNull()
            if (latestWorking != null) {
                projectOperationsHandler.overwriteProjectWithVersion(
                    appName,
                    "${appName}_v$latestWorking",
                    false
                )
            } else {
                val incompleteDir = File(projectsBaseDir!!, appName)
                if (incompleteDir.exists() && incompleteDir.isDirectory) {
                    incompleteDir.deleteRecursively()
                }
            }
            loadExistingProjectNames()
            withContext(Dispatchers.Main) {
                if (latestWorking != null) onProjectNameSelected(appName) else onProjectNameClearedOrNew()
                onDone(latestWorking?.let { "_v$it" })
            }
        }
    }

    fun activateManualBatchContinuation(appName: String, versionKey: String, defaultNextBatch: Int = 2) {
        val existing = _browserBatchState.value?.takeIf {
            it.appName.equals(appName, ignoreCase = true) && it.versionKey == versionKey
        }
        if (existing != null) return

        val projectDir = projectsBaseDir?.let { File(it, appName) }
        val existingFiles = if (projectDir != null && projectDir.exists()) {
            ProjectFileUtils.scanProjectFiles(projectDir)
        } else emptyList()

        persistAndPostBatchState(
            BrowserBatchState(
                appName = appName,
                versionKey = versionKey,
                completedBatches = (defaultNextBatch - 1).coerceAtLeast(1),
                nextBatchNumber = defaultNextBatch.coerceAtLeast(2),
                appliedFilesSoFar = existingFiles,
                remainingFiles = emptyList()
            )
        )
    }

    fun clearBrowserBatchState(appName: String? = null, versionKey: String? = null) {
        val targetApp = appName ?: _browserBatchState.value?.appName
        val targetVer = versionKey ?: _browserBatchState.value?.versionKey
        if (targetApp != null && !targetVer.isNullOrBlank()) {
            settingsStore.saveBatchState(targetApp, targetVer, null)
        }
        runOnMainThread { _browserBatchState.value = null }
    }

    fun buildBrowserPromptAsync(
        appName: String,
        versionKey: String,
        appDescription: String,
        errorContext: String? = null,
        onReady: (String) -> Unit
    ) {
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }
        clearBrowserBatchState(appName, versionKey)
        viewModelScope.launch(Dispatchers.IO) {
            val baseDir = projectsBaseDir!!
            val projectDir = File(baseDir, appName)
            val existingDir = projectDir.takeIf { it.exists() && it.isDirectory }
            val packageName = if (existingDir != null) {
                ProjectFileUtils.findCommonPackageName(existingDir, appName, emptyList())
            } else {
                projectOperationsHandler.createPackageName(appName)
            }

            val prompt = BrowserAiBridge.buildBrowserPrompt(
                appName = appName,
                appDescription = appDescription,
                packageName = packageName,
                existingProjectDir = existingDir,
                errorContext = errorContext,
                batchPreset = settingsStore.batchSizePreset
            )

            appendToViewModelLog(
                "\n=== [USER PROMPT / CONTENT SENT] Browser Subscription (${settingsStore.browserProvider.displayName}) ===\n" +
                        prompt.take(3500) +
                        (if (prompt.length > 3500) "\n... (${prompt.length} chars total copied to clipboard)" else "") +
                        "\n=== [END USER PROMPT / CONTENT SENT] ===\n"
            )

            withContext(Dispatchers.Main) {
                onReady(prompt)
            }
        }
    }

    fun buildNextBatchPromptAsync(onReady: (batchNumber: Int, prompt: String) -> Unit) {
        val state = _browserBatchState.value ?: return
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }
        viewModelScope.launch(Dispatchers.IO) {
            val projectDir = File(projectsBaseDir!!, state.appName)
            val packageName = if (projectDir.exists()) {
                ProjectFileUtils.findCommonPackageName(projectDir, state.appName, emptyList())
            } else {
                projectOperationsHandler.createPackageName(state.appName)
            }
            val nextBatchNum = state.nextBatchNumber
            val prompt = BrowserAiBridge.buildNextBatchPrompt(
                batchNumber = nextBatchNum,
                appliedFilesSoFar = state.appliedFilesSoFar,
                remainingFiles = state.remainingFiles,
                packageName = packageName,
                batchPreset = settingsStore.batchSizePreset
            )
            appendToViewModelLog(
                "\n=== [USER PROMPT / CONTENT SENT] Browser Batch #$nextBatchNum ===\n" +
                        prompt +
                        "\n=== [END USER PROMPT / CONTENT SENT] ===\n"
            )
            withContext(Dispatchers.Main) {
                onReady(nextBatchNum, prompt)
            }
        }
    }

    fun importUserAssetsAsync(
        appName: String,
        appDescription: String,
        uris: List<android.net.Uri>,
        targetDir: String = "app/src/main/res/drawable",
        onDone: (projectDir: File, savedFiles: List<File>) -> Unit
    ) {
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val projectDir = if (projectOperationsHandler.projectExists(appName)) {
                    File(projectsBaseDir!!, appName)
                } else {
                    projectOperationsHandler.createNewProjectFromTemplateSync(appName, appDescription)
                }
                val saved = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.importUserUrisToProject(
                    context = getApplication<Application>().applicationContext,
                    projectDir = projectDir,
                    uris = uris,
                    requestedTargetDir = targetDir
                )
                if (saved.isNotEmpty()) {
                    runCatching { File(projectDir, ".appcoder_needs_snapshot").writeText("assets") }
                    appendToViewModelLog("🖼 Imported ${saved.size} user asset(s) into $appName.\n")
                }
                loadExistingProjectNames()
                withContext(Dispatchers.Main) {
                    onDone(projectDir, saved)
                }
            } catch (e: Exception) {
                handleViewModelError("Failed to import selected assets: ${e.message}", e)
            }
        }
    }

    fun applyBrowserPastedResponse(
        appName: String,
        versionKey: String,
        appDescription: String,
        selectedVersion: String?,
        rawResponse: String,
        autoBuildAfterFinalBatch: Boolean = true,
        onBatchApplied: (batchNumber: Int, hasMore: Boolean, remainingFiles: List<String>) -> Unit = { _, _, _ -> },
        onUserAssetsRequested: (projectDir: File, request: com.itsaky.androidide.dialogs.ai.UserAssetRequest) -> Unit = { _, _ -> },
        onValidationFailure: (BrowserAiBridge.ParseResult.Failure) -> Unit
    ) {
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }

        when (val parsed = BrowserAiBridge.parseBrowserResponse(rawResponse, settingsStore.batchSizePreset)) {
            is BrowserAiBridge.ParseResult.Failure -> {
                settingsStore.setVersionError(appName, versionKey, "${parsed.userTitle}: ${parsed.userMessage}")
                appendToViewModelLog("❌ Browser Response Format Error: ${parsed.userMessage}\n")
                onValidationFailure(parsed)
                return
            }

            is BrowserAiBridge.ParseResult.Success -> {
                val mods = parsed.modifications
                val prevBatch = _browserBatchState.value?.takeIf {
                    it.appName.equals(appName, ignoreCase = true) && it.versionKey == versionKey
                }
                val thisBatchNumber = prevBatch?.nextBatchNumber ?: 1

                _isLoading.postValue(true)
                updateViewModelState(AiWorkflowState.GENERATING_CODE)
                if (thisBatchNumber == 1) {
                    AiSessionLogStore.startSession(appName, settingsStore.browserProvider.displayName)
                }
                appendToViewModelLog(
                    "\n=== [CONTENT RECEIVED / LLM RESULT] Browser Batch #$thisBatchNumber (${settingsStore.browserProvider.displayName}) ===\n" +
                            "Parsed ${mods.filesToWrite.size} file write(s), ${mods.filesToPatch.size} patch set(s), ${mods.filesToDelete.size} deletion(s), ${mods.assetsToDownload.size} download(s). hasMore=${mods.hasMore}\n" +
                            "=== [END CONTENT RECEIVED / LLM RESULT] ===\n"
                )

                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val isSpecificVersion = thisBatchNumber == 1 && selectedVersion != null && selectedVersion.startsWith("_v")
                        if (isSpecificVersion) {
                            val numericSelectedVersion = selectedVersion!!.substringAfter("_v")
                            val allVersions = projectOperationsHandler.findProjectVersions(appName)
                            val latestVersion = allVersions.lastOrNull()
                            val shouldBranch = latestVersion != null && numericSelectedVersion != latestVersion
                            val ok = projectOperationsHandler.overwriteProjectWithVersion(
                                appName,
                                "${appName}${selectedVersion}",
                                shouldBranch
                            )
                            if (!ok) return@launch
                        }

                        val projectDir = if (projectOperationsHandler.projectExists(appName)) {
                            File(projectsBaseDir!!, appName)
                        } else {
                            updateViewModelState(AiWorkflowState.CREATING_PROJECT_TEMPLATE)
                            projectOperationsHandler.createNewProjectFromTemplateSync(appName, appDescription)
                        }

                        currentProjectDirBridge = projectDir
                        ProjectFileUtils.saveProjectMeta(projectDir, appName, appDescription)

                        // 1. Download any online assets requested by the LLM (silent on success; fail-only feedback)
                        var downloadedCount = 0
                        if (mods.assetsToDownload.isNotEmpty()) {
                            appendToViewModelLog("🌐 Downloading ${mods.assetsToDownload.size} online asset(s)...\n")
                            val dlResult = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.downloadAssets(
                                projectDir = projectDir,
                                requests = mods.assetsToDownload
                            )
                            downloadedCount = dlResult.succeededPaths.size
                            if (downloadedCount > 0) {
                                runCatching { File(projectDir, ".appcoder_needs_snapshot").writeText("assets") }
                                appendToViewModelLog("✅ Downloaded $downloadedCount asset(s): ${dlResult.succeededPaths.joinToString(", ")}\n")
                            }
                            if (dlResult.failures.isNotEmpty()) {
                                val failReport = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.formatFailuresForLlm(
                                    failures = dlResult.failures,
                                    succeededPaths = dlResult.succeededPaths
                                )
                                settingsStore.markTempFailedVersion(appName, failReport)
                                handleViewModelError(failReport, null)
                                return@launch
                            }
                        }

                        // 2. Apply any code writes/patches/deletions
                        val hasCodeOps = mods.filesToWrite.isNotEmpty() || mods.filesToPatch.isNotEmpty() || mods.filesToDelete.isNotEmpty()
                        val finishAfterCodeOps: (Int, Int, Int, Int) -> Unit = { writeOk, writeErr, delOk, delErr ->
                            loadExistingProjectNames()
                            val touchedNow = (mods.filesToWrite.keys + mods.filesToPatch.keys).distinct()
                            val allAppliedSoFar = ((prevBatch?.appliedFilesSoFar ?: emptyList()) + touchedNow).distinct()

                            if (writeErr > 0 || delErr > 0) {
                                val warnMsg = "Batch #$thisBatchNumber: applied $writeOk file(s), but $writeErr write(s) and $delErr deletion(s) failed."
                                settingsStore.setVersionError(appName, versionKey, warnMsg)
                                appendToLogBridge("⚠️ $warnMsg\n")
                            }

                            if (writeOk > 0 || delOk > 0) {
                                runCatching { File(projectDir, ".appcoder_needs_snapshot").writeText("browser") }
                            }

                            val userAssetReq = mods.requestUserAssets
                            if (userAssetReq != null) {
                                updateViewModelState(AiWorkflowState.IDLE)
                                runOnMainThread {
                                    _statusText.value = "AI requested images/files from your device."
                                    onUserAssetsRequested(projectDir, userAssetReq)
                                }
                            } else if (mods.hasMore) {
                                val updatedOutputs = (prevBatch?.batchOutputs ?: emptyList()) + rawResponse
                                val nextState = BrowserBatchState(
                                    appName = appName,
                                    versionKey = versionKey,
                                    completedBatches = thisBatchNumber,
                                    nextBatchNumber = thisBatchNumber + 1,
                                    appliedFilesSoFar = allAppliedSoFar,
                                    remainingFiles = mods.remainingFiles,
                                    batchOutputs = updatedOutputs
                                )
                                persistAndPostBatchState(nextState)
                                displayAiConclusionBridge(
                                    "Batch #$thisBatchNumber saved ($writeOk file(s)). Waiting for Batch #${thisBatchNumber + 1}.\n" +
                                            (mods.conclusion ?: "")
                                )
                                updateViewModelState(AiWorkflowState.IDLE)
                                runOnMainThread {
                                    _statusText.value = "Batch #$thisBatchNumber saved! Copy Batch #${thisBatchNumber + 1} to continue."
                                    onBatchApplied(thisBatchNumber, true, mods.remainingFiles)
                                }
                            } else {
                                clearBrowserBatchState(appName, versionKey)
                                displayAiConclusionBridge(
                                    mods.conclusion
                                        ?: "Completed in $thisBatchNumber batch(es): applied ${allAppliedSoFar.size} file(s)."
                                )
                                if (writeOk == 0 && delOk == 0 && downloadedCount == 0) {
                                    val failMsg = if (writeErr > 0) {
                                        "Could not apply the pasted changes ($writeErr file write/patch error(s)). Ask the model to resend the COMPLETE fixed file(s) using ===FILE: path=== ... ===END_FILE=== (no partial patches)."
                                    } else {
                                        "No files were modified from the pasted response. Check the Log tab for details."
                                    }
                                    handleViewModelError(failMsg, null)
                                } else {
                                    updateViewModelState(AiWorkflowState.READY_FOR_ACTION)
                                    runOnMainThread {
                                        onBatchApplied(thisBatchNumber, false, emptyList())
                                    }
                                    if (autoBuildAfterFinalBatch) {
                                        triggerBuildBridge(projectDir, runAfterBuild = true)
                                    }
                                }
                            }
                        }

                        if (hasCodeOps) {
                            ProjectFileUtils.processFileChangesAndDeletions(
                                projectDir = projectDir,
                                filesToWrite = mods.filesToWrite,
                                filesToPatch = mods.filesToPatch,
                                filesToDelete = mods.filesToDelete,
                                logAppender = { msg -> appendToLogBridge(msg) },
                                onComplete = finishAfterCodeOps
                            )
                        } else {
                            finishAfterCodeOps(0, 0, 0, 0)
                        }
                    } catch (e: Exception) {
                        handleViewModelError("Failed to apply browser output: ${e.message}", e)
                    }
                }
            }
        }
    }

    // =========================================================================
    // API Mode Workflow
    // =========================================================================

    private fun buildGenerationPrompt(appName: String, userDescription: String): String {
        return """
     **AI GOAL: Full Android App Implementation**
     You are an expert Android developer. Implement a complete, compiling Android application based on the user's request.
     **App Name:** "$appName"
     **App Description:** "$userDescription"
     **IMPORTANT:** Keep MainActivity.kt, activity_main.xml, and ViewBinding / view IDs (such as toolbar or fab) strictly in sync across your batches—never leave template placeholder code behind.
 """.trimIndent()
    }

    fun initiateWorkflow(appName: String, appDescription: String, apiKey: String, selectedModelId: String, selectedVersion: String?) {
        if (projectsBaseDir == null) {
            projectsBaseDir = Environment.PROJECTS_DIR
        }
        storedAppName = appName
        currentApiKeyForWorkflow = apiKey
        saveApiKey(apiKey)
        saveSelectedModel(selectedModelId)

        _logOutput.postValue(StringBuilder())
        _logOutputString.postValue("")
        _aiConclusion.postValue(null)
        AiSessionLogStore.startSession(appName, selectedModelId)

        _isLoading.postValue(true)
        updateViewModelState(AiWorkflowState.GENERATING_CODE)

        appendToViewModelLog("Workflow initiated for App: $appName | Provider: $_storedProvider | Model: $selectedModelId\n")
        appendToViewModelLog("Goal Description: $appDescription\n")
        Log.i(TAG, "WORKFLOW_START: App: '$appName', SelectedVersion: '$selectedVersion'")

        val isRetryPrompt = appDescription.contains("Please analyze the original app description", ignoreCase = true)

        workflowJob?.cancel()
        workflowJob = viewModelScope.launch(Dispatchers.IO) {
            var shouldBranch = false
            var finalPrompt = appDescription

            val isModificationFromSpecificVersion = selectedVersion != null && selectedVersion.startsWith("_v")

            if (isModificationFromSpecificVersion && !isRetryPrompt) {
                val numericSelectedVersion = selectedVersion!!.substringAfter("_v")
                val allVersions = projectOperationsHandler.findProjectVersions(appName)
                val latestVersion = allVersions.lastOrNull()

                shouldBranch = latestVersion != null && numericSelectedVersion != latestVersion

                updateViewModelState(AiWorkflowState.PREPARING_EXISTING_PROJECT)
                val workbenchMessage = if (shouldBranch) "for branching" else "to reset to latest"
                appendToViewModelLog("Preparing workbench from $selectedVersion $workbenchMessage\n")
                val versionProjectName = "${appName}${selectedVersion}"

                val success = projectOperationsHandler.overwriteProjectWithVersion(appName, versionProjectName, shouldBranch)
                if (!success) {
                    Log.e(TAG, "overwriteProjectWithVersion failed. Aborting workflow.")
                    return@launch
                }
            } else if (isRetryPrompt) {
                appendToViewModelLog("Automated Retry: Skipping workbench overwrite.\n")
            } else {
                val workbench = File(projectsBaseDir!!, appName)
                if (workbench.isDirectory &&
                    AppVersionStore.workbenchState(workbench) == AppVersionStore.WorkbenchState.UNVERIFIED_PREVIOUS_SESSION
                ) {
                    val latest = projectOperationsHandler.findProjectVersions(appName).lastOrNull()
                    if (latest != null) {
                        updateViewModelState(AiWorkflowState.PREPARING_EXISTING_PROJECT)
                        appendToViewModelLog("♻️ Discarding unverified changes from a previous session. Starting from the last working version _v$latest.\n")
                        val ok = projectOperationsHandler.overwriteProjectWithVersion(appName, "${appName}_v$latest", false)
                        if (!ok) return@launch
                    } else {
                        appendToViewModelLog("ℹ️ Found unverified changes from a previous session, but no working version exists yet. Continuing with the working copy.\n")
                    }
                }
            }

            if (!isRetryPrompt) {
                finalPrompt = if (shouldBranch) {
                    appDescription
                } else {
                    buildGenerationPrompt(appName, appDescription)
                }
            }

            try {
                val projectDir = File(projectsBaseDir!!, appName)
                currentProjectDirBridge = projectDir
                val isExistingProject = projectOperationsHandler.projectExists(appName)

                if (isExistingProject) {
                    ProjectFileUtils.saveProjectMeta(projectDir, appName, appDescription)
                    geminiWorkflowCoordinator.startModificationFlow(
                        appName = appName,
                        appDescription = finalPrompt,
                        projectDir = projectDir,
                        autoBuild = true,
                        autoRun = true
                    )
                } else {
                    updateViewModelState(AiWorkflowState.CREATING_PROJECT_TEMPLATE)
                    projectOperationsHandler.createNewProjectFromTemplate(appName, finalPrompt)
                }
            } catch (e: Exception) {
                handleViewModelError("Error initiating workflow: ${e.message}", e)
            }
        }
    }

    private fun runOnMainThread(block: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main) { block() }
    }

    private fun appendToViewModelLog(text: String) {
        runOnMainThread {
            _logOutput.value?.append(text)
            val full = _logOutput.value.toString()
            _logOutputString.value = full
            AiSessionLogStore.updateLog(full)
        }
    }

    private fun handleViewModelError(message: String, e: Exception?) {
        runOnMainThread {
            if (e != null) { Log.e(TAG, message, e) } else { Log.e(TAG, message) }

            val isTimeout = message.contains("timeout", ignoreCase = true) || e is java.net.SocketTimeoutException
            val displayMessage = if (isTimeout && settingsStore.batchSizePreset != BatchSizePreset.SMALL) {
                "$message\n\n💡 Tip: You are currently using '${settingsStore.batchSizePreset.shortLabel}' batch size. Lower Batch Size in ⚙ Settings to split work into smaller requests and avoid timeouts."
            } else {
                message
            }

            settingsStore.lastErrorText = displayMessage
            _logOutput.value?.append("❌ ERROR: $displayMessage\n")
            _logOutputString.value = _logOutput.value.toString()
            updateViewModelState(AiWorkflowState.ERROR)
            _uiErrorEvent.value = displayMessage
        }
    }

    fun consumedUiErrorEvent() { _uiErrorEvent.value = null }

    private fun updateViewModelState(newState: AiWorkflowState) {
        runOnMainThread {
            if (_workflowState.value == newState &&
                newState != AiWorkflowState.READY_FOR_ACTION &&
                newState != AiWorkflowState.IDLE
            ) return@runOnMainThread
            _workflowState.value = newState

            val currentIsLoading = newState !in listOf(
                AiWorkflowState.IDLE,
                AiWorkflowState.READY_FOR_ACTION,
                AiWorkflowState.ERROR
            )
            if (_isLoading.value != currentIsLoading) _isLoading.value = currentIsLoading

            val currentActionButtonsVisible = newState == AiWorkflowState.READY_FOR_ACTION
            if (_actionButtonsVisible.value != currentActionButtonsVisible) _actionButtonsVisible.value = currentActionButtonsVisible

            val newStatusText = when (newState) {
                AiWorkflowState.IDLE -> "Ready"
                AiWorkflowState.CREATING_PROJECT_TEMPLATE -> "Creating base project..."
                AiWorkflowState.PREPARING_EXISTING_PROJECT -> "Preparing project from version..."
                AiWorkflowState.SUMMARIZING_FILES -> "Analyzing files..."
                AiWorkflowState.SELECTING_FILES -> "AI is selecting files..."
                AiWorkflowState.GENERATING_CODE -> "AI is generating code..."
                AiWorkflowState.GENERATING_SUMMARY -> "AI is generating summary..."
                AiWorkflowState.READY_FOR_ACTION -> if (_isModifyingProject.value == true) "Project modified. Ready." else "New project generated. Ready."
                AiWorkflowState.AWAITING_BUILD_RESULT -> "Building project..."
                AiWorkflowState.ANALYZING_BUILD_ERROR -> "Analyzing build error..."
                AiWorkflowState.ERROR -> "Error occurred (see Error box & Log)"
            }
            if (_statusText.value != newStatusText) _statusText.value = newStatusText
        }
    }

    fun fetchModelsFromApi(provider: String, apiKey: String, callback: (List<String>) -> Unit) {
        geminiHelper.fetchAvailableModels(provider, apiKey, callback)
    }

    fun stopAiGeneration() {
        workflowJob?.cancel()
        workflowJob = null
        geminiWorkflowCoordinator.cancelWorkflow()
        runOnMainThread {
            _workflowState.value = AiWorkflowState.IDLE
            _isLoading.value = false
            _statusText.value = "Stopped by user — ready to run again"
        }
    }

    /**
     * Used when the user intentionally cancels a downgrade prompt or wrong-model run.
     * Resets the pipeline cleanly without polluting the Error Box or showing an error popup.
     */
    fun cancelWorkflowQuietly(reason: String) {
        workflowJob?.cancel()
        workflowJob = null
        geminiWorkflowCoordinator.cancelWorkflow()
        appendToViewModelLog("\nℹ️ Cancelled: $reason\n")
        runOnMainThread {
            _workflowState.value = AiWorkflowState.IDLE
            _isLoading.value = false
            _statusText.value = reason
        }
    }

    fun renameExistingProject(
        oldName: String,
        newName: String,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = projectOperationsHandler.renameProjectAndVersions(oldName, newName)
            if (ok) {
                settingsStore.renameAppState(oldName, newName)
                loadExistingProjectNames()
                withContext(Dispatchers.Main) {
                    onProjectNameSelected(newName)
                    onResult(true, null)
                }
            } else {
                withContext(Dispatchers.Main) {
                    onResult(false, "Could not rename '$oldName' to '$newName'. Check that '$newName' does not already exist.")
                }
            }
        }
    }

    fun buildAndRunExistingProject(appName: String, selectedVersion: String?) {
        val baseDir = projectsBaseDir ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val isSpecificVersion = selectedVersion != null && selectedVersion.startsWith("_v")
            if (isSpecificVersion) {
                val versionProjectName = "${appName}${selectedVersion}"
                projectOperationsHandler.overwriteProjectWithVersion(appName, versionProjectName, false)
            }
            val projectDir = File(baseDir, appName)
            if (projectDir.exists() && projectDir.isDirectory) {
                // Rebuilding an existing verified version without edits must NOT create a new _vN snapshot
                File(projectDir, ".appcoder_needs_snapshot").delete()
                if (isSpecificVersion) {
                    runCatching { File(projectDir, ".version_source").writeText(selectedVersion!!) }
                }
                ProjectFileUtils.configureDevBridgeInProject(
                    projectDir = projectDir,
                    projectName = appName,
                    enableDevBridge = ProjectFileUtils.isDevBuildEnabled,
                    logAppender = { msg -> appendToLogBridge(msg) }
                )
                triggerBuildBridge(projectDir, runAfterBuild = true)
            } else {
                handleViewModelError("Project folder '${projectDir.name}' does not exist.", null)
            }
        }
    }

    /**
     * Builds a clean, friend-ready APK (Dev Bridge stripped) for a verified working version (_v1, _v2, ...)
     * and triggers EditorHandlerActivity's export/share dialog once compiled.
     */
    fun buildShareableApkForVersion(appName: String, versionKey: String) {
        val baseDir = projectsBaseDir ?: Environment.PROJECTS_DIR
        viewModelScope.launch(Dispatchers.IO) {
            if (versionKey.startsWith("_v")) {
                val ok = projectOperationsHandler.overwriteProjectWithVersion(
                    appName,
                    "${appName}${versionKey}",
                    false
                )
                if (!ok) return@launch
            }
            val projectDir = File(baseDir, appName)
            if (!projectDir.exists() || !projectDir.isDirectory) {
                handleViewModelError("Project folder '${projectDir.name}' does not exist.", null)
                return@launch
            }

            // Strip Dev Bridge so the friend's APK has no floating AI Fix button or AppCoder hooks
            ProjectFileUtils.configureDevBridgeInProject(
                projectDir = projectDir,
                projectName = appName,
                enableDevBridge = false,
                logAppender = { msg -> appendToLogBridge(msg) }
            )
            BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)

            runOnMainThread {
                try {
                    com.itsaky.androidide.projects.IProjectManager.getInstance().openProject(projectDir)
                    val appCtx = getApplication<Application>().applicationContext
                    val intent = android.content.Intent(
                        appCtx,
                        com.itsaky.androidide.activities.editor.EditorActivityKt::class.java
                    ).apply {
                        putExtra(com.itsaky.androidide.activities.editor.EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, true)
                        putExtra(com.itsaky.androidide.activities.editor.EditorHandlerActivity.EXTRA_EXPORT_SHAREABLE_APK, true)
                        putExtra(com.itsaky.androidide.activities.editor.EditorHandlerActivity.EXTRA_EXPORT_VERSION_KEY, versionKey)
                        putExtra(com.itsaky.androidide.activities.editor.EditorHandlerActivity.EXTRA_EXPORT_APP_NAME, appName)
                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    appCtx.startActivity(intent)
                    appendToViewModelLog("📤 Building clean shareable APK (no Dev Bridge) for '$appName' ($versionKey)...\n")
                } catch (e: Exception) {
                    handleViewModelError("Failed to start shareable APK build: ${e.message}", e)
                }
            }
        }
    }

    /**
     * Compiles a throwaway BasicActivity template inside a hidden `.appcoder_warmup` directory
     * to populate ~/.gradle/caches on disk. Skips APK installation and deletes the throwaway
     * directory automatically when done or cancelled.
     */
    fun startGradleCacheWarmup() {
        val baseDir = projectsBaseDir ?: Environment.PROJECTS_DIR
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val warmupRoot = File(baseDir, ".appcoder_warmup")
                if (warmupRoot.exists()) warmupRoot.deleteRecursively()
                warmupRoot.mkdirs()

                val warmupProjectDir = projectOperationsHandler.createNewProjectFromTemplateSync(
                    appName = "WarmupCacheApp",
                    appDescription = "Temporary Gradle dependency cache warm-up project",
                    targetBaseDir = warmupRoot,
                    enableDevBridge = false
                )

                runOnMainThread {
                    try {
                        com.itsaky.androidide.projects.IProjectManager.getInstance().openProject(warmupProjectDir)
                        val appCtx = getApplication<Application>().applicationContext
                        val intent = android.content.Intent(
                            appCtx,
                            com.itsaky.androidide.activities.editor.EditorActivityKt::class.java
                        ).apply {
                            putExtra(com.itsaky.androidide.activities.editor.EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, true)
                            putExtra(com.itsaky.androidide.activities.editor.EditorHandlerActivity.EXTRA_IS_CACHE_WARMUP_BUILD, true)
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        appCtx.startActivity(intent)
                        appendToViewModelLog("⚡ Started Gradle disk-cache warm-up (throwaway template, install skipped).\n")
                    } catch (e: Exception) {
                        warmupRoot.deleteRecursively()
                        handleViewModelError("Failed to launch cache warm-up build: ${e.message}", e)
                    }
                }
            } catch (e: Exception) {
                handleViewModelError("Failed to prepare cache warm-up template: ${e.message}", e)
            }
        }
    }

    /**
     * Opens an existing project directly in the Build / IDE menu WITHOUT re-applying LLM code
     * and WITHOUT triggering an automatic build, preserving any manual edits on disk.
     */
    fun openProjectInEditorOnly(appName: String) {
        val baseDir = projectsBaseDir ?: Environment.PROJECTS_DIR
        val projectDir = File(baseDir, appName.trim())
        if (appName.isBlank() || !projectDir.exists() || !projectDir.isDirectory) {
            handleViewModelError("Project folder '$appName' does not exist on disk yet.", null)
            return
        }
        runOnMainThread {
            try {
                com.itsaky.androidide.projects.IProjectManager.getInstance().openProject(projectDir)
                val appCtx = getApplication<Application>().applicationContext
                val intent = android.content.Intent(
                    appCtx,
                    com.itsaky.androidide.activities.editor.EditorActivityKt::class.java
                ).apply {
                    putExtra(com.itsaky.androidide.activities.editor.EditorActivityKt.EXTRA_AUTO_BUILD_PROJECT, false)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                appCtx.startActivity(intent)
            } catch (e: Exception) {
                handleViewModelError("Failed to open project in Build Menu: ${e.message}", e)
            }
        }
    }

    fun logModelSwitch(provider: String, modelId: String) {
        appendToViewModelLog("\n🔄 Active config updated: [$provider] / [$modelId].\n")
        AiSessionLogStore.startSession(storedAppName ?: "AppCoder", modelId)
    }
}