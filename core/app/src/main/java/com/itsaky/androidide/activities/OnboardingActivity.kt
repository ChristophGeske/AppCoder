package com.itsaky.androidide.activities

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.github.appintro.AppIntro2
import com.github.appintro.AppIntroPageTransformerType
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.itsaky.androidide.R
import com.itsaky.androidide.R.string
import com.itsaky.androidide.app.configuration.IDEBuildConfigProvider
import com.itsaky.androidide.app.configuration.IJdkDistributionProvider
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.GradleCacheWarmupLauncher
import com.itsaky.androidide.dialogs.ai.OnboardingAction
import com.itsaky.androidide.dialogs.ai.OnboardingFlowCoordinator
import com.itsaky.androidide.dialogs.ai.OnboardingFlowState
import com.itsaky.androidide.dialogs.ai.OnboardingToolchainValidator
import com.itsaky.androidide.dialogs.ai.StartupPermissionPlanner
import com.itsaky.androidide.fragments.onboarding.IdeSetupConfigurationFragment
import com.itsaky.androidide.fragments.onboarding.OnboardingInfoFragment
import com.itsaky.androidide.fragments.onboarding.PermissionsFragment
import com.itsaky.androidide.models.JdkDistribution
import com.itsaky.androidide.preferences.internal.prefManager
import com.itsaky.androidide.tasks.launchAsyncWithProgress
import com.itsaky.androidide.ui.themes.IThemeManager
import com.itsaky.androidide.utils.Environment
import com.termux.shared.android.PackageUtils
import com.termux.shared.markdown.MarkdownUtils
import com.termux.shared.termux.TermuxConstants
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext

class OnboardingActivity : AppIntro2() {

  private lateinit var settingsStore: AppCoderSettingsStore

  private var isDeviceBlocked = false
  private var hasLoadedJdkOnce = false
  private var isShowingPermissionsSlide = false
  private var userConfirmedPermissionsStep = false

  @Volatile private var isReloadingToolchain = false
  private var hasAutoLaunchedTerminal = false
  private var isTerminalRunning = false
  private var isLaunchingNextScreen = false
  private var incompleteSetupDialog: AlertDialog? = null

  private val terminalActivityCallback = registerForActivityResult(
    ActivityResultContracts.StartActivityForResult()
  ) {
    Log.d(TAG, "TerminalActivity: resultCode=${it.resultCode}")
    isTerminalRunning = false
    if (!isFinishing && !isDestroyed) {
      reloadJdkDistInfo {
        evaluateStartupFlow()
      }
    }
  }

  private val activityScope =
    CoroutineScope(Dispatchers.Main + CoroutineName("OnboardingActivity"))

  private var listJdkInstallationsJob: Job? = null

