package com.itsaky.androidide.dialogs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.itsaky.androidide.R
import com.itsaky.androidide.dialogs.ai.AiOnboardingDialog
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore.Companion.VERSION_TEMP_FAILED
import com.itsaky.androidide.dialogs.ai.BrowserAiBridge
import com.itsaky.androidide.dialogs.ai.ExecutionMode
import com.itsaky.androidide.dialogs.ai.FileEditorBrowserFlowController
import com.itsaky.androidide.dialogs.ai.FileEditorIntentHandler
import com.itsaky.androidide.dialogs.ai.FileEditorProjectController
import com.itsaky.androidide.dialogs.ai.FileEditorScrollController
import com.itsaky.androidide.dialogs.ai.FileEditorScrollController.Companion.SECTION_LOG
import com.itsaky.androidide.dialogs.ai.FileEditorScrollController.Companion.SECTION_SETUP
import com.itsaky.androidide.dialogs.ai.FileEditorSpotlightHelper
import com.itsaky.androidide.dialogs.ai.SpotlightStep
import java.io.File

class FileEditorActivity : AppCompatActivity() {

    companion object {
        private const val DEBUG_TAG = "AutoFixDebug"
        const val TAG_ACTIVITY = "FileEditorActivity"
        private const val STATE_SECTION = "state_section"
        private const val STATE_SPOTLIGHT_STEP = "state_spotlight_step"
        private const val MENU_SETTINGS_ID = 9001
        private const val MENU_ONBOARDING_ID = 9002

        private const val MENU_MANUAL_IDE_ID = 9003

        const val EXTRA_FOCUS_PASTE_STEP = "focus_paste_step"
        const val EXTRA_AWAITING_ERROR_FIX = "awaiting_error_fix"
        const val EXTRA_PROJECTS_BASE_DIR = "projects_base_dir"
        const val RESULT_EXTRA_PROJECT_PATH = "project_path_result"
        const val EXTRA_APP_NAME = "app_name_result"
        const val EXTRA_PREFILL_APP_NAME = "prefill_app_name"
        const val EXTRA_PREFILL_APP_DESCRIPTION = "prefill_app_description"
        const val EXTRA_PREFILL_ERROR_TEXT = "prefill_error_text"
        const val EXTRA_IS_AUTO_RETRY_ATTEMPT = "com.itsaky.androidide.IS_AUTO_RETRY_ATTEMPT"
        const val EXTRA_ENABLE_AUTO_FIX = "com.itsaky.androidide.ENABLE_AUTO_FIX"
        const val EXTRA_INITIAL_APP_DESCRIPTION_FOR_AUTO_FIX = "com.itsaky.androidide.INITIAL_APP_DESCRIPTION_FOR_AUTO_FIX"

        const val APP_DESCRIPTION_PLACEHOLDER =
            "Describe your app (screens, features, look & feel)...\n\n" +
                    "• Media: Add images, sounds, music, or your own logo via \"🖼 Assets (Images, Sound, etc.)\" — or ask the AI to find free resources online (an editable vector logo is generated automatically).\n" +
                    "• Works best: Android tools, 2D games, simple OpenGL 3D shapes, sensors & local storage.\n" +
                    "• Avoid: Heavy 3D models/engines (Unity/Unreal), native C++/NDK libraries, or paid APIs without keys.\n" +
                    "• Tip: Start simple, build & test, then add features via Modify."

        // Kept empty so new apps never pre-fill Tetris text by default
        const val DEFAULT_TETRIS_DESCRIPTION = ""

        fun newIntent(context: Context, projectsBaseDir: String): Intent {
            return Intent(context, FileEditorActivity::class.java).apply {
                putExtra(EXTRA_PROJECTS_BASE_DIR, projectsBaseDir)
            }
        }
    }

    private lateinit var viewModel: FileEditorViewModel
    private lateinit var settings: AppCoderSettingsStore
    private lateinit var scrollController: FileEditorScrollController
    private lateinit var spotlight: FileEditorSpotlightHelper
    private lateinit var projectController: FileEditorProjectController
    private lateinit var browserFlowController: FileEditorBrowserFlowController
    private lateinit var intentHandler: FileEditorIntentHandler

    private lateinit var cardInstructionBanner: MaterialCardView
    private lateinit var tvInstructionBannerTitle: TextView
    private lateinit var tvInstructionBannerBody: TextView
    private lateinit var btnDismissInstructionBanner: Button
    private lateinit var btnPhaseBack: Button

    private lateinit var btnHubOpenBuildMenu: Button
    private lateinit var btnHubOpenError: Button
    private lateinit var btnDescribeToPaste: Button
    private lateinit var btnErrorToPaste: Button
    private lateinit var buildAndRunExistingButton: Button
    private lateinit var requestCounterText: TextView
    private lateinit var cardCacheWarmup: MaterialCardView
    private lateinit var btnStartCacheWarmup: Button
    private lateinit var btnDismissCacheWarmup: Button
    private lateinit var copyLogButton: Button
    private lateinit var logOutput: TextView
    private lateinit var copyResultButton: Button
    private lateinit var aiConclusionOutput: TextView
    private lateinit var actionButtonsRow: View
    private lateinit var continueButton: Button
    private lateinit var modifyFurtherButton: Button

    private lateinit var bottomBarView: View
    private lateinit var bottomBarHandleView: View
    private lateinit var loadingIndicator: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var primaryActionButton: Button

    private var wasProcessing = false
    private var suppressAutoSwitch = false
    private var isProgrammaticUiSync = false
    private var lastShownConclusion: String? = null
    private var thisInstanceIsOperatingInFullAuto = false
    private var autoProceedAfterVmWorkIsPending = false

    private var isShowingWarmupRunningBanner = false

    private lateinit var tvProjectAssetsSummary: TextView

