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
    fun twoRequiredGrantedWithoutOptional_waitsUntilAllThreeGrantedOrCheckmarkPressed() {
        val twoOfThree = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = true,
            hasInstallUnknownApps = true,
            hasNotifications = false
        )

        // First 2 granted, optional Notifications NOT granted, checkmark NOT pressed -> MUST Wait!
        assertEquals(
            OnboardingAction.Wait,
            OnboardingFlowCoordinator.decideNextAction(
                OnboardingFlowState(
                    permissionSnapshot = twoOfThree,
                    isPermissionsStepConfirmed = false,
                    toolchainStatus = emptyToolchain()
                )
            )
        )

        // Pressing checkmark with first 2 granted -> launches Terminal setup
        assertEquals(
            OnboardingAction.LaunchTerminalSetup,
            OnboardingFlowCoordinator.decideNextAction(
                OnboardingFlowState(
                    permissionSnapshot = twoOfThree,
                    isPermissionsStepConfirmed = true,
                    toolchainStatus = emptyToolchain()
                )
            )
        )

        // Granting the 3rd optional permission -> auto-continues without needing checkmark
        val allThree = twoOfThree.copy(hasNotifications = true)
        assertEquals(
            OnboardingAction.LaunchTerminalSetup,
            OnboardingFlowCoordinator.decideNextAction(
                OnboardingFlowState(
                    permissionSnapshot = allThree,
                    isPermissionsStepConfirmed = false,
                    toolchainStatus = emptyToolchain()
                )
            )
        )
    }

    @Test
    fun ungrantedRequiredPermissions_neverAdvanceEvenIfCheckmarkPressed() {
        val missingStorage = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = false,
            hasInstallUnknownApps = true,
            hasNotifications = true
        )

        assertEquals(
            OnboardingAction.Wait,
            OnboardingFlowCoordinator.decideNextAction(
                OnboardingFlowState(
                    permissionSnapshot = missingStorage,
                    isPermissionsStepConfirmed = true,
                    toolchainStatus = fullToolchain(),
                    shouldAutoStartWarmup = true
                )
            )
        )

        assertFalse(
            OnboardingFlowCoordinator.shouldMarkPermissionsFlowCompleted(
                snapshot = missingStorage,
                isPermissionsStepConfirmed = true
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
                    toolchainStatus = toolchain,
                    shouldAutoStartWarmup = GradleCacheWarmupLauncher.shouldAutoStartWarmup(
                        settings = store,
                        projectsBaseDir = projectsDir,
                        hasStoragePermission = snapshot.hasStorage
                    )
                )
            )
        }

        // Step 1: 0/3 -> Wait; 1/3 -> Wait; 2/3 (Storage + Install only) -> STILL Wait for #3 or checkmark
        assertEquals(OnboardingAction.Wait, nextAction())
        snapshot = snapshot.copy(hasInstallUnknownApps = true)
        assertEquals(OnboardingAction.Wait, nextAction())
        snapshot = snapshot.copy(hasStorage = true)
        assertEquals(OnboardingAction.Wait, nextAction())

        // Step 2: User taps Grant #3 (Notifications) -> all 3 granted -> immediately launches Terminal setup
        snapshot = snapshot.copy(hasNotifications = true)
        assertEquals(OnboardingAction.LaunchTerminalSetup, nextAction())

        // Step 3: Terminal running -> MUST Wait
        hasAutoLaunchedTerminal = true
        assertEquals(OnboardingAction.Wait, nextAction(isTerminalRunning = true))

        // Step 4: Terminal finishes with partial SDK (JDK only, no build-tools/platforms) -> Retry dialog, NOT warmup
        jdkCount = 1
        assertTrue(nextAction() is OnboardingAction.ShowIncompleteToolchainRetry)

        // Step 5: Retry succeeds and installs build-tools + platforms -> launches First Auto Warmup Build
        File(sdkDir, "build-tools/34.0.4").apply { mkdirs(); File(this, "aapt2").writeText("ok") }
        File(sdkDir, "platforms/android-34").apply { mkdirs(); File(this, "android.jar").writeText("ok") }
        assertEquals(OnboardingAction.LaunchFirstAutoWarmupBuild, nextAction())

        // Step 6: Mark warmup triggered -> next app launch goes straight to AI Home Screen
        store.autoWarmupTriggeredOnce = true
        assertEquals(OnboardingAction.OpenAiHomeScreen, nextAction())
    }

    @Test
    fun reloadingToolchainAfterTerminalReturn_waitsInsteadOfShowingFalseRetryPopup() {
        val granted = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = true,
            hasInstallUnknownApps = true,
            hasNotifications = true,
            hasOverlay = true
        )

        // Simulates onResume() firing right after TerminalActivity returns while reloadJdkDistInfo() is still scanning disk
        val actionWhileReloading = OnboardingFlowCoordinator.decideNextAction(
            OnboardingFlowState(
                isTerminalRunning = false,
                isLoadingToolchain = true,
                hasAutoLaunchedTerminal = true,
                permissionSnapshot = granted,
                toolchainStatus = emptyToolchain(),
                shouldAutoStartWarmup = true
            )
        )
        assertEquals(OnboardingAction.Wait, actionWhileReloading)

        // Once reload finishes with complete toolchain, proceeds straight to warmup without any false retry popup
        val actionAfterReload = OnboardingFlowCoordinator.decideNextAction(
            OnboardingFlowState(
                isTerminalRunning = false,
                isLoadingToolchain = false,
                hasAutoLaunchedTerminal = true,
                permissionSnapshot = granted,
                toolchainStatus = fullToolchain(),
                shouldAutoStartWarmup = true
            )
        )
        assertEquals(OnboardingAction.LaunchFirstAutoWarmupBuild, actionAfterReload)
    }

    @Test
    fun formatIncompleteSetupMessage_onlyMentionsStorageWhenFreeSpaceIsLow() {
        val lowSpaceMsg = OnboardingToolchainValidator.formatIncompleteSetupMessage(
            missingComponents = listOf("Android SDK Build-Tools"),
            usableBytes = 1_500_000_000L
        )
        assertTrue(lowSpaceMsg.contains("Low free storage detected"))

        val plentySpaceMsg = OnboardingToolchainValidator.formatIncompleteSetupMessage(
            missingComponents = listOf("Android SDK Build-Tools"),
            usableBytes = 10L * 1024L * 1024L * 1024L
        )
        assertFalse(plentySpaceMsg.contains("Low free storage"))
    }
}