  companion object {
    private const val TAG = "OnboardingActivity"
    private const val KEY_ARCHCONFIG_WARNING_IS_SHOWN = "ide.archConfig.experimentalWarning.isShown"
    private const val STATE_AUTO_LAUNCHED_TERMINAL = "state_auto_launched_terminal"
    private const val STATE_USER_CONFIRMED_PERMISSIONS = "state_user_confirmed_permissions"
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    IThemeManager.getInstance().applyTheme(this)

    super.onCreate(savedInstanceState)

    hasAutoLaunchedTerminal = savedInstanceState?.getBoolean(STATE_AUTO_LAUNCHED_TERMINAL, false) ?: false
    userConfirmedPermissionsStep = savedInstanceState?.getBoolean(STATE_USER_CONFIRMED_PERMISSIONS, false) ?: false

    settingsStore = AppCoderSettingsStore(this)

    setSwipeLock(true)
    setTransformer(AppIntroPageTransformerType.Fade)
    setProgressIndicator()
    showStatusBar(true)
    isIndicatorEnabled = false
    isWizardMode = true

    if (!PackageUtils.isCurrentUserThePrimaryUser(this)) {
      isDeviceBlocked = true
      val errorMessage = getString(
        string.bootstrap_error_not_primary_user_message,
        MarkdownUtils.getMarkdownCodeForString(TermuxConstants.TERMUX_PREFIX_DIR_PATH, false)
      )
      addSlide(
        OnboardingInfoFragment.newInstance(
          getString(string.title_unsupported_user),
          errorMessage,
          R.drawable.ic_alert,
          ContextCompat.getColor(this, R.color.color_error)
        )
      )
      return
    }

    if (isInstalledOnSdCard()) {
      isDeviceBlocked = true
      val errorMessage = getString(
        string.bootstrap_error_installed_on_portable_sd,
        MarkdownUtils.getMarkdownCodeForString(TermuxConstants.TERMUX_PREFIX_DIR_PATH, false)
      )
      addSlide(
        OnboardingInfoFragment.newInstance(
          getString(string.title_install_location_error),
          errorMessage,
          R.drawable.ic_alert,
          ContextCompat.getColor(this, R.color.color_error)
        )
      )
      return
    }

    if (!checkDeviceSupported()) {
      isDeviceBlocked = true
      return
    }

    val initialSnapshot = StartupPermissionPlanner.captureSnapshot(this)
    val needsPermissionsSlide = !initialSnapshot.hasAllRequiredPermissions() ||
            (!settingsStore.permissionsFlowCompleted && !initialSnapshot.hasAllPermissionsIncludingOptional())

    if (needsPermissionsSlide) {
      isShowingPermissionsSlide = true
      addSlide(PermissionsFragment.newInstance(this))
    } else {
      isShowingPermissionsSlide = false
      addSlide(IdeSetupConfigurationFragment.newInstance(this))
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putBoolean(STATE_AUTO_LAUNCHED_TERMINAL, hasAutoLaunchedTerminal)
    outState.putBoolean(STATE_USER_CONFIRMED_PERMISSIONS, userConfirmedPermissionsStep)
  }

  override fun onResume() {
    super.onResume()
    if (isLaunchingNextScreen || isDeviceBlocked || isTerminalRunning || isReloadingToolchain) return
    if (!hasLoadedJdkOnce) {
      hasLoadedJdkOnce = true
      reloadJdkDistInfo {
        evaluateStartupFlow()
      }
    } else {
      evaluateStartupFlow()
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    runCatching { incompleteSetupDialog?.dismiss() }
    incompleteSetupDialog = null
    activityScope.cancel("Activity is being destroyed")
  }

  override fun onNextPressed(currentFragment: Fragment?) {
    // No-op
  }

  override fun onDonePressed(currentFragment: Fragment?) {
    if (!IDEBuildConfigProvider.getInstance().supportsCpuAbi()) {
      finishAffinity()
      return
    }

    val snapshot = StartupPermissionPlanner.captureSnapshot(this)
    if (!snapshot.hasAllRequiredPermissions()) {
      Toast.makeText(this, R.string.msg_grant_permissions, Toast.LENGTH_SHORT).show()
      return
    }

    // User explicitly tapped the lower-right checkmark with the 2 required permissions granted
    userConfirmedPermissionsStep = true
    settingsStore.permissionsFlowCompleted = true

    val toolchain = OnboardingToolchainValidator.inspect(
      installedJdkCount = IJdkDistributionProvider.getInstance().installedDistributions.size,
      androidHome = Environment.ANDROID_HOME
    )
    if (!toolchain.isComplete) {
      launchTerminalSetupNow()
      return
    }

    evaluateStartupFlow()
  }

  fun onPermissionsChecklistUpdated() {
    if (!isLaunchingNextScreen && !isDeviceBlocked && !isTerminalRunning && !isReloadingToolchain) {
      evaluateStartupFlow()
    }
  }

  private fun evaluateStartupFlow() {
    if (isFinishing || isDestroyed || isLaunchingNextScreen) return
    if (incompleteSetupDialog?.isShowing == true) return

    val snapshot = StartupPermissionPlanner.captureSnapshot(this)
    val isConfirmed = !isShowingPermissionsSlide || userConfirmedPermissionsStep || settingsStore.permissionsFlowCompleted

    if (OnboardingFlowCoordinator.shouldMarkPermissionsFlowCompleted(snapshot, isConfirmed)) {
      settingsStore.permissionsFlowCompleted = true
    }

    val toolchain = OnboardingToolchainValidator.inspect(
      installedJdkCount = IJdkDistributionProvider.getInstance().installedDistributions.size,
      androidHome = Environment.ANDROID_HOME
    )

    val projectsDir = Environment.PROJECTS_DIR
    val state = OnboardingFlowState(
      isDeviceBlocked = isDeviceBlocked,
      isPromptCurrentlyOpen = false,
      isTerminalRunning = isTerminalRunning,
      isLoadingToolchain = isReloadingToolchain,
      hasLaunchedNextScreen = isLaunchingNextScreen,
      userPausedRequiredPrompt = false,
      hasAutoLaunchedTerminal = hasAutoLaunchedTerminal,
      permissionSnapshot = snapshot,
      isPermissionsStepConfirmed = isConfirmed,
      toolchainStatus = toolchain,
      hasPendingExternalChatReturn = settingsStore.hasPendingExternalChatReturn(),
      shouldAutoStartWarmup = GradleCacheWarmupLauncher.shouldAutoStartWarmup(
        settings = settingsStore,
        projectsBaseDir = projectsDir,
        hasStoragePermission = snapshot.hasStorage,
        gradleCacheDir = GradleCacheWarmupLauncher.resolveDefaultGradleCacheDir(Environment.ANDROID_HOME)
      )
    )

    when (val action = OnboardingFlowCoordinator.decideNextAction(state)) {
      OnboardingAction.Wait -> Unit
      is OnboardingAction.PromptPermission -> Unit
      OnboardingAction.LaunchTerminalSetup -> {
        launchTerminalSetupNow()
      }
      is OnboardingAction.ShowIncompleteToolchainRetry -> {
        showIncompleteToolchainRetryDialog(action.missingComponents)
      }
      OnboardingAction.OpenExternalChatReturn -> {
        isLaunchingNextScreen = true
        val handoff = settingsStore.getPendingExternalChatHandoff()
        if (handoff != null) {
          val intent = FileEditorActivity.newIntent(this, projectsDir.absolutePath).apply {
            putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, handoff.appName)
            putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, true)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
          }
          startActivity(intent)
          finish()
        } else {
          openAiHomeScreen()
        }
      }
      OnboardingAction.LaunchFirstAutoWarmupBuild -> {
        val canStartActivityNow =
          lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                  (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M &&
                          android.provider.Settings.canDrawOverlays(this))

        if (!canStartActivityNow) {
          com.itsaky.androidide.appcoder.setup.SetupForegroundService.startOrUpdate(
            this,
            "SDK ready! Open AppCoder to automatically finish the 1-time build-cache warm-up."
          )
          return
        }

        isLaunchingNextScreen = true
        settingsStore.autoWarmupTriggeredOnce = true
        com.itsaky.androidide.appcoder.setup.SetupForegroundService.startOrUpdate(
          this,
          "Step 2/2: Pre-warming Gradle build cache in the background. You'll receive a notification as soon as AppCoder is ready."
        )
        GradleCacheWarmupLauncher.launch(
          context = this,
          projectsBaseDir = projectsDir,
          scope = activityScope,
          onLaunched = { finish() },
          onError = { err ->
            settingsStore.autoWarmupTriggeredOnce = false
            com.itsaky.androidide.appcoder.setup.SetupForegroundService.stop(this)
            Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            openAiHomeScreen()
          }
        )
      }
      OnboardingAction.OpenAiHomeScreen -> {
        isLaunchingNextScreen = true
        if (hasAutoLaunchedTerminal) {
          com.itsaky.androidide.appcoder.setup.SetupForegroundService.completeWithNotification(this)
        }
        openAiHomeScreen()
      }
      OnboardingAction.OpenAiHomeScreen -> {
        isLaunchingNextScreen = true
        openAiHomeScreen()
      }
    }
  }

