// File: com/itsaky/androidide/activities/editor/EditorHandlerActivity.kt
package com.itsaky.androidide.activities.editor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.appcompat.view.menu.MenuBuilder
import androidx.collection.MutableIntObjectMap
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.GravityCompat
import androidx.lifecycle.lifecycleScope
import com.blankj.utilcode.util.ImageUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.tabs.TabLayout
import com.itsaky.androidide.R
import com.itsaky.androidide.actions.ActionData
import com.itsaky.androidide.actions.ActionItem.Location
import com.itsaky.androidide.actions.ActionsRegistry
import com.itsaky.androidide.actions.FillMenuParams
import com.itsaky.androidide.activities.MainActivity
import com.itsaky.androidide.dialogs.AiSessionLogStore
import com.itsaky.androidide.dialogs.AutoFixStateManager
import com.itsaky.androidide.dialogs.FileEditorActivity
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
import com.itsaky.androidide.models.FileExtension
import com.itsaky.androidide.models.OpenedFile
import com.itsaky.androidide.models.OpenedFilesCache
import com.itsaky.androidide.models.Range
import com.itsaky.androidide.models.SaveResult
import com.itsaky.androidide.projects.android.AndroidModule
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
import kotlin.math.roundToInt

open class EditorHandlerActivity : ProjectHandlerActivity(), IEditorHandler {

  protected val isOpenedFilesSaved = AtomicBoolean(false)
  private val buildLogBuilder = StringBuilder()
  private val allowOpenedFilesCacheWrites = AtomicBoolean(true)

  private var shouldAutoBuildOnInit = false
  private var hasTriggeredInitialAutoBuild = false
  private var pendingInstallAfterAutoBuild = false
  private var pendingApkToInstall: File? = null

  @Volatile
  private var wasBuildCancelledByUser = false
  @Volatile
  private var skipNextQuickRunInstall = false
  var isExportingShareableApk: Boolean = false
    private set

  var isCacheWarmupBuild: Boolean = false
    private set

  var isRunningPostAssemblyAutoTests: Boolean = false
    private set

  private var hasShownWarmupPopup: Boolean = false

  private var firstAutoBuildDialog: androidx.appcompat.app.AlertDialog? = null

  fun consumeSkipNextInstall(): Boolean {
    val shouldSkip = skipNextQuickRunInstall
    skipNextQuickRunInstall = false
    return shouldSkip
  }
  private var exportShareableVersionKey: String? = null
  private var exportShareableAppName: String? = null

  private enum class AiSplitState {
    HIDDEN,
    AI_COLLAPSED_LEFT,
    AI_EXPANDED_LEFT
  }

  private var currentAiSplitState = AiSplitState.HIDDEN
  private var showingAiLogTabInSplit = false
  private var selectedSplitTabIndex = 2 // Default to Result

  companion object {
    private const val DEBUG_TAG = "AutoFixDebug"
    private const val TAG = "EditorHandlerActivity"
    private const val AI_FIX_RUN_DELAY_MS = 1200L
    private const val POST_ASSEMBLY_AUTO_TEST_DELAY_MS = 350L

    const val EXTRA_AUTO_BUILD_PROJECT = "com.itsaky.androidide.AUTO_BUILD_PROJECT"
    const val EXTRA_EXPORT_SHAREABLE_APK = "com.itsaky.androidide.EXPORT_SHAREABLE_APK"
    const val EXTRA_EXPORT_VERSION_KEY = "com.itsaky.androidide.EXPORT_VERSION_KEY"
    const val EXTRA_EXPORT_APP_NAME = "com.itsaky.androidide.EXPORT_APP_NAME"
    const val EXTRA_INSTALL_PENDING_APK = "com.itsaky.androidide.INSTALL_PENDING_APK"
    const val EXTRA_IS_CACHE_WARMUP_BUILD = "com.itsaky.androidide.IS_CACHE_WARMUP_BUILD"
    private const val BUILD_READY_CHANNEL_ID = "appcoder_build_ready_install"
    private const val BUILD_READY_NOTIFICATION_ID = 4401

    private const val EXTRA_REQUEST_AI_EDITOR = "com.itsaky.androidide.REQUEST_AI_EDITOR"
    private const val EXTRA_AI_PROJECTS_ROOT_OVERRIDE = "com.itsaky.androidide.AI_PROJECTS_ROOT_OVERRIDE"
  }

  val isAutoFixModeActivePublic: Boolean
    get() = AutoFixStateManager.isAutoFixModeGloballyActive