    private lateinit var mediaAndImportDelegate: com.itsaky.androidide.dialogs.ai.FileEditorMediaAndImportDelegate

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_file_editor)
        Log.d(DEBUG_TAG, "$TAG_ACTIVITY: onCreate START")

        supportActionBar?.title = "AppCoder AI"
        supportActionBar?.setDisplayHomeAsUpEnabled(!isTaskRoot)

        viewModel = ViewModelProvider(this)[FileEditorViewModel::class.java]
        settings = viewModel.settingsStore
        viewModel.projectsBaseDir = File(
            intent.getStringExtra(EXTRA_PROJECTS_BASE_DIR)
                ?: com.itsaky.androidide.utils.Environment.PROJECTS_DIR.absolutePath
        )

        bindViewsAndControllers()
        projectController.restoreLastOpenedApp()
        val isIncomingAutoRetryNow = intent.getBooleanExtra(EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
        val hasExplicitNonPasteError = !intent.getStringExtra(EXTRA_PREFILL_ERROR_TEXT).isNullOrBlank() &&
                !intent.getBooleanExtra(EXTRA_FOCUS_PASTE_STEP, false)

        if (savedInstanceState == null) {
            intentHandler.applyIncomingExtras(intent)
        }
        if (!isIncomingAutoRetryNow && !hasExplicitNonPasteError) {
            projectController.restoreExternalChatHandoffIfActive()
        }
        suppressAutoSwitch = savedInstanceState != null

        projectController.setupListeners()
        browserFlowController.setupListeners()
        setupActivityListeners()
        observeViewModel()
        browserFlowController.syncUiFromSettings()
        intentHandler.handleDevBridgeIntent(intent)
        updatePrimaryActionState()

        updateCacheWarmupCardVisibility()

        val isIncomingAutoRetry = intent.getBooleanExtra(EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
        if (isIncomingAutoRetry) {
            thisInstanceIsOperatingInFullAuto = true
            Handler(Looper.getMainLooper()).postDelayed({
                if (!isFinishing && !isDestroyed) {
                    browserFlowController.performPrimaryAction(
                        isTriggeredForImmediateReturn = false,
                        isIncomingAutoRetry = true
                    )
                }
            }, 750)
        } else {
            AiOnboardingDialog.showIfNeeded(this, settings) {
                browserFlowController.syncUiFromSettings()
            }
            com.itsaky.androidide.dialogs.ai.AppCoderUpdateManager.checkAndShowPostUpdateWhatsNew(this, settings)
            if (settings.onboardingCompleted) {
                com.itsaky.androidide.dialogs.ai.AppCoderUpdateManager.checkInBackgroundAndPromptIfNewer(
                    activity = this,
                    settings = settings,
                    onBadgeUpdated = ::updateSettingsUpdateBadge
                )
            } else {
                updateSettingsUpdateBadge(
                    com.itsaky.androidide.dialogs.ai.AppCoderUpdateManager.hasCachedUpdateAvailable(this, settings)
                )
            }
        }

        savedInstanceState?.getString(STATE_SPOTLIGHT_STEP)
            ?.let { name -> runCatching { SpotlightStep.valueOf(name) }.getOrNull() }
            ?.let { savedStep -> spotlight.apply(savedStep, autoScroll = false) }

        savedInstanceState?.getInt(STATE_SECTION, SECTION_SETUP)
            ?.takeIf { it != SECTION_SETUP }
            ?.let { scrollController.selectSection(it) }
        window.decorView.post { suppressAutoSwitch = false }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.isLoading.value == true) {
                    showInstructionBanner("Still Working", "Wait for the current step to finish or tap Stop.")
                    return
                }
                if (scrollController.selectedTabPosition != SECTION_SETUP) {
                    scrollController.selectSection(SECTION_SETUP)
                    return
                }
                if (spotlight.currentStep == SpotlightStep.PASTE_OUTPUT) {
                    settings.clearExternalChatHandoff(projectController.activeAppKey, projectController.activeVersionKey)
                }
                if (spotlight.navigateBack()) {
                    return
                }
                if (!intent.getBooleanExtra(EXTRA_IS_AUTO_RETRY_ATTEMPT, false) && AutoFixStateManager.isAutoFixModeGloballyActive) {
                    AutoFixStateManager.disableAutoFixMode()
                }
                thisInstanceIsOperatingInFullAuto = false
                setResult(Activity.RESULT_CANCELED)
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SECTION, scrollController.selectedTabPosition)
        outState.putString(STATE_SPOTLIGHT_STEP, spotlight.currentStep.name)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_SETTINGS_ID, 0, "Settings").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(0, MENU_ONBOARDING_ID, 1, "Setup Guide").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(0, MENU_MANUAL_IDE_ID, 2, "Manual IDE").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { onBackPressedDispatcher.onBackPressed(); true }
        MENU_SETTINGS_ID -> { browserFlowController.openAdvancedSettings(); true }
        MENU_ONBOARDING_ID -> {
            AiOnboardingDialog.show(this, settings, isFirstLaunch = false) {
                browserFlowController.syncUiFromSettings()
            }
            true
        }
        MENU_MANUAL_IDE_ID -> {
            startActivity(Intent(this, com.itsaky.androidide.activities.MainActivity::class.java))
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onResume() {
        super.onResume()

        val restoredHandoff = projectController.restoreExternalChatHandoffIfActive()
        val wasOnPaste = restoredHandoff || spotlight.currentStep == SpotlightStep.PASTE_OUTPUT
        val appKey = projectController.activeAppKey
        val activeVer = projectController.activeVersionKey
        val awaitingPaste = appKey.isNotBlank() && (
                settings.isAwaitingCodePaste(appKey, activeVer) ||
                        settings.isAwaitingErrorFix(appKey, activeVer)
                )

        projectController.refreshExistingProjectsDropdown()
        updateCacheWarmupCardVisibility()

        if (appKey.isNotBlank()) {
            viewModel.onProjectNameSelected(appKey)
            if (wasOnPaste || awaitingPaste || projectController.isInModificationDraftMode) {
                viewModel.loadBatchStateFor(appKey, activeVer)
                if (wasOnPaste || awaitingPaste) {
                    spotlight.apply(SpotlightStep.PASTE_OUTPUT, autoScroll = false)
                }
            } else if (settings.hasTempFailedVersion(appKey)) {
                val alreadyOnTempFailed = activeVer == VERSION_TEMP_FAILED
                if (!alreadyOnTempFailed) {
                    projectController.setDraftState(inDraft = false, baseKey = null)
                    projectController.loadVersionSlot(
                        appKey,
                        VERSION_TEMP_FAILED,
                        autoScroll = true,
                        preferredSpotlight = SpotlightStep.FIX_ERROR
                    )
                } else {
                    viewModel.loadBatchStateFor(appKey, VERSION_TEMP_FAILED)
                }
            } else {
                viewModel.loadBatchStateFor(appKey, activeVer)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentHandler.applyIncomingExtras(intent)
        if (intent.getBooleanExtra(EXTRA_FOCUS_PASTE_STEP, false)) {
            projectController.restoreExternalChatHandoffIfActive()
        }
        intentHandler.handleDevBridgeIntent(intent)
    }

    private fun bindViewsAndControllers() {
        mediaAndImportDelegate = com.itsaky.androidide.dialogs.ai.FileEditorMediaAndImportDelegate(
            activity = this,
            settings = settings,
            onVoiceRecognized = { spoken ->
                val existing = projectController.getResolvedDescription()
                val combined = if (existing.isBlank()) spoken else "$existing\n$spoken"
                projectController.setDescriptionInActiveSlot(combined)
            },
            onImportUriSelected = { uri, isFolderTree, onDone ->
                viewModel.bundleAndDocsDelegate.importBundleFromUri(uri, isFolderTree, onDone)
            },
            onGitHubRepoSelected = { repo, onDone ->
                viewModel.bundleAndDocsDelegate.importFromGitHubRepo(repo, onDone)
            },
            onImportedProjectReady = { imported ->
                projectController.selectExistingProject(imported.appName)
                if (imported.appDescription.isNotBlank()) {
                    projectController.setDescriptionInActiveSlot(imported.appDescription)
                }
                showInstructionBanner(
                    "Imported '${imported.appName}'",
                    "Loaded ${imported.importedFileCount} file(s) + APPCODER_DOCS.md. Tap 'Build & Run' or 'Modify' to customize!"
                )
            }
        )
        cardInstructionBanner = findViewById(R.id.card_instruction_banner)
        tvInstructionBannerTitle = findViewById(R.id.tv_instruction_banner_title)
        tvInstructionBannerBody = findViewById(R.id.tv_instruction_banner_body)
        btnDismissInstructionBanner = findViewById(R.id.btn_dismiss_instruction_banner)
        btnPhaseBack = findViewById(R.id.btn_phase_back)

        btnHubOpenBuildMenu = findViewById(R.id.btn_hub_open_build_menu)
        btnHubOpenError = findViewById(R.id.btn_hub_open_error)
        btnDescribeToPaste = findViewById(R.id.btn_describe_to_paste)
        btnErrorToPaste = findViewById(R.id.btn_error_to_paste)
        buildAndRunExistingButton = findViewById(R.id.build_and_run_existing_button)
        requestCounterText = findViewById(R.id.request_counter_text)

        cardCacheWarmup = findViewById(R.id.card_cache_warmup)
        btnStartCacheWarmup = findViewById(R.id.btn_start_cache_warmup)
        btnDismissCacheWarmup = findViewById(R.id.btn_dismiss_cache_warmup)

        tvProjectAssetsSummary = findViewById(R.id.tv_project_assets_summary)

        val appDescriptionInput: TextInputEditText = findViewById(R.id.app_description_input)
        val etPastedResponse: TextInputEditText = findViewById(R.id.et_pasted_response)
        val etErrorOutput: TextInputEditText = findViewById(R.id.et_error_output)

        copyLogButton = findViewById(R.id.copy_log_button)
        logOutput = findViewById(R.id.log_output)
        copyResultButton = findViewById(R.id.copy_result_button)
        aiConclusionOutput = findViewById(R.id.ai_conclusion_output)
        actionButtonsRow = findViewById(R.id.action_buttons_layout)
        continueButton = findViewById(R.id.continue_button)
        modifyFurtherButton = findViewById(R.id.modify_further_button)

        bottomBarView = findViewById(R.id.bottom_bar)
        bottomBarHandleView = findViewById(R.id.bottom_bar_handle)
        loadingIndicator = findViewById(R.id.loading_indicator)
        statusText = findViewById(R.id.status_text)
        primaryActionButton = findViewById(R.id.btn_primary_action)

        scrollController = FileEditorScrollController(
            context = this,
            sectionTabs = findViewById(R.id.section_tabs),
            setupScroll = findViewById(R.id.setup_scroll),
            logScroll = findViewById(R.id.log_scroll),
            resultScroll = findViewById(R.id.result_scroll),
            railTopButton = findViewById(R.id.rail_top_button),
            railEndButton = findViewById(R.id.rail_end_button),
            bottomBar = bottomBarView,
            bottomBarHandle = bottomBarHandleView
        )

        spotlight = FileEditorSpotlightHelper(
            context = this,
            scrollController = scrollController,
            phaseHeaderBar = findViewById(R.id.phase_header_bar),
            btnPhaseBack = btnPhaseBack,
            tvPhaseTitle = findViewById(R.id.tv_phase_title),
            phaseProjectHub = findViewById(R.id.phase_project_hub),
            phaseDescribe = findViewById(R.id.phase_describe),
            phasePaste = findViewById(R.id.phase_paste),
            phaseFixError = findViewById(R.id.phase_fix_error),
            browserPasteCard = findViewById(R.id.browser_paste_card),
            pastedResponseLayout = findViewById(R.id.pasted_response_layout),
            tvPasteStepTitle = findViewById(R.id.tv_paste_step_title),
            etErrorOutput = etErrorOutput,
            onPhaseChanged = { updatePrimaryActionState() }
        )

        val appDescriptionLayout: com.google.android.material.textfield.TextInputLayout =
            findViewById(R.id.app_description_layout)
        com.itsaky.androidide.dialogs.ai.ScrollablePlaceholderHelper.attach(
            inputLayout = appDescriptionLayout,
            editText = appDescriptionInput,
            placeholderText = APP_DESCRIPTION_PLACEHOLDER
        )

        projectController = FileEditorProjectController(
            context = this,
            settings = settings,
            viewModel = viewModel,
            scrollController = scrollController,
            spotlightProvider = { spotlight },
            appNameAutocomplete = findViewById(R.id.app_name_autocomplete),
            btnNewApp = findViewById(R.id.btn_new_app),
            btnBrowseProjects = findViewById(R.id.btn_browse_projects),
            appVersionLayout = findViewById(R.id.app_version_layout),
            appVersionSpinner = findViewById(R.id.app_version_spinner),
            btnStartModifyVersion = findViewById(R.id.btn_start_modify_version),
            btnShareVersionApk = findViewById(R.id.btn_share_version_apk),
            modificationDraftBanner = findViewById(R.id.modification_draft_banner),
            tvModificationDraftTitle = findViewById(R.id.tv_modification_draft_title),
            btnCancelModifyDraft = findViewById(R.id.btn_cancel_modify_draft),
            appDescriptionLayout = findViewById(R.id.app_description_layout),
            appDescriptionInput = appDescriptionInput,
            etPastedResponse = etPastedResponse,
            etErrorOutput = etErrorOutput,
            onShowBanner = ::showInstructionBanner,
            onHideBanner = ::hideInstructionBanner,
            onRefreshActionState = ::updatePrimaryActionState,
            isProgrammaticSyncProvider = { isProgrammaticUiSync },
            setProgrammaticSync = { isProgrammaticUiSync = it }
        )

        browserFlowController = FileEditorBrowserFlowController(
            activity = this,
            settings = settings,
            viewModel = viewModel,
            scrollController = scrollController,
            projectControllerProvider = { projectController },
            spotlightProvider = { spotlight },
            btnHubModelPicker = findViewById(R.id.btn_hub_model_picker),
            btnPhaseModelPicker = findViewById(R.id.btn_phase_model_picker),
            btnOpenAdvancedSettings = findViewById(R.id.btn_open_advanced_settings),
            etPastedResponse = etPastedResponse,
            btnPasteResponse = findViewById(R.id.btn_paste_response),
            btnClearPastedResponse = findViewById(R.id.btn_clear_pasted_response),
            btnRestorePreviousPaste = findViewById(R.id.btn_restore_previous_paste),
            batchContinuationBox = findViewById(R.id.batch_continuation_box),
            tvBatchStatus = findViewById(R.id.tv_batch_status),
            btnBatchPrev = findViewById(R.id.btn_batch_prev),
            tvSelectedBatchLabel = findViewById(R.id.tv_selected_batch_label),
            btnBatchNext = findViewById(R.id.btn_batch_next),
            btnResetBatch = findViewById(R.id.btn_reset_batch),
            btnCopyNextBatchPrompt = findViewById(R.id.btn_copy_next_batch_prompt),
            btnSwitchModelBatch = findViewById(R.id.btn_switch_model_batch),
            btnCopyError = findViewById(R.id.btn_copy_error),
            btnClearError = findViewById(R.id.btn_clear_error),
            etErrorOutput = etErrorOutput,
            loadingIndicator = loadingIndicator,
            requestCounterText = requestCounterText,
            onShowBanner = ::showInstructionBanner,
            onHideBanner = ::hideInstructionBanner,
            onRefreshActionState = ::updatePrimaryActionState,
            onStartFullAuto = { thisInstanceIsOperatingInFullAuto = true },
            onFinishWithResult = { resultIntent ->
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
            },
            onRequestPickUserAssets = { req, callback ->
                launchAssetPicker(req, callback)
            },
            setProgrammaticSync = { isProgrammaticUiSync = it }
        )

        intentHandler = FileEditorIntentHandler(
            context = this,
            settings = settings,
            viewModel = viewModel,
            scrollController = scrollController,
            projectController = projectController,
            spotlightProvider = { spotlight },
            onShowBanner = ::showInstructionBanner,
            onTriggerAutoFix = { browserFlowController.handleFixErrorFromErrorBox() },
            isActivityAlive = { !isFinishing && !isDestroyed }
        )

        enableInnerScrolling(appDescriptionInput)
        enableInnerScrolling(etPastedResponse)
        enableInnerScrolling(etErrorOutput)
    }

    private fun enableInnerScrolling(field: TextInputEditText) {
        field.setOnTouchListener { v, event ->
            val tv = v as TextView
            val canScroll = tv.canScrollVertically(1) || tv.canScrollVertically(-1)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (canScroll) v.parent.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    private fun showInstructionBanner(title: String, body: String) {
        isShowingWarmupRunningBanner = false
        tvInstructionBannerTitle.text = title
        tvInstructionBannerBody.text = body
        cardInstructionBanner.visibility = View.VISIBLE
        statusText.text = "$title — $body"
    }

    private fun hideInstructionBanner() {
        isShowingWarmupRunningBanner = false
        cardInstructionBanner.visibility = View.GONE
    }

    private fun updateCacheWarmupCardVisibility() {
        val gradleCacheDir = com.itsaky.androidide.dialogs.ai.GradleCacheWarmupLauncher
            .resolveDefaultGradleCacheDir(com.itsaky.androidide.utils.Environment.ANDROID_HOME)
        if (!settings.gradleCacheWarmedUp &&
            com.itsaky.androidide.dialogs.ai.GradleCacheWarmupLauncher.hasPopulatedGradleCache(gradleCacheDir)
        ) {
            settings.gradleCacheWarmedUp = true
            settings.gradleCacheWarmupCancelledByUser = false
            com.itsaky.androidide.preferences.internal.GeneralPreferences.isFirstBuild = false
        }

        val shouldShow =
            settings.gradleCacheWarmupCancelledByUser &&
                    !settings.gradleCacheWarmedUp &&
                    !settings.gradleCacheWarmupDismissed &&
                    !com.itsaky.androidide.appcoder.setup.SetupForegroundService.isWarmupRunning

        cardCacheWarmup.visibility = if (shouldShow) View.VISIBLE else View.GONE

        if (com.itsaky.androidide.appcoder.setup.SetupForegroundService.isWarmupRunning) {
            showInstructionBanner(
                "⚙️ Pre-Warming Build Cache (Step 2/2)",
                "Gradle dependencies are still caching in the background (~4 min). You can draft your prompt now — a notification will pop up when ready."
            )
            isShowingWarmupRunningBanner = true
        } else if (isShowingWarmupRunningBanner) {
            hideInstructionBanner()
            statusText.text = if (settings.gradleCacheWarmedUp) "✅ Build cache ready!" else "Ready"
        }
    }

    private fun updateSettingsUpdateBadge(hasUpdate: Boolean) {
        findViewById<Button>(R.id.btn_open_advanced_settings)?.text =
            if (hasUpdate) "⚙ Settings •" else "⚙ Settings"
    }

    private fun launchVoiceDictation() = mediaAndImportDelegate.launchVoiceDictation()

    private fun launchAssetPicker(
        request: com.itsaky.androidide.dialogs.ai.UserAssetRequest,
        onPicked: (List<android.net.Uri>) -> Unit
    ) = mediaAndImportDelegate.launchAssetPicker(request, onPicked)

    private fun refreshProjectAssetsSummary() {
        val appName = projectController.activeAppKey
        val projectDir = if (appName.isNotBlank()) viewModel.projectsBaseDir?.let { File(it, appName) } else null
        val assets = com.itsaky.androidide.dialogs.ai.AssetManagerHelper.listProjectAssets(projectDir)
        if (assets.isEmpty()) {
            tvProjectAssetsSummary.visibility = View.GONE
        } else {
            val preview = assets.take(3).joinToString(", ") { it.substringAfter('(').substringBefore(')') }
            val extra = if (assets.size > 3) " +${assets.size - 3} more" else ""
            tvProjectAssetsSummary.text = "📎 ${assets.size} asset(s) in project: $preview$extra"
            tvProjectAssetsSummary.visibility = View.VISIBLE
        }
    }

    private fun hasIncompleteBatches(): Boolean = viewModel.browserBatchState.value != null

    private fun setupActivityListeners() {
        findViewById<Button>(R.id.btn_import_project_bundle).setOnClickListener {
            mediaAndImportDelegate.showImportChooserDialog()
        }

        findViewById<Button>(R.id.btn_share_project_bundle).setOnClickListener {
            val appName = projectController.getResolvedAppName()
            viewModel.bundleAndDocsDelegate.exportProjectAsTextBundle(
                appName = appName,
                selectedVersion = projectController.getEffectiveBaseVersionForWorkflow(),
                fallbackDescription = projectController.getResolvedDescription()
            )
        }
        btnDismissInstructionBanner.setOnClickListener { hideInstructionBanner() }
        btnPhaseBack.setOnClickListener {
            if (spotlight.currentStep == SpotlightStep.PASTE_OUTPUT) {
                settings.clearExternalChatHandoff(projectController.activeAppKey, projectController.activeVersionKey)
            }
            spotlight.navigateBack()
        }

        btnHubOpenBuildMenu.setOnClickListener {
            val appName = projectController.getResolvedAppName()
            viewModel.openProjectInEditorOnly(appName)
        }
        btnHubOpenError.setOnClickListener { spotlight.apply(SpotlightStep.FIX_ERROR) }
        btnDescribeToPaste.setOnClickListener { spotlight.apply(SpotlightStep.PASTE_OUTPUT) }
        btnErrorToPaste.setOnClickListener { spotlight.apply(SpotlightStep.PASTE_OUTPUT) }

        btnStartCacheWarmup.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("⚡ Warm Up Gradle Cache?")
                .setMessage(
                    "AppCoder will compile a throwaway template project to cache Android SDK 34 & Kotlin dependencies on disk.\n\n" +
                            "• Nothing will be installed on your phone.\n" +
                            "• The temporary project is deleted automatically once done.\n" +
                            "• Safe to cancel anytime — you can always re-run this in ⚙ Settings."
                )
                .setPositiveButton("Start Warm-Up") { _, _ ->
                    viewModel.startGradleCacheWarmup()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        btnDismissCacheWarmup.setOnClickListener {
            settings.gradleCacheWarmupDismissed = true
            updateCacheWarmupCardVisibility()
            Toast.makeText(this, "Skipped — you can run Build Cache Warm-Up anytime in ⚙ Settings.", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btn_voice_description).setOnClickListener {
            launchVoiceDictation()
        }

        findViewById<Button>(R.id.btn_add_assets).setOnClickListener {
            projectController.confirmNewAppNameIfNeeded {
                val appName = projectController.getResolvedAppName()
                val desc = projectController.getResolvedDescription()
                launchAssetPicker(
                    com.itsaky.androidide.dialogs.ai.UserAssetRequest(
                        targetDir = "app/src/main/res/drawable",
                        allowMultiple = true,
                        includeImagesForModel = false,
                        prompt = "Select images or audio files for $appName"
                    )
                ) { uris ->
                    if (uris.isEmpty()) return@launchAssetPicker
                    viewModel.importUserAssetsAsync(appName, desc, uris) { _, saved ->
                        refreshProjectAssetsSummary()
                        Toast.makeText(
                            this,
                            if (saved.isNotEmpty()) "Added ${saved.size} asset(s) to project (auto-included in prompt)."
                            else "No assets imported.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

        findViewById<Button>(R.id.copy_description_button).setOnClickListener {
            val toCopy = projectController.getResolvedDescription()
            if (toCopy.isBlank()) Toast.makeText(this, "Description is empty.", Toast.LENGTH_SHORT).show()
            else {
                BrowserAiBridge.copyToClipboard(this, "App Description", toCopy)
                Toast.makeText(this, "Description copied.", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btn_clear_description).setOnClickListener {
            projectController.setDescriptionInActiveSlot("")
        }

        copyLogButton.setOnClickListener {
            val text = logOutput.text?.toString().orEmpty()
            if (text.isBlank()) Toast.makeText(this, "Log is empty.", Toast.LENGTH_SHORT).show()
            else { BrowserAiBridge.copyToClipboard(this, "AI Log", text); Toast.makeText(this, "Log copied.", Toast.LENGTH_SHORT).show() }
        }

        copyResultButton.setOnClickListener {
            val text = aiConclusionOutput.text?.toString().orEmpty()
            if (text.isBlank()) Toast.makeText(this, "Result is empty.", Toast.LENGTH_SHORT).show()
            else { BrowserAiBridge.copyToClipboard(this, "AI Result", text); Toast.makeText(this, "Result copied.", Toast.LENGTH_SHORT).show() }
        }

        buildAndRunExistingButton.setOnClickListener {
            if (hasIncompleteBatches()) {
                spotlight.apply(SpotlightStep.PASTE_OUTPUT)
                showInstructionBanner("Build Locked", "Finish pasting the remaining batch before building.")
                return@setOnClickListener
            }
            projectController.confirmNewAppNameIfNeeded {
                val appName = projectController.getResolvedAppName()
                if (appName.isNotBlank()) {
                    viewModel.buildAndRunExistingProject(appName, projectController.getEffectiveBaseVersionForWorkflow())
                }
            }
        }

        buildAndRunExistingButton.setOnLongClickListener {
            val selectedAppName = projectController.getResolvedAppName()
            val projectDir = viewModel.projectsBaseDir?.let { File(it, selectedAppName) }
            if (selectedAppName.isBlank() || projectDir == null || !projectDir.exists()) {
                Toast.makeText(this, "Select an existing project first.", Toast.LENGTH_SHORT).show()
            } else {
                ProjectFileUtils.shareProjectAsZip(this, projectDir)
            }
            true
        }

        continueButton.setOnClickListener {
            if (hasIncompleteBatches()) {
                spotlight.apply(SpotlightStep.PASTE_OUTPUT)
                return@setOnClickListener
            }
            if (AutoFixStateManager.isAutoFixModeGloballyActive) AutoFixStateManager.disableAutoFixMode()
            thisInstanceIsOperatingInFullAuto = false
            val dir = viewModel.currentProjectDirVM.value
            if (viewModel.isLoading.value == false && dir != null) {
                setResult(Activity.RESULT_OK, Intent().apply {
                    putExtra(EXTRA_APP_NAME, projectController.getResolvedAppName())
                    putExtra(RESULT_EXTRA_PROJECT_PATH, dir.absolutePath)
                })
                finish()
            }
        }

        modifyFurtherButton.setOnClickListener {
            if (AutoFixStateManager.isAutoFixModeGloballyActive) AutoFixStateManager.disableAutoFixMode()
            thisInstanceIsOperatingInFullAuto = false
            viewModel.updateStateBridge(AiWorkflowState.IDLE)
            scrollController.selectSection(SECTION_SETUP)
            if (!projectController.enterLatestWorkingModificationDraft(focusInput = true)) {
                spotlight.apply(SpotlightStep.WRITE_PROMPT)
            }
        }
    }

    private fun stylePrimaryButton(isDanger: Boolean, enabled: Boolean) {
        val bgRes = if (isDanger) R.color.appcoder_error else R.color.appcoder_primary
        val fgRes = if (isDanger) R.color.appcoder_on_error else R.color.appcoder_on_primary
        primaryActionButton.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        primaryActionButton.setTextColor(ContextCompat.getColor(this, fgRes))
        primaryActionButton.isEnabled = enabled
        primaryActionButton.alpha = if (enabled) 1.0f else 0.4f
    }

    /**
     * Single source of truth for the ONE primary button in the bottom bar.
     * Adapts cleanly to the active workflow phase without duplicates or clutter.
     */
    private fun updatePrimaryActionState() {
        val isLoading = viewModel.isLoading.value ?: false
        val isBrowser = settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION
        val isModifying = viewModel.isModifyingProject.value ?: false
        val batchesPending = hasIncompleteBatches()
        val hasDescription = projectController.hasDescriptionText()
        val hasPaste = projectController.hasPastedResponseText()
        val hasError = projectController.hasErrorText()
        val verKey = projectController.activeVersionKey

        // Keep Hub quick-links and Build button accurate
        btnDescribeToPaste.visibility = if (isBrowser) View.VISIBLE else View.GONE
        btnErrorToPaste.visibility = if (isBrowser) View.VISIBLE else View.GONE
        btnHubOpenError.visibility = if (hasError) View.VISIBLE else View.GONE
        if (hasError) {
            val isTestErr = settings.isVersionErrorFromTests(projectController.activeAppKey, verKey)
            val verLabel = when {
                verKey.startsWith("_v") -> " ($verKey)"
                verKey == VERSION_TEMP_FAILED -> " (Failed Build)"
                else -> ""
            }
            btnHubOpenError.text = if (isTestErr) {
                "🧪 View / Fix Test Failure$verLabel"
            } else {
                "🛠 View / Fix Last Error$verLabel"
            }
        }
        btnHubOpenBuildMenu.visibility = if (!isLoading && projectController.doesActiveProjectExistOnDisk()) View.VISIBLE else View.GONE
        browserFlowController.updatePasteErrorFixUi()

        refreshProjectAssetsSummary()

        val showBuildExisting = isModifying && !isLoading && !projectController.isInModificationDraftMode && !batchesPending && verKey.startsWith("_v")
        buildAndRunExistingButton.visibility = if (showBuildExisting) View.VISIBLE else View.GONE

        // Always keep bottom bar visible when actionable
        bottomBarView.visibility = View.VISIBLE
        bottomBarHandleView.visibility = View.GONE

        // While API / file processing is running, the single primary button transforms into red Stop
        if (isLoading) {
            stylePrimaryButton(isDanger = true, enabled = true)
            primaryActionButton.text = "■ Stop Generation"
            primaryActionButton.setOnClickListener {
                thisInstanceIsOperatingInFullAuto = false
                AutoFixStateManager.disableAutoFixMode()
                viewModel.stopAiGeneration()
                loadingIndicator.visibility = View.GONE
                scrollController.selectSection(SECTION_SETUP)
                updatePrimaryActionState()
                showInstructionBanner("Generation Stopped", "Switch models or edit your prompt and run again.")
            }
            return
        }

        when (spotlight.currentStep) {
            SpotlightStep.PROJECT_HUB -> {
                stylePrimaryButton(isDanger = false, enabled = true)
                when {
                    batchesPending && isBrowser -> {
                        val nextNum = viewModel.browserBatchState.value?.nextBatchNumber ?: 2
                        primaryActionButton.text = "Continue Batch #$nextNum →"
                        primaryActionButton.setOnClickListener { spotlight.apply(SpotlightStep.PASTE_OUTPUT) }
                    }
                    verKey == VERSION_TEMP_FAILED && hasError -> {
                        val isTestErr = settings.isVersionErrorFromTests(projectController.activeAppKey, verKey)
                        primaryActionButton.text = if (isTestErr) "🧪 Open Test Failure & Fix →" else "🛠 Open Error & Fix →"
                        primaryActionButton.setOnClickListener { spotlight.apply(SpotlightStep.FIX_ERROR) }
                    }
                    verKey.startsWith("_v") -> {
                        primaryActionButton.text = "✨ Modify $verKey →"
                        primaryActionButton.setOnClickListener {
                            projectController.enterModificationDraftMode(verKey, focusInput = true)
                        }
                    }
                    else -> {
                        primaryActionButton.text = "Next: Describe App →"
                        primaryActionButton.setOnClickListener {
                            projectController.confirmNewAppNameIfNeeded {
                                spotlight.apply(SpotlightStep.WRITE_PROMPT)
                            }
                        }
                    }
                }
            }

            SpotlightStep.WRITE_PROMPT -> {
                stylePrimaryButton(isDanger = false, enabled = hasDescription)
                primaryActionButton.text = if (isBrowser) {
                    val provider = settings.browserProvider
                    when {
                        !hasDescription -> "Enter Description to Continue"
                        provider.isCopyOnly -> "Copy Prompt (Any Chat)"
                        projectController.isInModificationDraftMode -> "Copy Modify Prompt & Open ${provider.shortName}"
                        else -> "Copy Prompt & Open ${provider.shortName}"
                    }
                } else {
                    when {
                        !hasDescription -> "Enter Description to Generate"
                        projectController.isInModificationDraftMode || isModifying -> "Modify App (API)"
                        else -> "Generate App (API)"
                    }
                }
                primaryActionButton.setOnClickListener {
                    projectController.confirmNewAppNameIfNeeded {
                        browserFlowController.performPrimaryAction()
                    }
                }
            }

            SpotlightStep.PASTE_OUTPUT -> {
                val viewingHistory = browserFlowController.isViewingBatchHistory()
                when {
                    viewingHistory -> {
                        stylePrimaryButton(isDanger = false, enabled = false)
                        primaryActionButton.text = "Tap ▶ Above to Return to Input"
                        primaryActionButton.setOnClickListener(null)
                    }
                    hasPaste -> {
                        stylePrimaryButton(isDanger = false, enabled = true)
                        primaryActionButton.text = "▶ ${browserFlowController.getCurrentApplyButtonLabel()}"
                        primaryActionButton.setOnClickListener { browserFlowController.triggerApplyPastedOutput() }
                    }
                    batchesPending -> {
                        val nextNum = viewModel.browserBatchState.value?.nextBatchNumber ?: 2
                        val p = settings.browserProvider
                        stylePrimaryButton(isDanger = false, enabled = true)
                        primaryActionButton.text = if (p.isCopyOnly) "Copy Batch #$nextNum Prompt" else "Copy Batch #$nextNum & Open ${p.shortName}"
                        primaryActionButton.setOnClickListener { browserFlowController.triggerCopyNextBatch() }
                    }
                    else -> {
                        val awaitingFix = settings.isAwaitingErrorFix(projectController.activeAppKey, projectController.activeVersionKey)
                        stylePrimaryButton(isDanger = false, enabled = false)
                        primaryActionButton.text = if (awaitingFix) "Paste AI Error Fix Above to Build" else "Paste AI Output Above to Build"
                        primaryActionButton.setOnClickListener(null)
                    }
                }
            }

            SpotlightStep.FIX_ERROR -> {
                stylePrimaryButton(isDanger = false, enabled = hasError)
                primaryActionButton.text = if (!hasError) {
                    "No Active Error"
                } else if (isBrowser) {
                    val p = settings.browserProvider
                    if (p.isCopyOnly) "Copy Fix Prompt (Any Chat)" else "Copy Fix & Open ${p.shortName}"
                } else {
                    "Fix Error with API"
                }
                primaryActionButton.setOnClickListener {
                    browserFlowController.handleFixErrorFromErrorBox()
                }
            }
        }
    }

    private fun showDowngradeDialog(data: DowngradeData) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Model Unavailable")
            .setMessage("Model '${data.failedModel}' is unavailable (${data.reason}).\n\nContinue with '${data.fallbackModel}'?")
            .setPositiveButton("Continue with ${data.fallbackModel}") { _, _ ->
                viewModel.saveSelectedModel(data.fallbackModel, isCustom = false)
                browserFlowController.syncUiFromSettings()
                data.resumeAction.invoke()
            }
            .setNegativeButton("Cancel (Keep My Model)") { dialog, _ ->
                dialog.dismiss()
                thisInstanceIsOperatingInFullAuto = false
                AutoFixStateManager.disableAutoFixMode()
                viewModel.cancelWorkflowQuietly("Cancelled (${data.reason}). Kept '${data.failedModel}'.")
                scrollController.selectSection(SECTION_SETUP)
                updatePrimaryActionState()
                showInstructionBanner("Model Unavailable — Cancelled", "Pick another model via the Model Picker and try again.")
            }
            .setCancelable(false)
            .show()
    }

    private fun observeViewModel() {
        com.itsaky.androidide.appcoder.setup.SetupForegroundService.isWarmupRunningLive.observe(this) {
            updateCacheWarmupCardVisibility()
        }

        viewModel.browserBatchState.observe(this) { batch ->
            browserFlowController.onBatchStateUpdated(batch)
        }

        viewModel.projectVersions.observe(this) { options ->
            projectController.onProjectVersionsUpdated(options ?: emptyList())
        }

        viewModel.workflowState.observe(this) { state ->
            val isLoadingVal = viewModel.isLoading.value ?: false
            if (!isLoadingVal) updatePrimaryActionState()
            val showActions = state == AiWorkflowState.READY_FOR_ACTION && !isLoadingVal && !hasIncompleteBatches()
            actionButtonsRow.visibility = if (showActions) View.VISIBLE else View.GONE
            continueButton.isEnabled = showActions
            modifyFurtherButton.isEnabled = showActions

            if (showActions && thisInstanceIsOperatingInFullAuto && AutoFixStateManager.isAutoFixModeGloballyActive && !autoProceedAfterVmWorkIsPending) {
                autoProceedAfterVmWorkIsPending = true
                Handler(Looper.getMainLooper()).postDelayed({
                    if (!isFinishing && !isDestroyed && thisInstanceIsOperatingInFullAuto && AutoFixStateManager.isAutoFixModeGloballyActive) {
                        browserFlowController.performPrimaryAction(
                            isTriggeredForImmediateReturn = true,
                            isIncomingAutoRetry = intent.getBooleanExtra(EXTRA_IS_AUTO_RETRY_ATTEMPT, false)
                        )
                    }
                    autoProceedAfterVmWorkIsPending = false
                }, 300)
            }
        }

        viewModel.isLoading.observe(this) { isLoading ->
            val isProcessing = isLoading ?: false
            if (isProcessing && !wasProcessing && !suppressAutoSwitch && settings.executionMode == ExecutionMode.API) {
                scrollController.selectSection(SECTION_LOG)
            }
            wasProcessing = isProcessing

            loadingIndicator.visibility = if (isProcessing) View.VISIBLE else View.GONE
            projectController.setProcessingEnabled(!isProcessing)
            browserFlowController.setProcessingEnabled(!isProcessing)

            val showActions = (viewModel.workflowState.value == AiWorkflowState.READY_FOR_ACTION) && !isProcessing && !hasIncompleteBatches()
            actionButtonsRow.visibility = if (showActions) View.VISIBLE else View.GONE
            continueButton.isEnabled = showActions
            modifyFurtherButton.isEnabled = showActions
            updatePrimaryActionState()
        }

        viewModel.logOutputText.observe(this) { text ->
            logOutput.setText(AiLogColorizer.format(text ?: ""), TextView.BufferType.SPANNABLE)
            scrollController.onLogTextUpdated()
        }

        viewModel.aiConclusion.observe(this) { conclusion ->
            val hasConclusion = !conclusion.isNullOrBlank()
            aiConclusionOutput.text = if (hasConclusion) "AI Conclusion:\n$conclusion\n" else ""
            val shouldAutoSwitch = hasConclusion && conclusion != lastShownConclusion && !suppressAutoSwitch && !thisInstanceIsOperatingInFullAuto && !hasIncompleteBatches()
            if (hasConclusion) lastShownConclusion = conclusion else lastShownConclusion = null
            scrollController.onResultUpdated(hasConclusion, shouldAutoSwitch)
        }

        viewModel.statusText.observe(this) { text ->
            statusText.text = if (viewModel.isLoading.value == true && !text.isNullOrBlank()) "⏳ $text" else text
        }

        viewModel.actionButtonsVisible.observe(this) { visible ->
            val show = visible && (viewModel.isLoading.value != true) && !hasIncompleteBatches()
            actionButtonsRow.visibility = if (show) View.VISIBLE else View.GONE
            continueButton.isEnabled = show
            modifyFurtherButton.isEnabled = show
            updatePrimaryActionState()
        }

        viewModel.isModifyingProject.observe(this) { updatePrimaryActionState() }

        viewModel.existingProjectNames.observe(this) { names ->
            projectController.onExistingProjectNamesUpdated(names ?: emptyList())
        }

        viewModel.uiErrorEvent.observe(this) { errorMessage ->
            errorMessage?.let { msg ->
                loadingIndicator.visibility = View.GONE
                projectController.setErrorTextInActiveSlot(msg)
                spotlight.apply(SpotlightStep.FIX_ERROR)
                showInstructionBanner("Error Occurred", "Details saved below — copy or fix directly.")

                MaterialAlertDialogBuilder(this)
                    .setTitle("Error (Saved in Error Box)")
                    .setMessage(msg)
                    .setPositiveButton("Copy Error") { dialog, _ ->
                        BrowserAiBridge.copyToClipboard(this, "AppCoder Error", msg)
                        Toast.makeText(this, "Error copied.", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                    .setNegativeButton("OK") { dialog, _ -> dialog.dismiss() }
                    .show()

                thisInstanceIsOperatingInFullAuto = false
                AutoFixStateManager.disableAutoFixMode()
                viewModel.consumedUiErrorEvent()
            }
        }

        viewModel.downgradePromptEvent.observe(this) { data ->
            if (data != null) {
                showDowngradeDialog(data)
                viewModel.clearDowngradeEvent()
            }
        }

        viewModel.dailyRequestCount.observe(this) { (modelName, count) ->
            requestCounterText.text = "API Requests Today ($modelName): $count"
        }
    }
}