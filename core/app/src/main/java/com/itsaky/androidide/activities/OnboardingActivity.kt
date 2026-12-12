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
import com.itsaky.androidide.dialogs.ai.AppCoderPermissionFlow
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
  private lateinit var permissionFlow: AppCoderPermissionFlow

  private var isDeviceBlocked = false
  private var hasLoadedJdkOnce = false
  private var hasAutoLaunchedTerminal = false
  private var isTerminalRunning = false
  private var isLaunchingNextScreen = false
  private var incompleteSetupDialog: AlertDialog? = null

  private val runtimePermissionLauncher = registerForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { isGranted ->
    permissionFlow.onRuntimePermissionResult(isGranted)
  }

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
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    IThemeManager.getInstance().applyTheme(this)

    super.onCreate(savedInstanceState)

    hasAutoLaunchedTerminal = savedInstanceState?.getBoolean(STATE_AUTO_LAUNCHED_TERMINAL, false) ?: false

    settingsStore = AppCoderSettingsStore(this)
    permissionFlow = AppCoderPermissionFlow(
      activity = this,
      settings = settingsStore,
      runtimePermissionLauncher = runtimePermissionLauncher,
      onStateChanged = {
        evaluateStartupFlow()
      }
    )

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

    if (!PermissionsFragment.areAllPermissionsGranted(this)) {
      addSlide(PermissionsFragment.newInstance(this))
    } else {
      addSlide(IdeSetupConfigurationFragment.newInstance(this))
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putBoolean(STATE_AUTO_LAUNCHED_TERMINAL, hasAutoLaunchedTerminal)
  }

  override fun onResume() {
    super.onResume()
    permissionFlow.onActivityResumed()
    if (isLaunchingNextScreen || isDeviceBlocked || isTerminalRunning) return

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
    permissionFlow.dismiss()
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

  private fun evaluateStartupFlow() {
    if (isFinishing || isDestroyed || isLaunchingNextScreen) return
    if (incompleteSetupDialog?.isShowing == true) return

    val snapshot = StartupPermissionPlanner.captureSnapshot(this)
    val dismissedOptional = permissionFlow.dismissedOptionalIds()

    if (OnboardingFlowCoordinator.shouldMarkPermissionsFlowCompleted(snapshot, dismissedOptional)) {
      settingsStore.permissionsFlowCompleted = true
    }

    val toolchain = OnboardingToolchainValidator.inspect(
      installedJdkCount = IJdkDistributionProvider.getInstance().installedDistributions.size,
      androidHome = Environment.ANDROID_HOME
    )

    val projectsDir = Environment.PROJECTS_DIR
    val state = OnboardingFlowState(
      isDeviceBlocked = isDeviceBlocked,
      isPromptCurrentlyOpen = permissionFlow.isPromptInProgress,
      isTerminalRunning = isTerminalRunning,
      hasLaunchedNextScreen = isLaunchingNextScreen,
      userPausedRequiredPrompt = permissionFlow.userPausedRequiredPrompt,
      hasAutoLaunchedTerminal = hasAutoLaunchedTerminal,
      permissionSnapshot = snapshot,
      dismissedOptionalPermissions = dismissedOptional,
      toolchainStatus = toolchain,
      hasPendingExternalChatReturn = settingsStore.hasPendingExternalChatReturn(),
      shouldAutoStartWarmup = GradleCacheWarmupLauncher.shouldAutoStartWarmup(
        settings = settingsStore,
        projectsBaseDir = projectsDir,
        hasStoragePermission = snapshot.hasStorage
      )
    )

    when (val action = OnboardingFlowCoordinator.decideNextAction(state)) {
      OnboardingAction.Wait -> Unit
      is OnboardingAction.PromptPermission -> {
        permissionFlow.promptStep(action.step, snapshot)
      }
      OnboardingAction.LaunchTerminalSetup -> {
        launchTerminalSetupNow()
      }
      is OnboardingAction.ShowIncompleteToolchainRetry -> {
        showIncompleteToolchainRetryDialog(action.missingComponents)
      }
      OnboardingAction.OpenExternalChatReturn -> {
        isLaunchingNextScreen = true
        val pendingApp = settingsStore.consumePendingExternalChatReturnApp()
        if (!pendingApp.isNullOrBlank()) {
          val intent = FileEditorActivity.newIntent(this, projectsDir.absolutePath).apply {
            putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, pendingApp)
            putExtra(FileEditorActivity.EXTRA_FOCUS_PASTE_STEP, true)
          }
          startActivity(intent)
          finish()
        } else {
          openAiHomeScreen()
        }
      }
      OnboardingAction.LaunchFirstAutoWarmupBuild -> {
        isLaunchingNextScreen = true
        settingsStore.autoWarmupTriggeredOnce = true
        GradleCacheWarmupLauncher.launch(
          context = this,
          projectsBaseDir = projectsDir,
          scope = activityScope,
          onLaunched = { finish() },
          onError = { err ->
            Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            openAiHomeScreen()
          }
        )
      }
      OnboardingAction.OpenAiHomeScreen -> {
        isLaunchingNextScreen = true
        openAiHomeScreen()
      }
    }
  }

  private fun showIncompleteToolchainRetryDialog(missingComponents: List<String>) {
    if (incompleteSetupDialog?.isShowing == true) return
    val missingList = missingComponents.joinToString("\n• ", prefix = "• ")
    incompleteSetupDialog = MaterialAlertDialogBuilder(this)
      .setTitle("Setup Did Not Finish")
      .setMessage(
        "Some required Android build tools did not finish installing:\n\n$missingList\n\n" +
                "Make sure you have at least 4–5 GB of free storage and a stable Wi-Fi connection, keep the terminal screen open, and tap Retry Setup."
      )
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
    startActivity(FileEditorActivity.newIntent(this, Environment.PROJECTS_DIR.absolutePath))
    finish()
  }

  private inline fun reloadJdkDistInfo(crossinline distConsumer: (List<JdkDistribution>) -> Unit) {
    listJdkInstallationsJob?.cancel("Reloading JDK distributions")

    listJdkInstallationsJob = activityScope.launchAsyncWithProgress(
      Dispatchers.Default,
      configureFlashbar = { builder, _ ->
        builder.message(string.please_wait)
      }
    ) { _, _ ->
      val distributionProvider = IJdkDistributionProvider.getInstance()
      distributionProvider.loadDistributions()
      withContext(Dispatchers.Main) {
        distConsumer(distributionProvider.installedDistributions)
      }
    }.also {
      it?.invokeOnCompletion {
        listJdkInstallationsJob = null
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