  private fun showIncompleteToolchainRetryDialog(missingComponents: List<String>) {
    if (incompleteSetupDialog?.isShowing == true) return
    com.itsaky.androidide.appcoder.setup.SetupForegroundService.stop(this)
    val message = OnboardingToolchainValidator.formatIncompleteSetupMessage(
      missingComponents = missingComponents,
      usableBytes = filesDir.usableSpace
    )
    incompleteSetupDialog = MaterialAlertDialogBuilder(this)
      .setTitle("Setup Did Not Finish")
      .setMessage(message)
      .setCancelable(false)
      .setPositiveButton("Retry Setup") { dialog, _ ->
        dialog.dismiss()
        incompleteSetupDialog = null
        launchTerminalSetupNow()
      }
      .setNegativeButton("Close App") { dialog, _ ->
        dialog.dismiss()
        incompleteSetupDialog = null
        finish()
      }
      .show()
  }

  private fun launchTerminalSetupNow() {
    hasAutoLaunchedTerminal = true
    isTerminalRunning = true
    com.itsaky.androidide.appcoder.setup.SetupForegroundService.startOrUpdate(
      this,
      "Step 1/2: Installing JDK 17 & Android SDK 34 (~10 min total). You can leave AppCoder — we'll notify you when ready."
    )
    val setupFragment = IdeSetupConfigurationFragment.newInstance(this)
    val intent = Intent(this, TerminalActivity::class.java).apply {
      putExtra(TerminalActivity.EXTRA_ONBOARDING_RUN_IDESETUP, true)
      putExtra(
        TerminalActivity.EXTRA_ONBOARDING_RUN_IDESETUP_ARGS,
        setupFragment.buildIdeSetupArguments()
      )
    }
    terminalActivityCallback.launch(intent)
  }

