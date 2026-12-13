package com.itsaky.androidide.activities.editor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup.LayoutParams
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.view.menu.MenuBuilder
import androidx.collection.MutableIntObjectMap
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.GravityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.blankj.utilcode.util.ImageUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.itsaky.androidide.R
import com.itsaky.androidide.actions.ActionData
import com.itsaky.androidide.actions.ActionItem.Location
import com.itsaky.androidide.actions.ActionsRegistry
import com.itsaky.androidide.actions.FillMenuParams
import com.itsaky.androidide.activities.MainActivity
import com.itsaky.androidide.appcoder.build.ProjectVersionSnapshotter
import com.itsaky.androidide.appcoder.setup.SetupForegroundService
import com.itsaky.androidide.appcoder.testing.AutoTestConfig
import com.itsaky.androidide.appcoder.testing.AutoTestFlowCoordinator
import com.itsaky.androidide.dialogs.AutoFixStateManager
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.editor.language.treesitter.JavaLanguage
import com.itsaky.androidide.editor.language.treesitter.JsonLanguage
import com.itsaky.androidide.editor.language.treesitter.KotlinLanguage
import com.itsaky.androidide.editor.language.treesitter.LogLanguage
import com.itsaky.androidide.editor.language.treesitter.TSLanguageRegistry
import com.itsaky.androidide.editor.language.treesitter.TreeSitterLanguage
import com.itsaky.androidide.editor.language.treesitter.XMLLanguage
import com.itsaky.androidide.editor.schemes.IDEColorSchemeProvider
import com.itsaky.androidide.editor.ui.IDEEditor
import com.itsaky.androidide.eventbus.events.editor.DocumentChangeEvent
import com.itsaky.androidide.eventbus.events.file.FileRenameEvent
import com.itsaky.androidide.interfaces.IEditorHandler
import com.itsaky.androidide.lookup.Lookup
import com.itsaky.androidide.models.FileExtension
import com.itsaky.androidide.models.OpenedFile
import com.itsaky.androidide.models.OpenedFilesCache
import com.itsaky.androidide.models.Range
import com.itsaky.androidide.models.SaveResult
import com.itsaky.androidide.preferences.internal.GeneralPreferences
import com.itsaky.androidide.projects.builder.BuildService
import com.itsaky.androidide.projects.internal.ProjectManagerImpl
import com.itsaky.androidide.tooling.api.messages.result.InitializeResult
import com.itsaky.androidide.tooling.api.messages.result.TaskExecutionResult
import com.itsaky.androidide.ui.CodeEditorView
import com.itsaky.androidide.utils.DialogUtils
import com.itsaky.androidide.utils.IntentUtils.openImage
import com.itsaky.androidide.utils.UniqueNameBuilder
import com.itsaky.androidide.utils.flashError
import com.itsaky.androidide.utils.flashSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

open class EditorHandlerActivity : ProjectHandlerActivity(), IEditorHandler {

  protected val isOpenedFilesSaved = AtomicBoolean(false)
  private val buildLogBuilder = StringBuilder()
  private val allowOpenedFilesCacheWrites = AtomicBoolean(true)

  private var shouldAutoBuildOnInit = false
  private var hasTriggeredInitialAutoBuild = false
  private var pendingInstallAfterAutoBuild = false
  private var pendingApkToInstall: File? = null

  @Volatile private var wasBuildCancelledByUser = false
  @Volatile private var skipNextQuickRunInstall = false

  var isExportingShareableApk: Boolean = false
    private set
  var isCacheWarmupBuild: Boolean = false
    private set
  var isRunningPostAssemblyAutoTests: Boolean = false
    private set

  private var hasShownWarmupPopup: Boolean = false
  private var exportShareableVersionKey: String? = null
  private var exportShareableAppName: String? = null

  private lateinit var aiSplitPanelController: EditorAiSplitPanelController
  private lateinit var warmupCoordinator: EditorWarmupCoordinator
  private lateinit var outcomeCoordinator: EditorBuildOutcomeCoordinator

  fun consumeSkipNextInstall(): Boolean {
    val shouldSkip = skipNextQuickRunInstall
    skipNextQuickRunInstall = false
    return shouldSkip
  }

  companion object {
    private const val DEBUG_TAG = "AutoFixDebug"
    private const val TAG = "EditorHandlerActivity"
    private const val POST_ASSEMBLY_AUTO_TEST_DELAY_MS = 350L

    const val EXTRA_AUTO_BUILD_PROJECT = "com.itsaky.androidide.AUTO_BUILD_PROJECT"
    const val EXTRA_EXPORT_SHAREABLE_APK = "com.itsaky.androidide.EXPORT_SHAREABLE_APK"
    const val EXTRA_EXPORT_VERSION_KEY = "com.itsaky.androidide.EXPORT_VERSION_KEY"
    const val EXTRA_EXPORT_APP_NAME = "com.itsaky.androidide.EXPORT_APP_NAME"
    const val EXTRA_INSTALL_PENDING_APK = "com.itsaky.androidide.INSTALL_PENDING_APK"
    const val EXTRA_IS_CACHE_WARMUP_BUILD = "com.itsaky.androidide.IS_CACHE_WARMUP_BUILD"

    private const val EXTRA_REQUEST_AI_EDITOR = "com.itsaky.androidide.REQUEST_AI_EDITOR"
    private const val EXTRA_AI_PROJECTS_ROOT_OVERRIDE = "com.itsaky.androidide.AI_PROJECTS_ROOT_OVERRIDE"
  }

  val isAutoFixModeActivePublic: Boolean
    get() = AutoFixStateManager.isAutoFixModeGloballyActive