  private val aiActivityLauncher: ActivityResultLauncher<Intent> =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      val data: Intent? = result.data
      if (result.resultCode == Activity.RESULT_OK && data != null) {
        val projectPathFromResult = data.getStringExtra(FileEditorActivity.RESULT_EXTRA_PROJECT_PATH)
        if (projectPathFromResult.isNullOrBlank()) {
          AutoFixStateManager.disableAutoFixMode()
          updateAutoFixModeIndicator()
          return@registerForActivityResult
        }
        updateAutoFixModeIndicator()
      } else {
        AutoFixStateManager.disableAutoFixMode()
        updateAutoFixModeIndicator()
      }
    }

  override fun doOpenFile(file: File, selection: Range?) { openFileAndSelect(file, selection) }
  override fun doCloseAll(runAfter: () -> Unit) { closeAll(runAfter) }
  override fun provideCurrentEditor(): CodeEditorView? { return getCurrentEditor() }
  override fun provideEditorAt(index: Int): CodeEditorView? { return getEditorAtIndex(index) }

  override fun preDestroy() {
    dismissFirstAutoBuildPopup()
    super.preDestroy()
    allowOpenedFilesCacheWrites.set(false)
    editorViewModel.removeAllFiles()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    mBuildEventListener.setActivity(this)
    super.onCreate(savedInstanceState)

    handleIntentExtras(intent)
    setupAiButtonsAndSplitPanel()

    editorViewModel._displayedFile.observe(this) { this.content.editorContainer.displayedChild = it }
    editorViewModel._startDrawerOpened.observe(this) { opened ->
      this.binding.editorDrawerLayout.apply {
        if (opened) openDrawer(GravityCompat.START) else closeDrawer(GravityCompat.START)
      }
    }
    editorViewModel._filesModified.observe(this) { invalidateOptionsMenu() }
    editorViewModel._filesSaving.observe(this) { invalidateOptionsMenu() }

    editorViewModel.observeFiles(this) {
      if (!allowOpenedFilesCacheWrites.get()) return@observeFiles
      val projectIsOpen = try {
        ProjectManagerImpl.getInstance().projectDir
        true
      } catch (_: IllegalStateException) {
        false
      }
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

  private fun <T : TreeSitterLanguage> safeRegister(
    type: String,
    factory: TreeSitterLanguage.Factory<T>
  ) {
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
    if (isExportingShareableApk) {
      intent.removeExtra(EXTRA_EXPORT_SHAREABLE_APK)
    }

    isCacheWarmupBuild = intent.getBooleanExtra(EXTRA_IS_CACHE_WARMUP_BUILD, false)
    if (isCacheWarmupBuild) {
      intent.removeExtra(EXTRA_IS_CACHE_WARMUP_BUILD)
      hasShownWarmupPopup = false
    }

    if (autoBuild) {
      intent.removeExtra(EXTRA_AUTO_BUILD_PROJECT)
      shouldAutoBuildOnInit = true
      hasTriggeredInitialAutoBuild = false
      binding.root.post {
        setAiSplitState(AiSplitState.AI_COLLAPSED_LEFT)
        editorBottomSheet?.state = BottomSheetBehavior.STATE_EXPANDED
        if (isCacheWarmupBuild && !hasShownWarmupPopup && !isFinishing && !isDestroyed) {
          hasShownWarmupPopup = true
          showFirstAutoBuildPopup()
        }
      }
    } else {
      shouldAutoBuildOnInit = false
      AutoFixStateManager.disableAutoFixMode()
    }
  }

  private fun applyCyberpunkButtonStyle(button: android.widget.Button) {
    val density = resources.displayMetrics.density
    val drawable = android.graphics.drawable.GradientDrawable(
      android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
      intArrayOf(
        Color.parseColor("#9D4EDD"), // Cyberpunk Lila / Purple
        Color.parseColor("#FF007F"), // Neon Pink
        Color.parseColor("#00F0FF")  // Cyber Cyan / Blue
      )
    ).apply {
      cornerRadius = 12f * density
      setStroke((1.5f * density).roundToInt(), Color.parseColor("#80FFFFFF"))
    }
    button.backgroundTintList = null
    button.background = drawable
    button.setTextColor(Color.WHITE)
  }

  fun updateBuildButtonsVisualState(isBuildActive: Boolean) {
    runOnUiThread {
      // Build & Run button: Green when idle, Greyed out when build is running
      content.btnBuildAndRunLabeled.isEnabled = !isBuildActive
      content.btnBuildAndRunLabeled.alpha = if (isBuildActive) 0.4f else 1.0f
      content.btnBuildAndRunLabeled.backgroundTintList = android.content.res.ColorStateList.valueOf(
        if (isBuildActive) Color.parseColor("#455A64") else Color.parseColor("#00C853")
      )

      // Stop Build button: Bright Red when build is running, Greyed out when idle
      content.btnStopBuildLabeled.isEnabled = isBuildActive
      content.btnStopBuildLabeled.alpha = if (isBuildActive) 1.0f else 0.4f
      content.btnStopBuildLabeled.backgroundTintList = android.content.res.ColorStateList.valueOf(
        if (isBuildActive) Color.parseColor("#FF1744") else Color.parseColor("#455A64")
      )
    }
  }

  private fun setupAiButtonsAndSplitPanel() {
    content.aiSplitTabs.getTabAt(2)?.select()

    // Style the AI Menu buttons with the Cyberpunk Lila-Pink-Blue gradient
    applyCyberpunkButtonStyle(content.btnToggleAiSplitPanel)
    applyCyberpunkButtonStyle(content.aiSplitOpenFullSetupBtn)

    // Observe build/init state so Build & Stop buttons dynamically switch colors
    editorViewModel._isBuildInProgress.observe(this) { inProgress ->
      val active = inProgress == true || editorViewModel.isInitializing
      updateBuildButtonsVisualState(active)
    }
    editorViewModel._isInitializing.observe(this) { init ->
      val active = init == true || editorViewModel.isBuildInProgress
      updateBuildButtonsVisualState(active)
    }
    updateBuildButtonsVisualState(editorViewModel.isBuildInProgress || editorViewModel.isInitializing)

    content.btnToggleAiSplitPanel.setOnClickListener {
      val next = when (currentAiSplitState) {
        AiSplitState.HIDDEN -> AiSplitState.AI_COLLAPSED_LEFT
        AiSplitState.AI_COLLAPSED_LEFT, AiSplitState.AI_EXPANDED_LEFT -> AiSplitState.HIDDEN
      }
      setAiSplitState(next)
    }

    content.btnBuildAndRunLabeled.setOnClickListener {
      wasBuildCancelledByUser = false
      pendingInstallAfterAutoBuild = true
      pendingApkToInstall = null
      cancelBuildReadyInstallNotification()
      updateBuildButtonsVisualState(true)
      editorBottomSheet?.state = BottomSheetBehavior.STATE_EXPANDED
      initiateAutoQuickRun()
    }

    content.btnStopBuildLabeled.setOnClickListener {
      requestCancelCurrentBuild()
      updateBuildButtonsVisualState(false)
    }

    content.aiSplitOpenFullSetupBtn.setOnClickListener {
      openCurrentProjectInAiMenu()
    }

    // Generation is already finished in the Build menu — keep the Stop AI button hidden here
    content.aiSplitStopAiBtn.visibility = View.GONE

    content.aiSplitHeader.setOnClickListener {
      val next = when (currentAiSplitState) {
        AiSplitState.AI_COLLAPSED_LEFT -> AiSplitState.AI_EXPANDED_LEFT
        AiSplitState.AI_EXPANDED_LEFT -> AiSplitState.AI_COLLAPSED_LEFT
        AiSplitState.HIDDEN -> AiSplitState.AI_COLLAPSED_LEFT
      }
      setAiSplitState(next)
    }

    content.aiSplitContentText.setOnClickListener {
      if (currentAiSplitState == AiSplitState.AI_COLLAPSED_LEFT) {
        setAiSplitState(AiSplitState.AI_EXPANDED_LEFT)
      }
    }

    content.buildPeekOverlay.setOnClickListener {
      val next = if (currentAiSplitState == AiSplitState.HIDDEN) {
        AiSplitState.AI_COLLAPSED_LEFT
      } else {
        AiSplitState.AI_COLLAPSED_LEFT
      }
      setAiSplitState(next)
    }

    // Fold button: collapses from Expanded -> Collapsed -> Hidden (with arrow handle to reopen)
    content.aiSplitCloseBtn.setOnClickListener {
      val next = if (currentAiSplitState == AiSplitState.AI_EXPANDED_LEFT) {
        AiSplitState.AI_COLLAPSED_LEFT
      } else {
        AiSplitState.HIDDEN
      }
      setAiSplitState(next)
    }

    content.aiSplitCopyBtn.setOnClickListener {
      val txt = content.aiSplitContentText.text?.toString().orEmpty()
      if (txt.isNotBlank()) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Output", txt))
        Toast.makeText(this, "Copied to clipboard!", Toast.LENGTH_SHORT).show()
      }
    }

    content.aiSplitTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
      override fun onTabSelected(tab: TabLayout.Tab?) {
        selectedSplitTabIndex = tab?.position ?: 2
        refreshAiSplitPanelText()
      }
      override fun onTabUnselected(tab: TabLayout.Tab?) {}
      override fun onTabReselected(tab: TabLayout.Tab?) {}
    })

    AiSessionLogStore.conclusionText.observe(this) { refreshAiSplitPanelText() }
    AiSessionLogStore.logText.observe(this) { refreshAiSplitPanelText() }
    AiSessionLogStore.hasActiveAiSession.observe(this) { hasSession ->
      if (hasSession && currentAiSplitState == AiSplitState.HIDDEN && shouldAutoBuildOnInit) {
        setAiSplitState(AiSplitState.AI_COLLAPSED_LEFT)
      }
    }
  }

  private fun setAiSplitState(newState: AiSplitState) {
    currentAiSplitState = newState
    val screenWidth = resources.displayMetrics.widthPixels.takeIf { it > 0 } ?: 1080
    val dp44 = (44 * resources.displayMetrics.density).roundToInt()

    // NOTICE: We ONLY slide the editor viewContainer and bottomSheet.
    // Leaving editorAppBarLayout out prevents the build/run action buttons header from folding away!
    val slidingViews = listOf(content.viewContainer, content.bottomSheet)

    when (newState) {
      AiSplitState.HIDDEN -> {
        content.aiSplitPanel.visibility = View.GONE
        content.aiSplitTabs.visibility = View.GONE
        content.aiSplitSetupContainer.visibility = View.GONE
        content.buildPeekOverlay.visibility = View.GONE
        content.btnToggleAiSplitPanel.text = "▶ AI Menu"

        slidingViews.forEach { v ->
          v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
            marginStart = 0
            marginEnd = 0
          }
        }
      }

      AiSplitState.AI_COLLAPSED_LEFT -> {
        val leftWidth = (screenWidth * 0.36f).roundToInt()
        content.aiSplitPanel.visibility = View.VISIBLE
        content.aiSplitTabs.visibility = View.VISIBLE
        content.aiSplitSetupContainer.visibility = if (selectedSplitTabIndex == 0) View.VISIBLE else View.GONE

        content.aiSplitPanel.layoutParams = (content.aiSplitPanel.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams).apply {
          width = leftWidth
          gravity = android.view.Gravity.START
        }

        content.buildPeekOverlay.visibility = View.GONE
        content.btnToggleAiSplitPanel.text = "◀ Fold AI"

        slidingViews.forEach { v ->
          v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
            marginStart = leftWidth
            marginEnd = 0
          }
        }
      }

      AiSplitState.AI_EXPANDED_LEFT -> {
        val leftWidth = screenWidth - dp44
        content.aiSplitPanel.visibility = View.VISIBLE
        content.aiSplitTabs.visibility = View.VISIBLE

        content.aiSplitPanel.layoutParams = (content.aiSplitPanel.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams).apply {
          width = leftWidth
          gravity = android.view.Gravity.START
        }

        content.buildPeekOverlay.visibility = View.VISIBLE
        content.buildPeekOverlay.layoutParams = (content.buildPeekOverlay.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams).apply {
          width = dp44
          gravity = android.view.Gravity.END
        }
        content.btnToggleAiSplitPanel.text = "◀ Fold AI"

        slidingViews.forEach { v ->
          v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
            marginStart = leftWidth
            marginEnd = dp44
          }
        }
      }
    }
    refreshAiSplitPanelText()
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
    if (wasWarmup) {
      com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this).autoWarmupTriggeredOnce = false
      com.itsaky.androidide.appcoder.setup.SetupForegroundService.stop(this)
      cleanupWarmupProjectDirAsync()
    }
  }

  private fun requestCancelCurrentBuild() {
    try {
      val buildService = com.itsaky.androidide.lookup.Lookup.getDefault()
        .lookup(com.itsaky.androidide.projects.builder.BuildService.KEY_BUILD_SERVICE)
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

  private fun refreshAiSplitPanelText() {
    val tabName = when (selectedSplitTabIndex) {
      0 -> "Setup"
      1 -> "Log"
      else -> "Result"
    }
    content.aiSplitTitle.text = if (currentAiSplitState == AiSplitState.AI_COLLAPSED_LEFT) {
      "$tabName ▶ (Expand)"
    } else {
      "$tabName ◀ (Shrink)"
    }

    content.aiSplitSetupContainer.visibility = if (selectedSplitTabIndex == 0) View.VISIBLE else View.GONE

    when (selectedSplitTabIndex) {
      0 -> {
        val appName = AiSessionLogStore.appName.value.orEmpty()
        val model = AiSessionLogStore.modelName.value.orEmpty()
        content.aiSplitContentText.text =
          "Project: ${appName.ifBlank { "Current Project" }}\nModel: ${model.ifBlank { "Default" }}\n\nTap 'Open Full AI Setup' above to edit prompts or switch models."
      }
      1 -> {
        val rawLog = AiSessionLogStore.logText.value.orEmpty()
        if (rawLog.isBlank()) {
          content.aiSplitContentText.text = "No AI log recorded in this session yet."
        } else {
          content.aiSplitContentText.setText(com.itsaky.androidide.dialogs.AiLogColorizer.format(rawLog), android.widget.TextView.BufferType.SPANNABLE)
        }
      }
      else -> {
        val conclusion = AiSessionLogStore.conclusionText.value.orEmpty()
        val appName = AiSessionLogStore.appName.value.orEmpty()
        val model = AiSessionLogStore.modelName.value.orEmpty()
        content.aiSplitContentText.text = if (conclusion.isNotBlank()) {
          "App: $appName ($model)\n\nAI Conclusion:\n$conclusion"
        } else {
          "No AI conclusion yet."
        }
      }
    }
  }

  private fun colorizeSplitLog(rawLog: String): SpannableStringBuilder {
    val ssb = SpannableStringBuilder(rawLog)
    val lines = rawLog.split('\n')
    var offset = 0
    var activeColor: Int? = null
    for (line in lines) {
      val len = line.length
      val t = line.trim()
      when {
        t.startsWith("=== [SYSTEM PROMPT]") -> activeColor = Color.parseColor("#B388FF")
        t.startsWith("=== [USER PROMPT / CONTENT SENT]") -> activeColor = Color.parseColor("#4FC3F7")
        t.startsWith("=== [CONTENT RECEIVED / LLM RESULT]") -> activeColor = Color.parseColor("#81C784")
        t.startsWith("=== [CODE PATCH / FILE WRITE]") -> activeColor = Color.parseColor("#FFD54F")
        t.startsWith("=== [END ") -> activeColor = null
      }
      if (activeColor != null && len > 0) {
        ssb.setSpan(ForegroundColorSpan(activeColor), offset, offset + len, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
      offset += len + 1
    }
    return ssb
  }

  private fun openCurrentProjectInAiMenu() {
    val projectManager = ProjectManagerImpl.getInstance()
    val currentProjectFile: File? = try { projectManager.projectDir } catch (_: IllegalStateException) { null }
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
      if (!prefillName.isNullOrBlank()) {
        putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, prefillName)
      }
      if (!prefillDescription.isNullOrBlank()) {
        putExtra(FileEditorActivity.EXTRA_PREFILL_APP_DESCRIPTION, prefillDescription)
      }
      putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, isAutoRetryAttempt)
      addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    startActivity(intent)
    finish()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
  }

  override fun onPause() {
    super.onPause()
    if (!isOpenedFilesSaved.get()) { saveOpenedFiles() }
  }

  override fun onResume() {
    super.onResume()
    isOpenedFilesSaved.set(false)
    updateAutoFixModeIndicator()

    val queuedApk = pendingApkToInstall
    if (queuedApk != null) {
      pendingApkToInstall = null
      cancelBuildReadyInstallNotification()
      if (queuedApk.exists()) {
        installApk(queuedApk)
      }
    }
  }

  override fun onStart() {
    super.onStart()
    try { editorViewModel.getOrReadOpenedFilesCache(this::onReadOpenedFilesCache) }
    catch (err: Throwable) { log.error("Failed to reopen recently opened files", err) }
    updateAutoFixModeIndicator()
  }

  fun updateAutoFixModeIndicator() {
    val isActive = AutoFixStateManager.isAutoFixModeGloballyActive
    try {
      content.bottomSheet.setAutoFixIndicatorVisibility(isActive)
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
    val capturedLog = getCompleteCapturedBuildOutput()
    if (wasBuildCancelledByUser || isCancelledBuildOutput(capturedLog)) {
      wasBuildCancelledByUser = false
      pendingInstallAfterAutoBuild = false
      shouldAutoBuildOnInit = false
      isExportingShareableApk = false
      AutoFixStateManager.disableAutoFixMode()
      updateAutoFixModeIndicator()
      updateBuildButtonsVisualState(false)
      runOnUiThread {
        Toast.makeText(this, "Build cancelled.", Toast.LENGTH_SHORT).show()
      }
      return
    }

    if (isCacheWarmupBuild) {
      dismissFirstAutoBuildPopup()
      com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this).autoWarmupTriggeredOnce = false
      com.itsaky.androidide.appcoder.setup.SetupForegroundService.stop(this)
      isCacheWarmupBuild = false
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      allowOpenedFilesCacheWrites.set(false)
      cleanupWarmupProjectDirAsync()
      runOnUiThread {
        Toast.makeText(
          this,
          "Cache warm-up did not finish — you can retry anytime from Project Hub or ⚙ Settings.",
          Toast.LENGTH_LONG
        ).show()
        finish()
      }
      return
    }

    val projectManager = ProjectManagerImpl.getInstance()
    val currentProjectFile: File? = try { projectManager.projectDir } catch (_: IllegalStateException) { null }
    val currentProjectName: String? = currentProjectFile?.name?.substringBeforeLast("_v")
    val projectsBaseDirPath: String? = currentProjectFile?.parentFile?.absolutePath

    val isAutoTestFailure = isRunningPostAssemblyAutoTests ||
            com.itsaky.androidide.appcoder.testing.AutoTestFlowCoordinator.isAutoTestTaskList(tasks)
    if (isAutoTestFailure) {
      isRunningPostAssemblyAutoTests = false
      com.itsaky.androidide.appcoder.testing.AutoTestFlowCoordinator.handleTestFailure(
        activity = this,
        projectDir = currentProjectFile,
        capturedLog = capturedLog,
        onInstallAnyway = { installCompiledApkNow() },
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
          requestAiEditorViaMainActivity(
            projectsBaseDirPath = baseDir,
            prefillName = projName,
            prefillDescription = combinedPrompt,
            isAutoRetryAttempt = true
          )
        },
        onUpdateAutoFixIndicator = { updateAutoFixModeIndicator() }
      )
      return
    }

    val wasAssemblyTask = tasks.orEmpty().any { it?.contains("assemble", ignoreCase = true) == true }
    if (!wasAssemblyTask) {
      showManualBuildFailedDialog(capturedLog, currentProjectName, projectsBaseDirPath)
      return
    }

    if (AutoFixStateManager.canAttemptAutoFix()) {
      if (currentProjectName != null && projectsBaseDirPath != null) {
        if (AutoFixStateManager.consumeAttempt()) {
          val attemptsMade = AutoFixStateManager.MAX_GLOBAL_AUTO_FIX_ATTEMPTS - AutoFixStateManager.autoFixAttemptsRemainingGlobal
          val toastMessage = "Auto-fixing build error (Attempt $attemptsMade/${AutoFixStateManager.MAX_GLOBAL_AUTO_FIX_ATTEMPTS})..."
          Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show()

          val combinedDescriptionForAi = """
                        Original App Description:
                        ${AutoFixStateManager.initialAppDescriptionForGlobalAutoFix}

                        ---
                        Please analyze the original app description and the following build failure. Modify the code to fix the build error while adhering to the original app goals:
                        ${getString(R.string.ai_fix_failure_prefix)}${capturedLog}
                    """.trimIndent()

          requestAiEditorViaMainActivity(
            projectsBaseDirPath,
            currentProjectName,
            combinedDescriptionForAi,
            isAutoRetryAttempt = true
          )
          return
        } else {
          AutoFixStateManager.disableAutoFixMode()
          updateAutoFixModeIndicator()
          showManualBuildFailedDialog(capturedLog, currentProjectName, projectsBaseDirPath)
        }
      } else {
        AutoFixStateManager.disableAutoFixMode()
        updateAutoFixModeIndicator()
        showManualBuildFailedDialog(capturedLog, currentProjectName, projectsBaseDirPath)
      }
    } else {
      AutoFixStateManager.disableAutoFixMode()
      updateAutoFixModeIndicator()
      showManualBuildFailedDialog(capturedLog, currentProjectName, projectsBaseDirPath)
    }
  }

  private fun showManualBuildFailedDialog(
    capturedLog: String,
    currentProjectName: String?,
    projectsBaseDirPath: String?
  ) {
    val cleanError = com.itsaky.androidide.dialogs.ProjectFileUtils
      .extractRelevantCompilerErrors(capturedLog)
      .ifBlank { capturedLog.ifBlank { getString(R.string.build_log_empty) } }

    val appNameForStore = currentProjectName ?: "AppCoder"
    val settings = com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this)
    settings.lastAppName = appNameForStore
    settings.markTempFailedVersion(appNameForStore, cleanError)
    val isBrowserMode = settings.executionMode == com.itsaky.androidide.dialogs.ai.ExecutionMode.BROWSER_SUBSCRIPTION

    runOnUiThread {
      if (currentAiSplitState == AiSplitState.AI_EXPANDED_LEFT) {
        setAiSplitState(AiSplitState.AI_COLLAPSED_LEFT)
      }

      if (isBrowserMode) {
        val provider = settings.browserProvider
        val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Throwable) { null }
        val pkgName = com.itsaky.androidide.dialogs.ProjectFileUtils.findCommonPackageName(
          projectDir,
          appNameForStore,
          emptyList()
        )

        val showGuide = !settings.isHintDismissed(
          com.itsaky.androidide.dialogs.ai.HintKey.BUILD_FAILED_GUIDE.id
        )

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = android.widget.LinearLayout(this).apply {
          orientation = android.widget.LinearLayout.VERTICAL
          setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        var hideGuideCheckbox: android.widget.CheckBox? = null

        if (showGuide) {
          val guideView = android.widget.TextView(this).apply {
            text = "How to fix this build error:\n" +
                    "• '1. Copy Fix & Open ${provider.shortName}': Copies the error in the exact AppCoder format and switches back to ${provider.shortName}. IMPORTANT: Paste it into your EXISTING chat thread (do NOT start a new thread!).\n" +
                    "• '2. Paste Fix in AI Menu': Use this once you copied the model's fixed code—it opens the 'Paste AI Code & Error Fixes' box directly.\n"
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
          }
          container.addView(guideView)

          hideGuideCheckbox = android.widget.CheckBox(this).apply {
            text = "Hide this explanation next time (re-enable in ⚙ Settings)"
            textSize = 12f
            setPadding(dp(4), 0, dp(4), dp(10))
          }
          container.addView(hideGuideCheckbox)
        }

        val errorView = android.widget.TextView(this).apply {
          text = cleanError
          typeface = android.graphics.Typeface.MONOSPACE
          textSize = 12f
          setTextIsSelectable(true)
        }
        container.addView(errorView)

        val scroll = android.widget.ScrollView(this).apply { addView(container) }

        fun persistGuidePreference() {
          if (hideGuideCheckbox?.isChecked == true) {
            settings.setHintDismissed(
              com.itsaky.androidide.dialogs.ai.HintKey.BUILD_FAILED_GUIDE.id,
              true
            )
          }
        }

        DialogUtils.newMaterialDialogBuilder(this)
          .setTitle("Build Failed")
          .setView(scroll)
          .setPositiveButton(if (provider.isCopyOnly) "1. Copy Fix Prompt" else "1. Copy Fix & Open ${provider.shortName}") { d, _ ->
            persistGuidePreference()
            d.dismiss()
            AutoFixStateManager.disableAutoFixMode()
            updateAutoFixModeIndicator()

            val fixPrompt = com.itsaky.androidide.dialogs.ai.BrowserAiBridge.buildThreadErrorFixPrompt(
              appName = appNameForStore,
              packageName = pkgName,
              errorLog = cleanError
            )
            com.itsaky.androidide.dialogs.ai.BrowserAiBridge.copyToClipboard(this, "AppCoder Prompt", fixPrompt)
            settings.prepareForErrorFixPaste(
              appNameForStore,
              com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore.VERSION_TEMP_FAILED
            )

            // Position AppCoder directly on the cleared, red-marked Paste Fix page so returning from Gemini/ChatGPT lands right there
            if (currentProjectName != null && projectsBaseDirPath != null) {
              val aiIntent = FileEditorActivity.newIntent(this, projectsBaseDirPath).apply {
                putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, cleanError)
                putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, true)
                putExtra(FileEditorActivity.EXTRA_AWAITING_ERROR_FIX, true)
                putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
              }
              aiActivityLauncher.launch(aiIntent)
            }

            if (!provider.isCopyOnly) {
              android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                com.itsaky.androidide.dialogs.ai.BrowserAiBridge.copyPromptAndOpenBrowser(
                  context = this,
                  provider = provider,
                  promptText = fixPrompt,
                  preferExistingThread = true
                )
              }, 180L)
            }

            Toast.makeText(
              this,
              "Fix prompt copied! Paste it into your EXISTING ${provider.shortName} thread (do not start a new thread).",
              Toast.LENGTH_LONG
            ).show()
          }
          .setNeutralButton("2. Paste Fix in AI Menu") { d, _ ->
            persistGuidePreference()
            d.dismiss()
            AutoFixStateManager.disableAutoFixMode()
            updateAutoFixModeIndicator()
            if (currentProjectName != null && projectsBaseDirPath != null) {
              val intent = FileEditorActivity.newIntent(this, projectsBaseDirPath).apply {
                putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, cleanError)
                putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, true)
                putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
              }
              aiActivityLauncher.launch(intent)
            }
          }
          .setNegativeButton(android.R.string.cancel) { d, _ ->
            persistGuidePreference()
            d.dismiss()
            AutoFixStateManager.disableAutoFixMode()
            updateAutoFixModeIndicator()
          }
          .setCancelable(true)
          .show()
      } else {
        DialogUtils.newMaterialDialogBuilder(this)
          .setTitle(getString(R.string.title_build_failed))
          .setMessage(cleanError)
          .setPositiveButton(getString(R.string.action_retry_build_with_ai)) { d, _ ->
            d.dismiss()
            AutoFixStateManager.disableAutoFixMode()
            updateAutoFixModeIndicator()
            if (currentProjectName != null && projectsBaseDirPath != null) {
              val intent = FileEditorActivity.newIntent(this, projectsBaseDirPath).apply {
                putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
                putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, cleanError)
                putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
              }
              aiActivityLauncher.launch(intent)
            } else {
              Toast.makeText(this, getString(R.string.msg_cannot_open_ai_editor_project_details_missing), Toast.LENGTH_LONG).show()
            }
          }
          .setNeutralButton("Copy Error") { _, _ ->
            com.itsaky.androidide.dialogs.ai.BrowserAiBridge.copyToClipboard(this, "Build Error", cleanError)
            Toast.makeText(this, "Build error copied.", Toast.LENGTH_SHORT).show()
          }
          .setNegativeButton(android.R.string.cancel) { d, _ ->
            d.dismiss()
            AutoFixStateManager.disableAutoFixMode()
            updateAutoFixModeIndicator()
          }
          .setCancelable(true)
          .show()
      }
    }
  }

  private suspend fun findApk(): File? = withContext(Dispatchers.IO) {
    val projectManager = ProjectManagerImpl.getInstance()
    val projectDir = try { projectManager.projectDir } catch (_: Exception) { null } ?: return@withContext null

    val workspace = projectManager.getWorkspace()
    val appModules = workspace?.getSubProjects()
      ?.filterIsInstance<AndroidModule>()
      ?.filter { it.isApplication }

    if (appModules.isNullOrEmpty()) {
      val searchBase = File(projectDir, "app/build/outputs/apk")
      return@withContext searchInDirectory(searchBase)
    }

    for (module in appModules) {
      val searchDir = File(module.projectDir, "build/outputs/apk")
      val foundApk = searchInDirectory(searchDir)
      if (foundApk != null) return@withContext foundApk
    }
    null
  }

  private fun searchInDirectory(directory: File): File? {
    if (!directory.exists() || !directory.isDirectory) return null
    val apks = directory.walk()
      .filter { it.isFile && it.name.endsWith(".apk") }
      .toList()
    return apks.filter { it.name.contains("debug", ignoreCase = true) }
      .maxByOrNull { it.lastModified() }
      ?: apks.maxByOrNull { it.lastModified() }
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

      val isInForeground = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
      if (isInForeground) {
        pendingApkToInstall = null
        cancelBuildReadyInstallNotification()
        Toast.makeText(this, "Build successful! Installing app...", Toast.LENGTH_SHORT).show()
        installApk(apkFile)
        return@runOnUiThread
      }

      val canPopOverOtherApps = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
              android.provider.Settings.canDrawOverlays(this)

      if (canPopOverOtherApps) {
        pendingApkToInstall = null
        showBuildReadyInstallNotification(apkFile, alreadyTriggeredOverlay = true)
        try {
          installApk(apkFile)
        } catch (_: Throwable) {
          pendingApkToInstall = apkFile
        }
      } else {
        pendingApkToInstall = apkFile
        showBuildReadyInstallNotification(apkFile, alreadyTriggeredOverlay = false)
      }
    }
  }

  fun handleAutoFixBuildSuccess(tasks: List<String?>) {
    val wasAssemblyTask = tasks.any { it?.contains("assemble", ignoreCase = true) == true }
    if (wasAssemblyTask) {
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      AutoFixStateManager.disableAutoFixMode()
      updateAutoFixModeIndicator()
    }
  }

  fun shouldDeferInstallForAutoTests(): Boolean {
    if (isCacheWarmupBuild || isExportingShareableApk || isRunningPostAssemblyAutoTests) return false
    val settings = com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this)
    if (!settings.autoTestGeneratedApps) return false
    val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Throwable) { null }
    return com.itsaky.androidide.appcoder.testing.AutoTestFlowCoordinator.hasUnitTestsToRun(projectDir)
  }

  fun startPostAssemblyAutoTests() {
    skipNextQuickRunInstall = true
    isRunningPostAssemblyAutoTests = true
    lifecycleScope.launch(Dispatchers.Main) {
      Toast.makeText(this@EditorHandlerActivity, "Build OK! Running automated unit tests...", Toast.LENGTH_SHORT).show()
      delay(POST_ASSEMBLY_AUTO_TEST_DELAY_MS)
      if (isFinishing || isDestroyed || !isRunningPostAssemblyAutoTests) return@launch

      val buildService = com.itsaky.androidide.lookup.Lookup.getDefault()
        .lookup(com.itsaky.androidide.projects.builder.BuildService.KEY_BUILD_SERVICE)
      if (buildService == null) {
        isRunningPostAssemblyAutoTests = false
        installCompiledApkNow()
        return@launch
      }

      try {
        buildService.executeTasks(com.itsaky.androidide.appcoder.testing.AutoTestConfig.GRADLE_UNIT_TEST_TASK)
      } catch (t: Throwable) {
        Log.e(TAG, "Failed to start automated unit tests; falling back to APK install.", t)
        isRunningPostAssemblyAutoTests = false
        installCompiledApkNow()
      }
    }
  }

  fun handleAutoTestBuildSuccess() {
    isRunningPostAssemblyAutoTests = false
    val activeVersionKey = com.itsaky.androidide.appcoder.build.ProjectVersionSnapshotter
      .snapshotVerifiedBuildIfNeeded(this)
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
      val apkFile = findApk()
      if (apkFile != null) {
        installBuiltApkWithBackgroundSupport(apkFile)
      } else {
        Toast.makeText(this@EditorHandlerActivity, "Build OK, but couldn't find APK to install.", Toast.LENGTH_LONG).show()
      }
    }
  }

  private fun showBuildReadyInstallNotification(apkFile: File, alreadyTriggeredOverlay: Boolean) {
    try {
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        val channel = android.app.NotificationChannel(
          BUILD_READY_CHANNEL_ID,
          "AppCoder Build Ready",
          android.app.NotificationManager.IMPORTANCE_HIGH
        ).apply {
          description = "Shows an instant install popup when a background build finishes."
          enableVibration(true)
        }
        nm.createNotificationChannel(channel)
      }

      val appLabel = try {
        ProjectManagerImpl.getInstance().projectDir.name.substringBeforeLast("_v")
      } catch (_: Throwable) {
        apkFile.nameWithoutExtension
      }

      val tapIntent = Intent(this, this::class.java).apply {
        putExtra(EXTRA_INSTALL_PENDING_APK, true)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
      val pendingIntent = android.app.PendingIntent.getActivity(
        this,
        BUILD_READY_NOTIFICATION_ID,
        tapIntent,
        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
      )

      val contentText = if (alreadyTriggeredOverlay) {
        "Installationsfenster geöffnet — hier tippen, falls es geschlossen wurde."
      } else {
        "Build fertig! Tippen zum sofortigen Installieren (kein neuer Build nötig)."
      }

      val notification = androidx.core.app.NotificationCompat.Builder(this, BUILD_READY_CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("✅ $appLabel bereit zum Installieren")
        .setContentText(contentText)
        .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
        .setCategory(androidx.core.app.NotificationCompat.CATEGORY_STATUS)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .build()

      nm.notify(BUILD_READY_NOTIFICATION_ID, notification)
    } catch (e: Throwable) {
      Log.w(TAG, "Could not show build-ready notification: ${e.message}")
    }
  }

  private fun cancelBuildReadyInstallNotification() {
    try {
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
      nm.cancel(BUILD_READY_NOTIFICATION_ID)
    } catch (_: Throwable) {}
  }

  /**
   * Called when a clean shareable APK build (Dev Bridge stripped) completes.
   * Caches the APK under the version, restores Dev Bridge if enabled for future dev work,
   * and opens the Share/Download dialog.
   */
  fun handleShareableApkBuildSuccess(tasks: List<String?>) {
    skipNextQuickRunInstall = true
    isExportingShareableApk = false
    shouldAutoBuildOnInit = false

    val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Exception) { null }
    val appName = exportShareableAppName ?: projectDir?.name?.substringBeforeLast("_v") ?: "AppCoderApp"
    val versionKey = exportShareableVersionKey

    lifecycleScope.launch {
      val apkFile = findApk()
      if (apkFile == null) {
        Toast.makeText(this@EditorHandlerActivity, "Build succeeded, but no APK file was found.", Toast.LENGTH_LONG).show()
        return@launch
      }

      val cachedApk = withContext(Dispatchers.IO) {
        val saved = com.itsaky.androidide.dialogs.ai.ApkShareHelper.cacheShareableApk(
          builtApk = apkFile,
          projectsBaseDir = projectDir?.parentFile,
          appName = appName,
          versionKey = versionKey
        )
        // Restore Dev Bridge in workbench so subsequent normal dev builds still have AI Fix
        val settings = com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this@EditorHandlerActivity)
        if (settings.devBuildEnabled && projectDir != null) {
          com.itsaky.androidide.dialogs.ProjectFileUtils.configureDevBridgeInProject(
            projectDir = projectDir,
            projectName = appName,
            enableDevBridge = true,
            logAppender = {}
          )
        }
        saved
      }

      com.itsaky.androidide.dialogs.ai.ApkShareHelper.showShareReadyDialog(
        context = this@EditorHandlerActivity,
        apkFile = cachedApk,
        appName = appName,
        versionKey = versionKey
      )
    }
  }

  fun handleCacheWarmupBuildSuccess() {
    dismissFirstAutoBuildPopup()
    com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this).gradleCacheWarmedUp = true
    com.itsaky.androidide.appcoder.setup.SetupForegroundService.completeWithNotification(this)
    skipNextQuickRunInstall = true
    isCacheWarmupBuild = false
    shouldAutoBuildOnInit = false
    pendingInstallAfterAutoBuild = false
    allowOpenedFilesCacheWrites.set(false)

    val settings = com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this)
    settings.gradleCacheWarmedUp = true
    settings.gradleCacheWarmupDismissed = true

    lifecycleScope.launch {
      cleanupWarmupProjectDirNow()
      Toast.makeText(
        this@EditorHandlerActivity,
        "⚡ Initial build cache ready! You can now build your first app.",
        Toast.LENGTH_LONG
      ).show()
      startActivity(
        FileEditorActivity.newIntent(
          this@EditorHandlerActivity,
          com.itsaky.androidide.utils.Environment.PROJECTS_DIR.absolutePath
        )
      )
      finish()
    }
  }

  private fun dismissFirstAutoBuildPopup() {
    runOnUiThread {
      runCatching { firstAutoBuildDialog?.dismiss() }
      firstAutoBuildDialog = null
    }
  }

  private fun showFirstAutoBuildPopup() {
    if (firstAutoBuildDialog?.isShowing == true) return
    firstAutoBuildDialog = DialogUtils.newMaterialDialogBuilder(this)
      .setTitle("⚡ First Automated Build Running")
      .setMessage(
        "This is the first automated build to download and cache Android build tools & dependencies on your phone (this first run can take several minutes — keep an internet connection active).\n\n" +
                "• Nothing will be installed and the temporary project deletes itself automatically.\n" +
                "• You can stop it if you want to build your own app first, but we recommend letting this initial build run through to speed up the first build you do yourself.\n" +
                "• This popup closes automatically when the recommended build is finished."
      )
      .setPositiveButton("Let It Run (Recommended)") { dialog, _ ->
        dialog.dismiss()
        firstAutoBuildDialog = null
      }
      .setNegativeButton("Stop & Build Your Own App") { dialog, _ ->
        dialog.dismiss()
        firstAutoBuildDialog = null
        val settings = com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this)
        settings.gradleCacheWarmupDismissed = true
        initializingFuture?.cancel(true)
        initializingFuture = null
        try {
          com.itsaky.androidide.lookup.Lookup.getDefault()
            .lookup(com.itsaky.androidide.projects.builder.BuildService.KEY_BUILD_SERVICE)
            ?.cancelCurrentBuild()
        } catch (_: Throwable) {}
        markBuildCancelledByUser()
        startActivity(
          FileEditorActivity.newIntent(
            this,
            com.itsaky.androidide.utils.Environment.PROJECTS_DIR.absolutePath
          )
        )
        finish()
      }
      .setOnDismissListener {
        firstAutoBuildDialog = null
      }
      .setCancelable(true)
      .show()
  }

  private fun cleanupWarmupProjectDirAsync() {
    lifecycleScope.launch(Dispatchers.IO) {
      cleanupWarmupProjectDirNow()
    }
  }

  private suspend fun cleanupWarmupProjectDirNow() = withContext(Dispatchers.IO) {
    try {
      val currentDir = ProjectManagerImpl.getInstance().projectDir
      val parent = currentDir.parentFile
      if (parent != null && parent.name == ".appcoder_warmup") {
        parent.deleteRecursively()
      }
    } catch (_: Throwable) {}
  }

  /**
   * Non-blocking post-build offer shown after a normal verified build succeeds,
   * letting the user build & share a clean (no-Dev-Bridge) APK with 1 tap.
   */
  fun showPostBuildShareOffer(verifiedVersionKey: String?) {
    val projectDir = try { ProjectManagerImpl.getInstance().projectDir } catch (_: Exception) { null } ?: return
    val appName = projectDir.name.substringBeforeLast("_v")

    // Wait briefly so the system APK installer can pop up first, then keep the share bar visible for 10 seconds
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
      if (isFinishing || isDestroyed) return@postDelayed
      com.google.android.material.snackbar.Snackbar.make(
        binding.root,
        "Build succeeded (${verifiedVersionKey ?: "ready"}). Need a clean APK for a friend?",
        10_000
      )
        .setAction("📤 Share Clean APK") {
          lifecycleScope.launch(Dispatchers.IO) {
            com.itsaky.androidide.dialogs.ProjectFileUtils.configureDevBridgeInProject(
              projectDir = projectDir,
              projectName = appName,
              enableDevBridge = false,
              logAppender = {}
            )
            com.itsaky.androidide.dialogs.ai.BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)
            withContext(Dispatchers.Main) {
              isExportingShareableApk = true
              exportShareableAppName = appName
              exportShareableVersionKey = verifiedVersionKey
              Toast.makeText(this@EditorHandlerActivity, "Building clean APK without Dev Tools...", Toast.LENGTH_SHORT).show()
              initiateAutoQuickRun()
            }
          }
        }
        .show()
    }, 1200L)
  }

  override fun onApkInstallationFailed(statusCode: Int, statusMessage: String) {
    super.onApkInstallationFailed(statusCode, statusMessage)
    AutoFixStateManager.disableAutoFixMode()
    updateAutoFixModeIndicator()

    val projectManager = ProjectManagerImpl.getInstance()
    val currentProjectFile: File? = try { projectManager.projectDir } catch (_: IllegalStateException) { null }
    val currentProjectName: String? = currentProjectFile?.name?.substringBeforeLast("_v")
    val projectsBaseDirPath: String? = currentProjectFile?.parentFile?.absolutePath

    val statusExplanation = when (statusCode) {
      android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT ->
        "STATUS_FAILURE_CONFLICT: Another app with the same package name but a different signature is already installed on this phone."
      android.content.pm.PackageInstaller.STATUS_FAILURE_INVALID ->
        "STATUS_FAILURE_INVALID: The generated APK or AndroidManifest.xml is invalid or corrupted."
      android.content.pm.PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
        "STATUS_FAILURE_INCOMPATIBLE: The APK's minSdk/targetSdk or native architecture is incompatible with this phone."
      android.content.pm.PackageInstaller.STATUS_FAILURE_STORAGE ->
        "STATUS_FAILURE_STORAGE: Not enough free storage space on the device to install the APK."
      android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED ->
        "STATUS_FAILURE_ABORTED: Installation was cancelled by the user or blocked by Play Protect / Android Settings."
      else -> "STATUS_FAILURE (Code $statusCode)"
    }

    val detailedError = buildString {
      append("The project built an APK, but Android failed to install it on the device.\n\n")
      append("Reason: $statusExplanation\n")
      if (statusMessage.isNotBlank()) {
        append("PackageInstaller Details: $statusMessage\n")
      }
      append("\nPlease check AndroidManifest.xml (exported attributes, authorities, permissions, activities) and build.gradle (applicationId, minSdk, targetSdk) to fix this installation failure.")
    }

    val appNameForStore = currentProjectName ?: "AppCoder"
    val settings = com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore(this)
    settings.lastAppName = appNameForStore
    settings.markTempFailedVersion(appNameForStore, detailedError)

    runOnUiThread {
      if (currentAiSplitState == AiSplitState.AI_EXPANDED_LEFT) {
        setAiSplitState(AiSplitState.AI_COLLAPSED_LEFT)
      }

      val builder = DialogUtils.newMaterialDialogBuilder(this)
        .setTitle("APK Installation Failed")
        .setMessage(detailedError)
        .setPositiveButton("Open AI Error Box") { dialog, _ ->
          dialog.dismiss()
          if (currentProjectName != null && projectsBaseDirPath != null) {
            val intent = FileEditorActivity.newIntent(this, projectsBaseDirPath).apply {
              putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, currentProjectName)
              putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, detailedError)
              putExtra(FileEditorActivity.EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
            }
            aiActivityLauncher.launch(intent)
          } else {
            Toast.makeText(this, getString(R.string.msg_cannot_open_ai_editor_project_details_missing), Toast.LENGTH_LONG).show()
          }
        }
        .setNegativeButton(android.R.string.cancel) { dialog, _ ->
          dialog.dismiss()
        }

      if (statusCode == android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT && currentProjectFile != null) {
        val pkg = com.itsaky.androidide.dialogs.ProjectFileUtils.findCommonPackageName(
          currentProjectFile,
          currentProjectName ?: "myapp",
          emptyList()
        )
        builder.setNeutralButton("Uninstall Old App") { dialog, _ ->
          dialog.dismiss()
          val uninstallIntent = Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:$pkg"))
          startActivity(uninstallIntent)
        }
      } else {
        builder.setNeutralButton("Copy Error") { _, _ ->
          com.itsaky.androidide.dialogs.ai.BrowserAiBridge.copyToClipboard(this, "Install Error", detailedError)
          Toast.makeText(this, "Install error copied to clipboard!", Toast.LENGTH_SHORT).show()
        }
      }

      builder.show()
    }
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
    // If the project is already initialized and a new auto-build request came in, run immediately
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
    // Auto-build is intentionally triggered in postProjectInit() AFTER setupProject() finishes
    // and editorViewModel.isInitializing becomes false, so QuickRun is never skipped or cancelled.
  }

  override fun postProjectInit(isSuccessful: Boolean, failure: TaskExecutionResult.Failure?) {
    super.postProjectInit(isSuccessful, failure)
    if (!isSuccessful && isCacheWarmupBuild) {
      dismissFirstAutoBuildPopup()
      isCacheWarmupBuild = false
      shouldAutoBuildOnInit = false
      pendingInstallAfterAutoBuild = false
      allowOpenedFilesCacheWrites.set(false)
      cleanupWarmupProjectDirAsync()
      Toast.makeText(
        this,
        "Initial build setup did not finish — opening AppCoder AI. You can retry anytime in ⚙ Settings.",
        Toast.LENGTH_LONG
      ).show()
      startActivity(
        FileEditorActivity.newIntent(
          this,
          com.itsaky.androidide.utils.Environment.PROJECTS_DIR.absolutePath
        )
      )
      finish()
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

  override fun saveOpenedFiles() {
    if (!allowOpenedFilesCacheWrites.get()) {
      isOpenedFilesSaved.set(true)
      return
    }
    val projectIsOpen = try {
      ProjectManagerImpl.getInstance().projectDir
      true
    } catch (_: IllegalStateException) {
      false
    }
    if (!projectIsOpen) {
      isOpenedFilesSaved.set(true)
      return
    }
    writeOpenedFilesCache(getOpenedFiles(), getCurrentEditor()?.editor?.file)
  }

  private fun writeOpenedFilesCache(openedFiles: List<OpenedFile>, selectedFile: File?) {
    if (!allowOpenedFilesCacheWrites.get()) {
      isOpenedFilesSaved.set(true)
      return
    }
    val projectIsOpen = try {
      ProjectManagerImpl.getInstance().projectDir
      true
    } catch (_: IllegalStateException) {
      false
    }
    if (!projectIsOpen) {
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
      cache.allFiles.forEach { file ->
        openFile(File(file.filePath), file.selection)
      }
      openFile(File(cache.selectedFile))
    }
  }

  override fun onPrepareOptionsMenu(menu: Menu): Boolean {
    prepareOptionsMenu(menu)
    return true
  }

  @SuppressLint("RestrictedApi")
  override fun onCreateOptionsMenu(menu: Menu): Boolean {
    if (menu is MenuBuilder) {
      menu.setOptionalIconsVisible(true)
    }
    val data = createToolbarActionData()
    ActionsRegistry.getInstance().fillMenu(FillMenuParams(data, Location.EDITOR_TOOLBAR, menu))
    return true
  }

  open fun prepareOptionsMenu(menu: Menu) {
    val data = createToolbarActionData()
    val actions = ActionsRegistry.getInstance().getActions(Location.EDITOR_TOOLBAR)
    actions.forEach { (_, action) ->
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
          showAsAction = if (action.icon != null) {
            MenuItem.SHOW_AS_ACTION_IF_ROOM
          } else {
            MenuItem.SHOW_AS_ACTION_NEVER
          }
        }
        if (!action.enabled) {
          showAsAction = MenuItem.SHOW_AS_ACTION_NEVER
        }
        item.setShowAsAction(showAsAction)
        action.createActionView(data)?.let { item.actionView = it }
      }
    }
    content.editorToolbar.updateMenuDisplay()
  }

  private fun createToolbarActionData(): ActionData {
    val data = ActionData()
    val currentEditor = getCurrentEditor()
    data.put(Context::class.java, this)
    data.put(CodeEditorView::class.java, currentEditor)
    if (currentEditor != null) {
      data.put(IDEEditor::class.java, currentEditor.editor)
      data.put(File::class.java, currentEditor.file)
    }
    return data
  }

  override fun getCurrentEditor(): CodeEditorView? {
    return if (editorViewModel.getCurrentFileIndex() != -1) {
      getEditorAtIndex(editorViewModel.getCurrentFileIndex())
    } else null
  }

  override fun getEditorAtIndex(index: Int): CodeEditorView? {
    return if (index >= 0 && index < content.editorContainer.childCount) {
      content.editorContainer.getChildAt(index) as? CodeEditorView
    } else {
      null
    }
  }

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
    if (tab != null && !tab.isSelected) {
      tab.select()
    }
    editorViewModel.startDrawerOpened = false
    editorViewModel.displayedFileIndex = index
    return try {
      getEditorAtIndex(index)
    } catch (th: Throwable) {
      null
    }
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
    val editor = CodeEditorView(this, file, selection ?: Range.NONE)
    editor.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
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
      val openedEditorFile: File = editorViewModel.getOpenedFile(i)
      if (openedEditorFile == file) return i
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
      runAfter?.let { nonNullRunAfter ->
        withContext(Dispatchers.Main) {
          nonNullRunAfter.invoke()
        }
      }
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
      if (result.gradleSaved && requestSync) {
        editorViewModel.isSyncNeeded = true
      }
    }
    if (processResources) {
      withContext(Dispatchers.IO) {
        ProjectManagerImpl.getInstance().generateSources()
      }
    }
    return result.gradleSaved
  }

  override suspend fun saveAllResult(progressConsumer: ((Int, Int) -> Unit)?): SaveResult {
    return performFileSave {
      val result = SaveResult()
      for (i in 0 until editorViewModel.getOpenedFileCount()) {
        saveResultInternal(i, result)
        withContext(Dispatchers.Main.immediate) {
          progressConsumer?.invoke(i + 1, editorViewModel.getOpenedFileCount())
        }
      }
      result
    }
  }

  override suspend fun saveResult(index: Int, result: SaveResult) {
    performFileSave {
      saveResultInternal(index, result)
    }
  }

  private suspend fun saveResultInternal(index: Int, result: SaveResult): Boolean {
    if (index < 0 || index >= editorViewModel.getOpenedFileCount()) return false
    val editorView = getEditorAtIndex(index) ?: return false
    val fileName = editorView.file?.name ?: return false

    val modified = editorView.isModified
    if (!editorView.save()) return false

    if (modified) {
      try {
        val currentDir = ProjectManagerImpl.getInstance().projectDir
        File(currentDir, ".appcoder_needs_snapshot").writeText("manual")
      } catch (_: Throwable) {}
    }

    val isGradle = fileName.endsWith(".gradle", ignoreCase = true) || fileName.endsWith(".gradle.kts", ignoreCase = true)
    val isXml: Boolean = fileName.endsWith(".xml", ignoreCase = true)
    if (modified && isGradle) result.gradleSaved = true
    if (modified && isXml) result.xmlSaved = true

    withContext(Dispatchers.Main.immediate) {
      editorViewModel.areFilesModified = hasUnsavedFiles()
      val tab = content.tabs.getTabAt(index)
      if (tab?.text?.startsWith('*') == true) {
        tab.text = tab.text!!.substring(startIndex = 1)
      }
    }
    return true
  }

  private fun hasUnsavedFiles() = (0 until editorViewModel.getOpenedFileCount()).any { i ->
    getEditorAtIndex(i)?.isModified == true
  }

  private suspend inline fun <T : Any?> performFileSave(crossinline action: suspend () -> T): T {
    setFilesSaving(true)
    try {
      return action()
    } finally {
      setFilesSaving(false)
    }
  }

  private suspend fun setFilesSaving(saving: Boolean) {
    withContext(Dispatchers.Main.immediate) {
      editorViewModel.areFilesSaving = saving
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
      notifyFilesUnsaved(listOfNotNull(editor)) {
        closeFile(index, runAfter)
      }
      return
    }

    editor?.close()
    editorViewModel.removeFile(index)
    content.tabs.removeTabAt(index)
    if (index < content.editorContainer.childCount) {
      content.editorContainer.removeViewAt(index)
    }

    editorViewModel.areFilesModified = hasUnsavedFiles()
    updateTabs()
    runOnUiThread(runAfter)
  }

  override fun closeOthers() {
    if (editorViewModel.getOpenedFileCount() <= 1) return
    val currentEditorIndex = editorViewModel.getCurrentFileIndex()

    val unsavedEditors = mutableListOf<CodeEditorView>()
    for (i in 0 until editorViewModel.getOpenedFileCount()) {
      if (i == currentEditorIndex) continue
      getEditorAtIndex(i)?.let { editor ->
        if (editor.isModified) unsavedEditors.add(editor)
      }
    }

    if (unsavedEditors.isNotEmpty()) {
      notifyFilesUnsaved(unsavedEditors) { closeOthers() }
      return
    }

    for (i in editorViewModel.getOpenedFileCount() - 1 downTo 0) {
      if (i == currentEditorIndex) continue
      getEditorAtIndex(i)?.close()
      editorViewModel.removeFile(i)
      content.tabs.removeTabAt(i)
      if (i < content.editorContainer.childCount) {
        content.editorContainer.removeViewAt(i)
      }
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

    for (i in 0 until editorViewModel.getOpenedFileCount()) {
      getEditorAtIndex(i)?.close()
    }

    editorViewModel.removeAllFiles()
    content.tabs.removeAllTabs()
    content.editorContainer.removeAllViews()
    editorViewModel.areFilesModified = false
    runOnUiThread(runAfter)
  }

  override fun getOpenedFiles() =
    editorViewModel.getOpenedFiles().mapNotNull { file ->
      val editor = getEditorForFile(file)?.editor ?: return@mapNotNull null
      OpenedFile(file.absolutePath, editor.cursorLSPRange)
    }

  private fun notifyFilesUnsaved(unsavedEditors: List<CodeEditorView>, invokeAfter: () -> Unit) {
    if (isDestroying) {
      unsavedEditors.forEach { editor -> editor.markAsSaved() }
      runOnUiThread(invokeAfter)
      return
    }

    val mappedFilePaths = unsavedEditors.mapNotNull { it.file?.absolutePath }
    if (mappedFilePaths.isEmpty()) {
      unsavedEditors.forEach { it.markAsSaved() }
      runOnUiThread(invokeAfter)
      return
    }

    val builder =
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
          unsavedEditors.forEach { editor -> editor.markAsSaved() }
          runOnUiThread(invokeAfter)
        }
      )
    builder.setCancelable(false)
    builder.show()
  }

  @Subscribe(threadMode = ThreadMode.MAIN)
  fun onFileRenamed(event: FileRenameEvent) {
    val index = findIndexOfEditorByFile(event.file)
    if (index < 0 || index >= content.tabs.tabCount) return
    val editor = getEditorAtIndex(index) ?: return
    editorViewModel.updateFile(index, event.newFile)
    editor.updateFile(event.newFile)
    updateTabs()
  }

  @Subscribe(threadMode = ThreadMode.MAIN)
  fun onDocumentChange(event: DocumentChangeEvent) {
    editorViewModel.areFilesModified = true
    val changedFile = event.file.toFile()
    val index = findIndexOfEditorByFile(changedFile)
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
        val currentCount = dupliCount.getOrPut(file.name) { 0 }
        dupliCount[file.name] = currentCount + 1
        nameBuilder.addPath(file, file.path)
      }

      for (index in files.indices) {
        val file = files.getOrNull(index) ?: continue
        val editorView = getEditorForFile(file)
        val isModified = editorView?.isModified ?: false

        var name = if ((dupliCount[file.name] ?: 0) > 1) {
          nameBuilder.getShortPath(file)
        } else {
          file.name
        }
        if (isModified) name = "*$name"
        names.put(index, name to FileExtension.Factory.forFile(file).icon)
      }

      withContext(Dispatchers.Main) {
        val countToUpdate = min(content.tabs.tabCount, files.size)
        for (i in 0 until countToUpdate) {
          val tab = content.tabs.getTabAt(i) ?: continue
          val nameAndIcon = names.get(i)
          if (nameAndIcon != null) {
            tab.icon = ResourcesCompat.getDrawable(resources, nameAndIcon.second, theme)
            tab.text = nameAndIcon.first
          }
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

  private fun getCompleteCapturedBuildOutput(): String {
    return buildLogBuilder.toString().trim()
  }
}