  private fun openAiHomeScreen() {
    val intent = FileEditorActivity.newIntent(this, Environment.PROJECTS_DIR.absolutePath).apply {
      addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    startActivity(intent)
    finish()
  }

  private inline fun reloadJdkDistInfo(crossinline distConsumer: (List<JdkDistribution>) -> Unit) {
    listJdkInstallationsJob?.cancel("Reloading JDK distributions")
    isReloadingToolchain = true

    val job = activityScope.launchAsyncWithProgress(
      Dispatchers.Default,
      configureFlashbar = { builder, _ ->
        builder.message(string.please_wait)
      }
    ) { _, _ ->
      val distributionProvider = IJdkDistributionProvider.getInstance()
      distributionProvider.loadDistributions()
      withContext(Dispatchers.Main) {
        isReloadingToolchain = false
        distConsumer(distributionProvider.installedDistributions)
      }
    }

    if (job == null) {
      isReloadingToolchain = false
      return
    }

    listJdkInstallationsJob = job
    job.invokeOnCompletion { cause ->
      if (listJdkInstallationsJob === job) {
        listJdkInstallationsJob = null
        if (cause != null) {
          isReloadingToolchain = false
        }
      }
    }
  }

  private fun isInstalledOnSdCard(): Boolean {
    return PackageUtils.isAppInstalledOnExternalStorage(this) &&
            TermuxConstants.TERMUX_FILES_DIR_PATH != filesDir.absolutePath
      .replace("^/data/user/0/".toRegex(), "/data/data/")
  }

  private fun checkDeviceSupported(): Boolean {
    val configProvider = IDEBuildConfigProvider.getInstance()

    if (!configProvider.supportsCpuAbi()) {
      addSlide(
        OnboardingInfoFragment.newInstance(
          getString(string.title_unsupported_device),
          getString(
            string.msg_unsupported_device,
            configProvider.cpuArch.abi,
            configProvider.deviceArch.abi
          ),
          R.drawable.ic_alert,
          ContextCompat.getColor(this, R.color.color_error)
        )
      )
      return false
    }

    if (configProvider.cpuArch != configProvider.deviceArch) {
      if (!archConfigExperimentalWarningIsShown()) {
        addSlide(
          OnboardingInfoFragment.newInstance(
            getString(string.title_experiment_flavor),
            getString(
              string.msg_experimental_flavor,
              configProvider.cpuArch.abi,
              configProvider.deviceArch.abi
            ),
            R.drawable.ic_alert,
            ContextCompat.getColor(this, R.color.color_warning)
          )
        )
        prefManager.putBoolean(KEY_ARCHCONFIG_WARNING_IS_SHOWN, true)
      }
    }

    return true
  }

  private fun archConfigExperimentalWarningIsShown() =
    prefManager.getBoolean(KEY_ARCHCONFIG_WARNING_IS_SHOWN, false)
}