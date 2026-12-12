package com.itsaky.androidide.dialogs.ai

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppCoderStartupCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fullToolchain() = ToolchainStatus(
        hasJdk = true,
        hasAndroidHome = true,
        hasBuildTools = true,
        hasPlatforms = true
    )

    private fun emptyToolchain() = ToolchainStatus(
        hasJdk = false,
        hasAndroidHome = false,
        hasBuildTools = false,
        hasPlatforms = false
    )

    @Test
    fun delayedOrOpenPermissionPopup_neverStartsSetupOrBuildPrematurely() {
        val snapshot = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = true,
            hasInstallUnknownApps = true,
            hasNotifications = false,
            hasOverlay = false
        )

        // Even if tools are ready and warmup is eligible, an open/unanswered popup MUST keep coordinator in Wait
        val actionWhilePopupOpen = OnboardingFlowCoordinator.decideNextAction(
            OnboardingFlowState(
                isPromptCurrentlyOpen = true,
                permissionSnapshot = snapshot,
                toolchainStatus = fullToolchain(),
                shouldAutoStartWarmup = true
            )
        )
        assertEquals(OnboardingAction.Wait, actionWhilePopupOpen)

        // Once the popup closes (and optional permission still unhandled), it prompts permissions BEFORE building
        val actionWhenIdle = OnboardingFlowCoordinator.decideNextAction(
            OnboardingFlowState(
                isPromptCurrentlyOpen = false,
                permissionSnapshot = snapshot,
                toolchainStatus = fullToolchain(),
                shouldAutoStartWarmup = true
            )
        )
        assertEquals(OnboardingAction.PromptPermission(StartupPermissionStep.NOTIFICATIONS), actionWhenIdle)
    }

    @Test
    fun ungrantedRequiredPermissions_neverLaunchTerminalOrBuildEvenWhenPaused() {
        val missingStorage = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = false,
            hasInstallUnknownApps = true,
            hasNotifications = true,
            hasOverlay = true
        )

        // User tapped "Not Now" on Storage popup -> MUST Wait on PermissionsFragment, NEVER launch setup or build
        val pausedAction = OnboardingFlowCoordinator.decideNextAction(
            OnboardingFlowState(
                userPausedRequiredPrompt = true,
                permissionSnapshot = missingStorage,
                toolchainStatus = fullToolchain(),
                shouldAutoStartWarmup = true
            )
        )
        assertEquals(OnboardingAction.Wait, pausedAction)

        // Permissions flow must NOT be marked complete while Storage is still missing
        assertFalse(
            OnboardingFlowCoordinator.shouldMarkPermissionsFlowCompleted(
                snapshot = missingStorage,
                dismissedOptionalPermissions = setOf("notifications", "overlay", "storage")
            )
        )
    }

    @Test
    fun partialSdkInstallMissingBuildTools_isDetectedAndShowsRetryInsteadOfBuilding() {
        val androidHome = tempFolder.newFolder("android-sdk")
        // Simulate aborted idesetup: android-sdk and platforms exist, but build-tools is missing
        val platform34 = File(androidHome, "platforms/android-34").apply { mkdirs() }
        File(platform34, "android.jar").writeText("stub")

        val partialStatus = OnboardingToolchainValidator.inspect(
            installedJdkCount = 1,
            androidHome = androidHome
        )
        assertFalse(partialStatus.isComplete)
        assertFalse(partialStatus.hasBuildTools)
        assertTrue(partialStatus.missingComponents.any { it.contains("Build-Tools") })

        val granted = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = true,
            hasInstallUnknownApps = true,
            hasNotifications = true,
            hasOverlay = true
        )

        // After terminal already ran once and exited with missing build-tools -> ShowIncompleteToolchainRetry, NOT warmup build!
        val actionAfterFailedTerminal = OnboardingFlowCoordinator.decideNextAction(
            OnboardingFlowState(
                hasAutoLaunchedTerminal = true,
                permissionSnapshot = granted,
                toolchainStatus = partialStatus,
                shouldAutoStartWarmup = true
            )
        )
        assertTrue(actionAfterFailedTerminal is OnboardingAction.ShowIncompleteToolchainRetry)
        val missing = (actionAfterFailedTerminal as OnboardingAction.ShowIncompleteToolchainRetry).missingComponents
        assertTrue(missing.any { it.contains("Build-Tools") })

        // Once build-tools/34.0.4 is populated, validator reports complete
        val bt34 = File(androidHome, "build-tools/34.0.4").apply { mkdirs() }
        File(bt34, "aapt2").writeText("binary")
        val completeStatus = OnboardingToolchainValidator.inspect(
            installedJdkCount = 1,
            androidHome = androidHome
        )
        assertTrue(completeStatus.isComplete)
        assertTrue(completeStatus.missingComponents.isEmpty())
    }

    @Test
    fun fullColdInstallLifecycleSimulation_fromFirstLaunchToSecondLaunch() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        val projectsDir = tempFolder.newFolder("projects")
        val sdkDir = tempFolder.newFolder("sdk")

        var snapshot = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = false,
            hasInstallUnknownApps = false,
            hasNotifications = false,
            hasOverlay = false
        )
        val dismissedOptional = mutableSetOf<String>()
        var jdkCount = 0
        var hasAutoLaunchedTerminal = false

        fun nextAction(isPromptOpen: Boolean = false, isTerminalRunning: Boolean = false): OnboardingAction {
            val toolchain = OnboardingToolchainValidator.inspect(jdkCount, sdkDir)
            return OnboardingFlowCoordinator.decideNextAction(
                OnboardingFlowState(
                    isPromptCurrentlyOpen = isPromptOpen,
                    isTerminalRunning = isTerminalRunning,
                    hasAutoLaunchedTerminal = hasAutoLaunchedTerminal,
                    permissionSnapshot = snapshot,
                    dismissedOptionalPermissions = dismissedOptional,
                    toolchainStatus = toolchain,
                    shouldAutoStartWarmup = GradleCacheWarmupLauncher.shouldAutoStartWarmup(
                        settings = store,
                        projectsBaseDir = projectsDir,
                        hasStoragePermission = snapshot.hasStorage
                    )
                )
            )
        }

        // Step 1: Notifications requested; while dialog is open, re-evaluation MUST Wait
        assertEquals(OnboardingAction.PromptPermission(StartupPermissionStep.NOTIFICATIONS), nextAction())
        assertEquals(OnboardingAction.Wait, nextAction(isPromptOpen = true))
        dismissedOptional.add(StartupPermissionStep.NOTIFICATIONS.id)

        // Step 2: Overlay skipped
        assertEquals(OnboardingAction.PromptPermission(StartupPermissionStep.OVERLAY), nextAction())
        dismissedOptional.add(StartupPermissionStep.OVERLAY.id)

        // Step 3: Install APKs -> user backs out without enabling -> MUST re-prompt, NOT launch terminal
        assertEquals(OnboardingAction.PromptPermission(StartupPermissionStep.INSTALL_APKS), nextAction())
        assertEquals(OnboardingAction.PromptPermission(StartupPermissionStep.INSTALL_APKS), nextAction())
        snapshot = snapshot.copy(hasInstallUnknownApps = true)

        // Step 4: Storage -> granted -> immediately launches Terminal setup
        assertEquals(OnboardingAction.PromptPermission(StartupPermissionStep.STORAGE), nextAction())
        snapshot = snapshot.copy(hasStorage = true)
        assertEquals(OnboardingAction.LaunchTerminalSetup, nextAction())

        // Step 5: Terminal running -> MUST Wait
        hasAutoLaunchedTerminal = true
        assertEquals(OnboardingAction.Wait, nextAction(isTerminalRunning = true))

        // Step 6: Terminal finishes with partial SDK (JDK only, no build-tools/platforms) -> Retry dialog, NOT warmup
        jdkCount = 1
        assertTrue(nextAction() is OnboardingAction.ShowIncompleteToolchainRetry)

        // Step 7: Retry succeeds and installs build-tools + platforms -> launches First Auto Warmup Build
        File(sdkDir, "build-tools/34.0.4").apply { mkdirs(); File(this, "aapt2").writeText("ok") }
        File(sdkDir, "platforms/android-34").apply { mkdirs(); File(this, "android.jar").writeText("ok") }
        assertEquals(OnboardingAction.LaunchFirstAutoWarmupBuild, nextAction())

        // Step 8: Mark warmup triggered -> next app launch goes straight to AI Home Screen
        store.autoWarmupTriggeredOnce = true
        assertEquals(OnboardingAction.OpenAiHomeScreen, nextAction())
    }
}