  private val aiActivityLauncher: ActivityResultLauncher<Intent> =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      val projectPathFromResult = result.data?.getStringExtra(FileEditorActivity.RESULT_EXTRA_PROJECT_PATH)
      if (result.resultCode != Activity.RESULT_OK || projectPathFromResult.isNullOrBlank()) {
        AutoFixStateManager.disableAutoFixMode()
      }
      updateAutoFixModeIndicator()
    }

  override fun doOpenFile(file: File, selection: Range?) { openFileAndSelect(file, selection) }
  override fun doCloseAll(runAfter: () -> Unit) { closeAll(runAfter) }
  override fun provideCurrentEditor(): CodeEditorView? = getCurrentEditor()
  override fun provideEditorAt(index: Int): CodeEditorView? = getEditorAtIndex(index)

  override fun preDestroy() {
    if (::warmupCoordinator.isInitialized) warmupCoordinator.dismissPopup()
    super.preDestroy()
    allowOpenedFilesCacheWrites.set(false)
    editorViewModel.removeAllFiles()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    mBuildEventListener.setActivity(this)
    super.onCreate(savedInstanceState)

    warmupCoordinator = EditorWarmupCoordinator(this)
    outcomeCoordinator = EditorBuildOutcomeCoordinator(
      activity = this,
      onCollapseExpandedSplitPanel = { aiSplitPanelController.collapseIfExpanded() },
      onUpdateAutoFixIndicator = { updateAutoFixModeIndicator() },
      onLaunchAiActivity = { aiActivityLauncher.launch(it) }
    )
    aiSplitPanelController = EditorAiSplitPanelController(
      context = this,
      lifecycleOwner = this,
      views = EditorAiSplitViews(
        aiSplitTabs = content.aiSplitTabs,
        btnToggleAiSplitPanel = content.btnToggleAiSplitPanel,
        aiSplitOpenFullSetupBtn = content.aiSplitOpenFullSetupBtn,
        btnBuildAndRunLabeled = content.btnBuildAndRunLabeled,
        btnStopBuildLabeled = content.btnStopBuildLabeled,
        aiSplitStopAiBtn = content.aiSplitStopAiBtn,
        aiSplitHeader = content.aiSplitHeader,
        aiSplitContentText = content.aiSplitContentText,
        buildPeekOverlay = content.buildPeekOverlay,
        aiSplitCloseBtn = content.aiSplitCloseBtn,
        aiSplitCopyBtn = content.aiSplitCopyBtn,
        aiSplitPanel = content.aiSplitPanel,
        aiSplitSetupContainer = content.aiSplitSetupContainer,
        aiSplitTitle = content.aiSplitTitle,
        viewContainer = content.viewContainer,
        bottomSheet = content.bottomSheet
      ),
      isBuildActiveProvider = { editorViewModel.isBuildInProgress || editorViewModel.isInitializing },
      shouldAutoBuildProvider = { shouldAutoBuildOnInit },
      onRunBuildClicked = {
        wasBuildCancelledByUser = false
        pendingInstallAfterAutoBuild = true
        pendingApkToInstall = null
        outcomeCoordinator.cancelBuildReadyInstallNotification()
        editorBottomSheet?.state = BottomSheetBehavior.STATE_EXPANDED

        val hasAppModule = runCatching {
          ProjectManagerImpl.getInstance().getWorkspace()
            ?.getSubProjects()
            ?.filterIsInstance<com.itsaky.androidide.projects.android.AndroidModule>()
            ?.any { it.isApplication } == true
        }.getOrDefault(false)

        if (hasAppModule) {
          initiateAutoQuickRun()
        } else {
          Toast.makeText(this, "Syncing project before building...", Toast.LENGTH_SHORT).show()
          shouldAutoBuildOnInit = true
          hasTriggeredInitialAutoBuild = false
          shouldInitialize = true
          initializeProject()
        }
      },
      onStopBuildClicked = { requestCancelCurrentBuild() },
      onOpenFullAiSetup = { openCurrentProjectInAiMenu() }
    )

    handleIntentExtras(intent)
    aiSplitPanelController.setup(editorViewModel._isBuildInProgress, editorViewModel._isInitializing)

    editorViewModel._displayedFile.observe(this) { content.editorContainer.displayedChild = it }
    editorViewModel._startDrawerOpened.observe(this) { opened ->
      binding.editorDrawerLayout.apply {
        if (opened) openDrawer(GravityCompat.START) else closeDrawer(GravityCompat.START)
      }
    }
    editorViewModel._filesModified.observe(this) { invalidateOptionsMenu() }
    editorViewModel._filesSaving.observe(this) { invalidateOptionsMenu() }

    editorViewModel.observeFiles(this) {
      if (!allowOpenedFilesCacheWrites.get()) return@observeFiles
      val projectIsOpen = runCatching { ProjectManagerImpl.getInstance().projectDir }.isSuccess
      if (!projectIsOpen) {
        editorViewModel.openedFilesCache = null
        return@observeFiles
      }
      val currentFile = getCurrentEditor()?.editor?.file?.absolutePath ?: run {
        editorViewModel.openedFilesCache = null
        return@observeFiles
      }
      getOpenedFiles().also { opened ->
        if (!allowOpenedFilesCacheWrites.get()) return@observeFiles
        val cache = OpenedFilesCache(currentFile, opened)
        editorViewModel.writeOpenedFiles(cache)
        editorViewModel.openedFilesCache = cache
      }
    }

    lifecycleScope.launch {
      safeRegister<JavaLanguage>(JavaLanguage.TS_TYPE, JavaLanguage.FACTORY)
      safeRegister<KotlinLanguage>(KotlinLanguage.TS_TYPE_KT, KotlinLanguage.FACTORY)
      safeRegister<KotlinLanguage>(KotlinLanguage.TS_TYPE_KTS, KotlinLanguage.FACTORY)
      safeRegister<LogLanguage>(LogLanguage.TS_TYPE, LogLanguage.FACTORY)
      safeRegister<JsonLanguage>(JsonLanguage.TS_TYPE, JsonLanguage.FACTORY)
      safeRegister<XMLLanguage>(XMLLanguage.TS_TYPE, XMLLanguage.FACTORY)
      IDEColorSchemeProvider.initIfNeeded()
    }

    updateAutoFixModeIndicator()
  }

  private fun <T : TreeSitterLanguage> safeRegister(type: String, factory: TreeSitterLanguage.Factory<T>) {
    try {
      TSLanguageRegistry.instance.register(type, factory)
    } catch (_: TSLanguageRegistry.AlreadyRegisteredException) {
    } catch (t: Throwable) {
      Log.e(TAG, "Failed to register TS language: $type", t)
    }
  }

  private fun handleIntentExtras(intent: Intent?) {
    if (intent == null) return
    val autoBuild = intent.getBooleanExtra(EXTRA_AUTO_BUILD_PROJECT, false)
    isExportingShareableApk = intent.getBooleanExtra(EXTRA_EXPORT_SHAREABLE_APK, false)
    exportShareableVersionKey = intent.getStringExtra(EXTRA_EXPORT_VERSION_KEY)
    exportShareableAppName = intent.getStringExtra(EXTRA_EXPORT_APP_NAME)
    if (isExportingShareableApk) intent.removeExtra(EXTRA_EXPORT_SHAREABLE_APK)

    isCacheWarmupBuild = intent.getBooleanExtra(EXTRA_IS_CACHE_WARMUP_BUILD, false)
    if (isCacheWarmupBuild) {
      intent.removeExtra(EXTRA_IS_CACHE_WARMUP_BUILD)
      hasShownWarmupPopup = false
    } else if (autoBuild && SetupForegroundService.isWarmupRunning) {
      SetupForegroundService.stop(this)
    }

    val alreadyWarmedUp = AppCoderSettingsStore(this).gradleCacheWarmedUp
    if (alreadyWarmedUp) {
      GeneralPreferences.isFirstBuild = false
    }

    if (autoBuild) {
      intent.removeExtra(EXTRA_AUTO_BUILD_PROJECT)
      shouldAutoBuildOnInit = true
      hasTriggeredInitialAutoBuild = false
      binding.root.post {
        aiSplitPanelController.setState(EditorAiSplitState.AI_COLLAPSED_LEFT)
        editorBottomSheet?.state = BottomSheetBehavior.STATE_EXPANDED
        if (isCacheWarmupBuild && !alreadyWarmedUp && !hasShownWarmupPopup && !isFinishing && !isDestroyed) {
          hasShownWarmupPopup = true
          warmupCoordinator.showFirstAutoBuildPopup {
            initializingFuture?.cancel(true)
            initializingFuture = null
            markBuildCancelledByUser()
          }
        }
      }
    } else {
      shouldAutoBuildOnInit = false
      AutoFixStateManager.disableAutoFixMode()
    }
  }

  fun updateBuildButtonsVisualState(isBuildActive: Boolean) {
    runOnUiThread {
      if (::aiSplitPanelController.isInitialized) {
        aiSplitPanelController.updateBuildButtonsVisualState(isBuildActive)
      }
    }
  }

  fun markBuildCancelledByUser() {
    val wasWarmup = isCacheWarmupBuild
    wasBuildCancelledByUser = true
    skipNextQuickRunInstall = false
    shouldAutoBuildOnInit = false
    pendingInstallAfterAutoBuild = false
    isExportingShareableApk = false
    isCacheWarmupBuild = false
    isRunningPostAssemblyAutoTests = false
    AutoFixStateManager.disableAutoFixMode()
    updateAutoFixModeIndicator()
    updateBuildButtonsVisualState(false)
    if (wasWarmup) warmupCoordinator.handleWarmupCancelledByUser()
  }

  private fun requestCancelCurrentBuild() {
    try {
      val buildService = Lookup.getDefault().lookup(BuildService.KEY_BUILD_SERVICE)
      if (buildService != null && buildService.isBuildInProgress) {
        markBuildCancelledByUser()
        buildService.cancelCurrentBuild()
        Toast.makeText(this, "Stopping build...", Toast.LENGTH_SHORT).show()
      } else {
        shouldAutoBuildOnInit = false
        pendingInstallAfterAutoBuild = false
        isExportingShareableApk = false
        AutoFixStateManager.disableAutoFixMode()
        updateAutoFixModeIndicator()
        Toast.makeText(this, "No active build to stop.", Toast.LENGTH_SHORT).show()
      }
    } catch (e: Throwable) {
      Log.e(TAG, "Failed to cancel build", e)
    }
  }

  private fun openCurrentProjectInAiMenu() {
    val currentProjectFile = runCatching { ProjectManagerImpl.getInstance().projectDir }.getOrNull()
    if (currentProjectFile == null) {
      Toast.makeText(this, getString(R.string.msg_cannot_open_ai_editor_project_details_missing), Toast.LENGTH_SHORT).show()
      return
    }
    val baseAppName = currentProjectFile.name.substringBeforeLast("_v")
    val projectsBaseDirPath = currentProjectFile.parentFile?.absolutePath ?: return
    val intent = FileEditorActivity.newIntent(this, projectsBaseDirPath).apply {
      putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, baseAppName)
      putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
    }
    aiActivityLauncher.launch(intent)
  }

  private fun requestAiEditorViaMainActivity(
    projectsBaseDirPath: String?,
    prefillName: String?,
    prefillDescription: String?,
    isAutoRetryAttempt: Boolean
  ) {
    if (!isAutoRetryAttempt && projectsBaseDirPath != null) {
      val intent = FileEditorActivity.newIntent(this, projectsBaseDirPath).apply {
        if (!prefillName.isNullOrBlank()) putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, prefillName)
        if (!prefillDescription.isNullOrBlank()) putExtra(FileEditorActivity.EXTRA_PREFILL_APP_DESCRIPTION, prefillDescription)
        putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
      }
      aiActivityLauncher.launch(intent)
      return
    }

    allowOpenedFilesCacheWrites.set(false)
    val intent = Intent(this, MainActivity::class.java).apply {
      putExtra(EXTRA_REQUEST_AI_EDITOR, true)
      putExtra(EXTRA_AI_PROJECTS_ROOT_OVERRIDE, projectsBaseDirPath)
      if (!prefillName.isNullOrBlank()) putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, prefillName)
      if (!prefillDescription.isNullOrBlank()) putExtra(FileEditorActivity.EXTRA_PREFILL_APP_DESCRIPTION, prefillDescription)
      putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, isAutoRetryAttempt)
      addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    startActivity(intent)
    finish()
  }

  override fun onPause() {
    super.onPause()
    if (!isOpenedFilesSaved.get()) saveOpenedFiles()
  }

  override fun onResume() {
    super.onResume()
    isOpenedFilesSaved.set(false)
    updateAutoFixModeIndicator()

    val queuedApk = pendingApkToInstall
    if (queuedApk != null) {
      pendingApkToInstall = null
      outcomeCoordinator.cancelBuildReadyInstallNotification()
      if (queuedApk.exists()) installApk(queuedApk)
    }
  }

  override fun onStart() {
    super.onStart()
    try { editorViewModel.getOrReadOpenedFilesCache(this::onReadOpenedFilesCache) }
    catch (err: Throwable) { log.error("Failed to reopen recently opened files", err) }
    updateAutoFixModeIndicator()
  }

  fun updateAutoFixModeIndicator() {
    try {
      content.bottomSheet.setAutoFixIndicatorVisibility(AutoFixStateManager.isAutoFixModeGloballyActive)
    } catch (e: Exception) {
      Log.e(DEBUG_TAG, "updateAutoFixModeIndicator failed: ${e.message}", e)
    }
  }

  private fun isCancelledBuildOutput(capturedLog: String): Boolean {
    if (capturedLog.isBlank()) return false
    return capturedLog.contains("BuildCancelledException", ignoreCase = true) ||
            capturedLog.contains("Build cancelled", ignoreCase = true) ||
            capturedLog.contains("Build canceled", ignoreCase = true) ||
            capturedLog.contains("The build was cancelled", ignoreCase = true) ||
            capturedLog.contains("Execution cancelled", ignoreCase = true) ||
            capturedLog.contains("OperationCanceledException", ignoreCase = true)
  }

  fun handleBuildFailed(tasks: List<String?>) {
    val capturedLog = buildLogBuilder.toString().trim()
    if (wasBuildCancelledByUser || isCancelledBuildOutput(capturedLog)) {
      wasBuildCancelledByUser = false
      pendingInstallAfterAutoBuild = false
      shouldAutoBuildOnInit = false
      isExportingShareableApk = false
      AutoFixStateManager.disableAutoFixMode()
      updateAutoFixModeIndicator()
      updateBuildButtonsVisualState(false)
      runOnUiThread { Toast.makeText(this, "Build cancelled.", Toast.LENGTH_SHORT).show() }
      return
    }

    if (isCacheWarmupBuild) {
      isCacheWarmupBuild = false
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      allowOpenedFilesCacheWrites.set(false)
      warmupCoordinator.handleWarmupFailed(
        "Cache warm-up did not finish — you can retry anytime from Project Hub or ⚙ Settings.",
        openAiHome = false
      )
      return
    }

    val currentProjectFile = runCatching { ProjectManagerImpl.getInstance().projectDir }.getOrNull()
    val currentProjectName = currentProjectFile?.name?.substringBeforeLast("_v")
    val projectsBaseDirPath = currentProjectFile?.parentFile?.absolutePath

    val isAutoTestFailure = isRunningPostAssemblyAutoTests ||
            AutoTestFlowCoordinator.isAutoTestTaskList(tasks)
    if (isAutoTestFailure) {
      isRunningPostAssemblyAutoTests = false
      AutoTestFlowCoordinator.handleTestFailure(
        activity = this,
        projectDir = currentProjectFile,
        capturedLog = capturedLog,
        onInstallAnyway = { testFailureReport ->
          val settings = AppCoderSettingsStore(this)
          val appName = currentProjectName ?: settings.lastAppName
          val savedVersionKey = ProjectVersionSnapshotter.snapshotVerifiedBuildIfNeeded(this)

          if (!testFailureReport.isNullOrBlank() && appName.isNotBlank()) {
            val targetVer = savedVersionKey
              ?: settings.getLastSelectedVersion(appName)?.takeIf { it.startsWith("_v") }
              ?: AppCoderSettingsStore.VERSION_TEMP_FAILED

            if (targetVer.startsWith("_v") && settings.hasTempFailedVersion(appName)) {
              settings.clearTempFailedVersion(appName)
            }
            settings.saveVersionError(
              appName = appName,
              versionKey = targetVer,
              errorText = testFailureReport,
              isTestFailure = true
            )
            settings.setLastSelectedVersion(appName, targetVer)
            Toast.makeText(
              this,
              "Installing APK — test report saved under $targetVer (find it anytime in AI Menu).",
              Toast.LENGTH_LONG
            ).show()
          }
          installCompiledApkNow()
        },
        onOpenAiMenu = { projName, baseDir, errText, focusPaste, awaitingFix ->
          val intent = FileEditorActivity.newIntent(this, baseDir).apply {
            putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, projName)
            putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, errText)
            putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, focusPaste)
            putExtra(FileEditorActivity.EXTRA_AWAITING_ERROR_FIX, awaitingFix)
            putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
          }
          aiActivityLauncher.launch(intent)
        },
        onAutoRetryApiFix = { projName, baseDir, combinedPrompt ->
          requestAiEditorViaMainActivity(baseDir, projName, combinedPrompt, isAutoRetryAttempt = true)
        },
        onUpdateAutoFixIndicator = { updateAutoFixModeIndicator() }
      )
      return
    }

    val wasAssemblyTask = tasks.orEmpty().any { it?.contains("assemble", ignoreCase = true) == true }
    if (!wasAssemblyTask) {
      outcomeCoordinator.showManualBuildFailedDialog(capturedLog, currentProjectName, projectsBaseDirPath)
      return
    }

    if (AutoFixStateManager.canAttemptAutoFix() &&
      currentProjectName != null &&
      projectsBaseDirPath != null &&
      AutoFixStateManager.consumeAttempt()
    ) {
      val attemptsMade = AutoFixStateManager.MAX_GLOBAL_AUTO_FIX_ATTEMPTS - AutoFixStateManager.autoFixAttemptsRemainingGlobal
      Toast.makeText(this, "Auto-fixing build error (Attempt $attemptsMade/${AutoFixStateManager.MAX_GLOBAL_AUTO_FIX_ATTEMPTS})...", Toast.LENGTH_SHORT).show()
      val combinedPrompt = """
        Original App Description:
        ${AutoFixStateManager.initialAppDescriptionForGlobalAutoFix}

        ---
        Please analyze the original app description and the following build failure. Modify the code to fix the build error while adhering to the original app goals:
        ${getString(R.string.ai_fix_failure_prefix)}$capturedLog
      """.trimIndent()
      requestAiEditorViaMainActivity(projectsBaseDirPath, currentProjectName, combinedPrompt, isAutoRetryAttempt = true)
      return
    }

    AutoFixStateManager.disableAutoFixMode()
    updateAutoFixModeIndicator()
    outcomeCoordinator.showManualBuildFailedDialog(capturedLog, currentProjectName, projectsBaseDirPath)
  }

  fun installBuiltApkWithBackgroundSupport(apkFile: File) {
    runOnUiThread {
      if (!apkFile.exists()) {
        Toast.makeText(this, "Build OK, but couldn't find APK to install.", Toast.LENGTH_LONG).show()
        return@runOnUiThread
      }
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      AutoFixStateManager.disableAutoFixMode()
      updateAutoFixModeIndicator()

      if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
        pendingApkToInstall = null
        outcomeCoordinator.cancelBuildReadyInstallNotification()
        Toast.makeText(this, "Build successful! Installing app...", Toast.LENGTH_SHORT).show()
        installApk(apkFile)
        return@runOnUiThread
      }

      val canPopOverOtherApps = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(this)
      if (canPopOverOtherApps) {
        pendingApkToInstall = null
        outcomeCoordinator.showBuildReadyInstallNotification(apkFile, alreadyTriggeredOverlay = true)
        runCatching { installApk(apkFile) }.onFailure { pendingApkToInstall = apkFile }
      } else {
        pendingApkToInstall = apkFile
        outcomeCoordinator.showBuildReadyInstallNotification(apkFile, alreadyTriggeredOverlay = false)
      }
    }
  }

  fun handleAutoFixBuildSuccess(tasks: List<String?>) {
    if (tasks.any { it?.contains("assemble", ignoreCase = true) == true }) {
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      AutoFixStateManager.disableAutoFixMode()
      updateAutoFixModeIndicator()
    }
  }

  fun shouldDeferInstallForAutoTests(): Boolean {
    if (isCacheWarmupBuild || isExportingShareableApk || isRunningPostAssemblyAutoTests) return false
    if (!AppCoderSettingsStore(this).autoTestGeneratedApps) return false
    val projectDir = runCatching { ProjectManagerImpl.getInstance().projectDir }.getOrNull()
    return AutoTestFlowCoordinator.hasUnitTestsToRun(projectDir)
  }

  fun startPostAssemblyAutoTests() {
    skipNextQuickRunInstall = true
    isRunningPostAssemblyAutoTests = true
    lifecycleScope.launch(Dispatchers.Main) {
      Toast.makeText(this@EditorHandlerActivity, "Build OK! Running automated unit tests...", Toast.LENGTH_SHORT).show()
      delay(POST_ASSEMBLY_AUTO_TEST_DELAY_MS)
      if (isFinishing || isDestroyed || !isRunningPostAssemblyAutoTests) return@launch

      val buildService = Lookup.getDefault().lookup(BuildService.KEY_BUILD_SERVICE)
      if (buildService == null) {
        isRunningPostAssemblyAutoTests = false
        installCompiledApkNow()
        return@launch
      }
      try {
        buildService.executeTasks(AutoTestConfig.GRADLE_UNIT_TEST_TASK)
      } catch (t: Throwable) {
        Log.e(TAG, "Failed to start automated unit tests; falling back to APK install.", t)
        isRunningPostAssemblyAutoTests = false
        installCompiledApkNow()
      }
    }
  }

  fun handleAutoTestBuildSuccess() {
    isRunningPostAssemblyAutoTests = false
    val activeVersionKey = ProjectVersionSnapshotter.snapshotVerifiedBuildIfNeeded(this)
    val appName = runCatching { ProjectManagerImpl.getInstance().projectDir.name.substringBeforeLast("_v") }.getOrNull()
    if (!appName.isNullOrBlank()) {
      val settings = AppCoderSettingsStore(this)
      val targetVer = activeVersionKey ?: settings.getLastSelectedVersion(appName)
      if (!targetVer.isNullOrBlank()) {
        settings.clearVersionError(appName, targetVer)
      }
    }
    showPostBuildShareOffer(activeVersionKey)

    shouldAutoBuildOnInit = false
    pendingInstallAfterAutoBuild = false
    AutoFixStateManager.disableAutoFixMode()
    updateAutoFixModeIndicator()
    flashSuccess(R.string.build_status_sucess)
    installCompiledApkNow()
  }

  private fun installCompiledApkNow() {
    lifecycleScope.launch {
      val apkFile = outcomeCoordinator.findLatestApk()
      if (apkFile != null) {
        installBuiltApkWithBackgroundSupport(apkFile)
      } else {
        Toast.makeText(this@EditorHandlerActivity, "Build OK, but couldn't find APK to install.", Toast.LENGTH_LONG).show()
      }
    }
  }

  fun handleShareableApkBuildSuccess(tasks: List<String?>) {
    skipNextQuickRunInstall = true
    isExportingShareableApk = false
    shouldAutoBuildOnInit = false
    outcomeCoordinator.handleShareableApkReady(exportShareableAppName, exportShareableVersionKey)
  }

  fun handleCacheWarmupBuildSuccess() {
    skipNextQuickRunInstall = true
    isCacheWarmupBuild = false
    shouldAutoBuildOnInit = false
    pendingInstallAfterAutoBuild = false
    allowOpenedFilesCacheWrites.set(false)
    warmupCoordinator.handleWarmupSuccess()
  }

  fun showPostBuildShareOffer(verifiedVersionKey: String?) {
    outcomeCoordinator.showPostBuildShareOffer(binding.root, verifiedVersionKey) { appName, versionKey ->
      isExportingShareableApk = true
      exportShareableAppName = appName
      exportShareableVersionKey = versionKey
      initiateAutoQuickRun()
    }
  }

  override fun onApkInstallationFailed(statusCode: Int, statusMessage: String) {
    super.onApkInstallationFailed(statusCode, statusMessage)
    AutoFixStateManager.disableAutoFixMode()
    updateAutoFixModeIndicator()
    outcomeCoordinator.showApkInstallationFailedDialog(statusCode, statusMessage)
  }

  override fun onNewIntent(intent: Intent?) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIntentExtras(intent)

    if (isCacheWarmupBuild) {
      hasTriggeredInitialAutoBuild = false
      shouldAutoBuildOnInit = true
      shouldInitialize = true
      initializeProject()
      return
    }
    if (shouldAutoBuildOnInit && !hasTriggeredInitialAutoBuild && !editorViewModel.isInitializing) {
      hasTriggeredInitialAutoBuild = true
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = true
      lifecycleScope.launch(Dispatchers.Main) {
        delay(500L)
        if (!isDestroyed && !isFinishing) {
          invalidateOptionsMenu()
          initiateAutoQuickRun()
        }
      }
    }
  }

  override fun onProjectInitialized(result: InitializeResult) {
    super.onProjectInitialized(result)
  }

  override fun postProjectInit(isSuccessful: Boolean, failure: TaskExecutionResult.Failure?) {
    super.postProjectInit(isSuccessful, failure)
    if (!isSuccessful && isCacheWarmupBuild) {
      isCacheWarmupBuild = false
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      allowOpenedFilesCacheWrites.set(false)
      warmupCoordinator.handleWarmupFailed(
        "Initial build setup did not finish — opening AppCoder AI. You can retry anytime in ⚙ Settings.",
        openAiHome = true
      )
      return
    }

    if (isSuccessful && shouldAutoBuildOnInit && !hasTriggeredInitialAutoBuild) {
      hasTriggeredInitialAutoBuild = true
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = true
      lifecycleScope.launch(Dispatchers.Main) {
        invalidateOptionsMenu()
        delay(600L)
        if (isDestroyed || isFinishing) return@launch
        editorBottomSheet?.state = BottomSheetBehavior.STATE_EXPANDED
        initiateAutoQuickRun()
      }
    }
  }

  // =========================================================================
  // Editor Tabs, Files & Save Management
  // =========================================================================

  override fun saveOpenedFiles() {
    if (!allowOpenedFilesCacheWrites.get() || runCatching { ProjectManagerImpl.getInstance().projectDir }.isFailure) {
      isOpenedFilesSaved.set(true)
      return
    }
    writeOpenedFilesCache(getOpenedFiles(), getCurrentEditor()?.editor?.file)
  }

  private fun writeOpenedFilesCache(openedFiles: List<OpenedFile>, selectedFile: File?) {
    if (!allowOpenedFilesCacheWrites.get() || runCatching { ProjectManagerImpl.getInstance().projectDir }.isFailure) {
      isOpenedFilesSaved.set(true)
      return
    }
    if (selectedFile == null || openedFiles.isEmpty()) {
      editorViewModel.writeOpenedFiles(null)
      editorViewModel.openedFilesCache = null
      isOpenedFilesSaved.set(true)
      return
    }
    val cache = OpenedFilesCache(selectedFile = selectedFile.absolutePath, allFiles = openedFiles)
    editorViewModel.writeOpenedFiles(cache)
    editorViewModel.openedFilesCache = if (!isDestroying) cache else null
    isOpenedFilesSaved.set(true)
  }

  private fun onReadOpenedFilesCache(cache: OpenedFilesCache?) {
    cache ?: return
    lifecycleScope.launch(Dispatchers.Main) {
      cache.allFiles.forEach { file -> openFile(File(file.filePath), file.selection) }
      openFile(File(cache.selectedFile))
    }
  }

  override fun onPrepareOptionsMenu(menu: Menu): Boolean {
    prepareOptionsMenu(menu)
    return true
  }

  @SuppressLint("RestrictedApi")
  override fun onCreateOptionsMenu(menu: Menu): Boolean {
    if (menu is MenuBuilder) menu.setOptionalIconsVisible(true)
    val data = createToolbarActionData()
    ActionsRegistry.getInstance().fillMenu(FillMenuParams(data, Location.EDITOR_TOOLBAR, menu))
    return true
  }

  open fun prepareOptionsMenu(menu: Menu) {
    val data = createToolbarActionData()
    ActionsRegistry.getInstance().getActions(Location.EDITOR_TOOLBAR).forEach { (_, action) ->
      menu.findItem(action.itemId)?.let { item ->
        action.prepare(data)
        item.isVisible = action.visible
        item.isEnabled = action.enabled
        item.title = action.label
        item.icon = action.icon?.mutate()?.apply {
          colorFilter = action.createColorFilter(data)
          alpha = if (action.enabled) 255 else 76
        }
        var showAsAction = action.getShowAsActionFlags(data)
        if (showAsAction == -1) {
          showAsAction = if (action.icon != null) MenuItem.SHOW_AS_ACTION_IF_ROOM else MenuItem.SHOW_AS_ACTION_NEVER
        }
        if (!action.enabled) showAsAction = MenuItem.SHOW_AS_ACTION_NEVER
        item.setShowAsAction(showAsAction)
        action.createActionView(data)?.let { item.actionView = it }
      }
    }
    content.editorToolbar.updateMenuDisplay()
  }

  private fun createToolbarActionData(): ActionData = ActionData().apply {
    val currentEditor = getCurrentEditor()
    put(Context::class.java, this@EditorHandlerActivity)
    put(CodeEditorView::class.java, currentEditor)
    if (currentEditor != null) {
      put(IDEEditor::class.java, currentEditor.editor)
      put(File::class.java, currentEditor.file)
    }
  }

  override fun getCurrentEditor(): CodeEditorView? =
    if (editorViewModel.getCurrentFileIndex() != -1) getEditorAtIndex(editorViewModel.getCurrentFileIndex()) else null

  override fun getEditorAtIndex(index: Int): CodeEditorView? =
    if (index in 0 until content.editorContainer.childCount) content.editorContainer.getChildAt(index) as? CodeEditorView else null

  override fun openFileAndSelect(file: File, selection: Range?) {
    openFile(file, selection)
    getEditorForFile(file)?.editor?.also { editor ->
      editor.postInLifecycle {
        if (selection == null) {
          editor.setSelection(0, 0)
          return@postInLifecycle
        }
        editor.validateRange(selection)
        editor.setSelection(selection)
      }
    }
  }

  override fun openFile(file: File, selection: Range?): CodeEditorView? {
    val range = selection ?: Range.NONE
    if (ImageUtils.isImage(file)) {
      openImage(this, file)
      return null
    }
    val index = openFileAndGetIndex(file, range)
    if (index < 0) return null
    val tab = content.tabs.getTabAt(index)
    if (tab != null && !tab.isSelected) tab.select()
    editorViewModel.startDrawerOpened = false
    editorViewModel.displayedFileIndex = index
    return runCatching { getEditorAtIndex(index) }.getOrNull()
  }

  override fun openFileAndGetIndex(file: File, selection: Range?): Int {
    val openedFileIndex = findIndexOfEditorByFile(file)
    if (openedFileIndex != -1) {
      editorViewModel.displayedFileIndex = openedFileIndex
      return openedFileIndex
    }
    if (!file.exists()) {
      flashError("Error: File not found ${file.name}")
      return -1
    }
    if (!file.canRead()) {
      flashError("Error: Cannot read file ${file.name}")
      return -1
    }

    val position = editorViewModel.getOpenedFileCount()
    val editor = CodeEditorView(this, file, selection ?: Range.NONE).apply {
      layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }
    content.editorContainer.addView(editor)
    content.tabs.addTab(content.tabs.newTab())
    editorViewModel.addFile(file)
    updateTabs()
    return position
  }

  override fun getEditorForFile(file: File): CodeEditorView? {
    for (i in 0 until content.editorContainer.childCount) {
      val editor = content.editorContainer.getChildAt(i) as? CodeEditorView
      if (file == editor?.file) return editor
    }
    return null
  }

  override fun findIndexOfEditorByFile(file: File?): Int {
    if (file == null) return -1
    for (i in 0 until editorViewModel.getOpenedFileCount()) {
      if (editorViewModel.getOpenedFile(i) == file) return i
    }
    return -1
  }

  override fun saveAllAsync(
    notify: Boolean,
    requestSync: Boolean,
    processResources: Boolean,
    progressConsumer: ((Int, Int) -> Unit)?,
    runAfter: (() -> Unit)?
  ) {
    lifecycleScope.launch {
      saveAll(notify, requestSync, processResources, progressConsumer)
      runAfter?.let { withContext(Dispatchers.Main) { it.invoke() } }
    }
  }

  override suspend fun saveAll(
    notify: Boolean,
    requestSync: Boolean,
    processResources: Boolean,
    progressConsumer: ((Int, Int) -> Unit)?
  ): Boolean {
    val result = saveAllResult(progressConsumer)
    withContext(Dispatchers.Main) {
      if (notify) flashSuccess(R.string.all_saved)
      if (result.gradleSaved && requestSync) editorViewModel.isSyncNeeded = true
    }
    if (processResources) {
      withContext(Dispatchers.IO) { ProjectManagerImpl.getInstance().generateSources() }
    }
    return result.gradleSaved
  }

  override suspend fun saveAllResult(progressConsumer: ((Int, Int) -> Unit)?): SaveResult = performFileSave {
    val result = SaveResult()
    for (i in 0 until editorViewModel.getOpenedFileCount()) {
      saveResultInternal(i, result)
      withContext(Dispatchers.Main.immediate) {
        progressConsumer?.invoke(i + 1, editorViewModel.getOpenedFileCount())
      }
    }
    result
  }

  override suspend fun saveResult(index: Int, result: SaveResult) {
    performFileSave { saveResultInternal(index, result) }
  }

  private suspend fun saveResultInternal(index: Int, result: SaveResult): Boolean {
    if (index < 0 || index >= editorViewModel.getOpenedFileCount()) return false
    val editorView = getEditorAtIndex(index) ?: return false
    val fileName = editorView.file?.name ?: return false
    val modified = editorView.isModified
    if (!editorView.save()) return false

    if (modified) {
      runCatching {
        File(ProjectManagerImpl.getInstance().projectDir, ".appcoder_needs_snapshot").writeText("manual")
      }
    }

    if (modified && (fileName.endsWith(".gradle", true) || fileName.endsWith(".gradle.kts", true))) result.gradleSaved = true
    if (modified && fileName.endsWith(".xml", true)) result.xmlSaved = true

    withContext(Dispatchers.Main.immediate) {
      editorViewModel.areFilesModified = hasUnsavedFiles()
      val tab = content.tabs.getTabAt(index)
      if (tab?.text?.startsWith('*') == true) tab.text = tab.text!!.substring(1)
    }
    return true
  }

  private fun hasUnsavedFiles() =
    (0 until editorViewModel.getOpenedFileCount()).any { getEditorAtIndex(it)?.isModified == true }

  private suspend inline fun <T : Any?> performFileSave(crossinline action: suspend () -> T): T {
    withContext(Dispatchers.Main.immediate) { editorViewModel.areFilesSaving = true }
    return try {
      action()
    } finally {
      withContext(Dispatchers.Main.immediate) { editorViewModel.areFilesSaving = false }
    }
  }

  override fun areFilesModified(): Boolean = editorViewModel.areFilesModified
  override fun areFilesSaving(): Boolean = editorViewModel.areFilesSaving

  override fun closeFile(index: Int, runAfter: () -> Unit) {
    if (index < 0 || index >= editorViewModel.getOpenedFileCount()) {
      runOnUiThread(runAfter)
      return
    }
    val editor = getEditorAtIndex(index)
    if (editor?.isModified == true) {
      notifyFilesUnsaved(listOf(editor)) { closeFile(index, runAfter) }
      return
    }
    editor?.close()
    editorViewModel.removeFile(index)
    content.tabs.removeTabAt(index)
    if (index < content.editorContainer.childCount) content.editorContainer.removeViewAt(index)
    editorViewModel.areFilesModified = hasUnsavedFiles()
    updateTabs()
    runOnUiThread(runAfter)
  }

  override fun closeOthers() {
    if (editorViewModel.getOpenedFileCount() <= 1) return
    val currentEditorIndex = editorViewModel.getCurrentFileIndex()
    val unsavedEditors = (0 until editorViewModel.getOpenedFileCount())
      .filter { it != currentEditorIndex }
      .mapNotNull { getEditorAtIndex(it) }
      .filter { it.isModified }

    if (unsavedEditors.isNotEmpty()) {
      notifyFilesUnsaved(unsavedEditors) { closeOthers() }
      return
    }

    for (i in editorViewModel.getOpenedFileCount() - 1 downTo 0) {
      if (i == currentEditorIndex) continue
      getEditorAtIndex(i)?.close()
      editorViewModel.removeFile(i)
      content.tabs.removeTabAt(i)
      if (i < content.editorContainer.childCount) content.editorContainer.removeViewAt(i)
    }
    editorViewModel.areFilesModified = hasUnsavedFiles()
    updateTabs()
  }

  override fun closeAll(runAfter: () -> Unit) {
    val unsavedEditors = (0 until editorViewModel.getOpenedFileCount())
      .mapNotNull { getEditorAtIndex(it) }
      .filter { it.isModified }

    if (unsavedEditors.isNotEmpty()) {
      notifyFilesUnsaved(unsavedEditors) { closeAll(runAfter) }
      return
    }
    for (i in 0 until editorViewModel.getOpenedFileCount()) getEditorAtIndex(i)?.close()
    editorViewModel.removeAllFiles()
    content.tabs.removeAllTabs()
    content.editorContainer.removeAllViews()
    editorViewModel.areFilesModified = false
    runOnUiThread(runAfter)
  }

  override fun getOpenedFiles() = editorViewModel.getOpenedFiles().mapNotNull { file ->
    val editor = getEditorForFile(file)?.editor ?: return@mapNotNull null
    OpenedFile(file.absolutePath, editor.cursorLSPRange)
  }

  private fun notifyFilesUnsaved(unsavedEditors: List<CodeEditorView>, invokeAfter: () -> Unit) {
    if (isDestroying) {
      unsavedEditors.forEach { it.markAsSaved() }
      runOnUiThread(invokeAfter)
      return
    }
    val mappedFilePaths = unsavedEditors.mapNotNull { it.file?.absolutePath }
    if (mappedFilePaths.isEmpty()) {
      unsavedEditors.forEach { it.markAsSaved() }
      runOnUiThread(invokeAfter)
      return
    }
    DialogUtils.newYesNoDialog(
      context = this,
      title = getString(R.string.title_files_unsaved),
      message = getString(R.string.msg_files_unsaved, TextUtils.join("\n", mappedFilePaths)),
      positiveClickListener = { dialog, _ ->
        dialog.dismiss()
        saveAllAsync(notify = true, requestSync = false, processResources = false, runAfter = invokeAfter)
      },
      negativeClickListener = { dialog, _ ->
        dialog.dismiss()
        unsavedEditors.forEach { it.markAsSaved() }
        runOnUiThread(invokeAfter)
      }
    ).apply { setCancelable(false) }.show()
  }

  @Subscribe(threadMode = ThreadMode.MAIN)
  fun onFileRenamed(event: FileRenameEvent) {
    val index = findIndexOfEditorByFile(event.file)
    if (index !in 0 until content.tabs.tabCount) return
    val editor = getEditorAtIndex(index) ?: return
    editorViewModel.updateFile(index, event.newFile)
    editor.updateFile(event.newFile)
    updateTabs()
  }

  @Subscribe(threadMode = ThreadMode.MAIN)
  fun onDocumentChange(event: DocumentChangeEvent) {
    editorViewModel.areFilesModified = true
    val index = findIndexOfEditorByFile(event.file.toFile())
    if (index == -1) return
    val tab = content.tabs.getTabAt(index) ?: return
    if (tab.text?.startsWith('*') == true) return
    tab.text = "*${tab.text}"
  }

  private fun updateTabs() {
    lifecycleScope.launch(Dispatchers.Default) {
      val files = editorViewModel.getOpenedFiles()
      if (files.isEmpty() && content.tabs.tabCount == 0) return@launch

      val dupliCount = mutableMapOf<String, Int>()
      val names = MutableIntObjectMap<Pair<String, Int>>()
      val nameBuilder = UniqueNameBuilder<File>("", File.separator)

      files.forEach { file ->
        dupliCount[file.name] = (dupliCount[file.name] ?: 0) + 1
        nameBuilder.addPath(file, file.path)
      }

      for (index in files.indices) {
        val file = files.getOrNull(index) ?: continue
        val isModified = getEditorForFile(file)?.isModified ?: false
        var name = if ((dupliCount[file.name] ?: 0) > 1) nameBuilder.getShortPath(file) else file.name
        if (isModified) name = "*$name"
        names.put(index, name to FileExtension.Factory.forFile(file).icon)
      }

      withContext(Dispatchers.Main) {
        val countToUpdate = min(content.tabs.tabCount, files.size)
        for (i in 0 until countToUpdate) {
          val tab = content.tabs.getTabAt(i) ?: continue
          val nameAndIcon = names.get(i) ?: continue
          tab.icon = ResourcesCompat.getDrawable(resources, nameAndIcon.second, theme)
          tab.text = nameAndIcon.first
        }
      }
    }
  }

  fun clearCapturedBuildLog() {
    wasBuildCancelledByUser = false
    buildLogBuilder.clear()
  }

  fun captureBuildLogLine(line: String) {
    buildLogBuilder.append(line).append("\n")
  }
}