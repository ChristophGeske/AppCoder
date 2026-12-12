package com.itsaky.androidide.dialogs.ai

import java.io.File

data class ToolchainStatus(
    val hasJdk: Boolean,
    val hasAndroidHome: Boolean,
    val hasBuildTools: Boolean,
    val hasPlatforms: Boolean
) {
    val isComplete: Boolean
        get() = hasJdk && hasAndroidHome && hasBuildTools && hasPlatforms

    val missingComponents: List<String>
        get() = buildList {
            if (!hasJdk) add("JDK (Java 17)")
            if (!hasAndroidHome) add("Android SDK folder")
            if (!hasBuildTools) add("Android SDK Build-Tools")
            if (!hasPlatforms) add("Android SDK Platform (android.jar)")
        }
}

object OnboardingToolchainValidator {

    fun inspect(installedJdkCount: Int, androidHome: File?): ToolchainStatus {
        val hasJdk = installedJdkCount > 0
        val hasAndroidHome = androidHome != null && androidHome.isDirectory

        if (!hasAndroidHome) {
            return ToolchainStatus(
                hasJdk = hasJdk,
                hasAndroidHome = false,
                hasBuildTools = false,
                hasPlatforms = false
            )
        }

        val buildToolsDir = File(androidHome, "build-tools")
        val hasBuildTools = buildToolsDir.isDirectory && (
                buildToolsDir.listFiles { f ->
                    f.isDirectory && !f.listFiles().isNullOrEmpty()
                }?.isNotEmpty() == true
                )

        val platformsDir = File(androidHome, "platforms")
        val hasPlatforms = platformsDir.isDirectory && (
                platformsDir.listFiles { f ->
                    f.isDirectory && File(f, "android.jar").isFile
                }?.isNotEmpty() == true
                )

        return ToolchainStatus(
            hasJdk = hasJdk,
            hasAndroidHome = true,
            hasBuildTools = hasBuildTools,
            hasPlatforms = hasPlatforms
        )
    }
}

data class OnboardingFlowState(
    val isDeviceBlocked: Boolean = false,
    val isPromptCurrentlyOpen: Boolean = false,
    val isTerminalRunning: Boolean = false,
    val hasLaunchedNextScreen: Boolean = false,
    val userPausedRequiredPrompt: Boolean = false,
    val hasAutoLaunchedTerminal: Boolean = false,
    val permissionSnapshot: PermissionSnapshot,
    val dismissedOptionalPermissions: Set<String> = emptySet(),
    val toolchainStatus: ToolchainStatus,
    val hasPendingExternalChatReturn: Boolean = false,
    val shouldAutoStartWarmup: Boolean = false
)

sealed class OnboardingAction {
    data object Wait : OnboardingAction()
    data class PromptPermission(val step: StartupPermissionStep) : OnboardingAction()
    data object LaunchTerminalSetup : OnboardingAction()
    data class ShowIncompleteToolchainRetry(val missingComponents: List<String>) : OnboardingAction()
    data object OpenExternalChatReturn : OnboardingAction()
    data object LaunchFirstAutoWarmupBuild : OnboardingAction()
    data object OpenAiHomeScreen : OnboardingAction()
}

object OnboardingFlowCoordinator {

    fun shouldMarkPermissionsFlowCompleted(
        snapshot: PermissionSnapshot,
        dismissedOptionalPermissions: Set<String>
    ): Boolean {
        return snapshot.hasAllRequiredPermissions() &&
                StartupPermissionPlanner.nextStep(snapshot, dismissedOptionalPermissions) == null
    }

    fun decideNextAction(state: OnboardingFlowState): OnboardingAction {
        // Hard guard: never advance, start setup, or start building while a popup/settings screen or terminal is active
        if (state.isDeviceBlocked ||
            state.hasLaunchedNextScreen ||
            state.isTerminalRunning ||
            state.isPromptCurrentlyOpen
        ) {
            return OnboardingAction.Wait
        }

        // 1. Always finish permission prompts BEFORE setup or builds
        val nextPermission = StartupPermissionPlanner.nextStep(
            snapshot = state.permissionSnapshot,
            dismissedOptional = state.dismissedOptionalPermissions
        )
        if (nextPermission != null) {
            if (nextPermission.isRequired && state.userPausedRequiredPrompt) {
                return OnboardingAction.Wait
            }
            return OnboardingAction.PromptPermission(nextPermission)
        }

        // 2. Hard invariant: never launch setup or builds if any required permission is missing
        if (!state.permissionSnapshot.hasAllRequiredPermissions()) {
            return OnboardingAction.Wait
        }

        // 3. Verify complete toolchain (JDK + ANDROID_HOME + build-tools + platform)
        if (!state.toolchainStatus.isComplete) {
            return if (!state.hasAutoLaunchedTerminal) {
                OnboardingAction.LaunchTerminalSetup
            } else {
                OnboardingAction.ShowIncompleteToolchainRetry(state.toolchainStatus.missingComponents)
            }
        }

        // 4. Post-setup navigation
        if (state.hasPendingExternalChatReturn) {
            return OnboardingAction.OpenExternalChatReturn
        }
        if (state.shouldAutoStartWarmup) {
            return OnboardingAction.LaunchFirstAutoWarmupBuild
        }
        return OnboardingAction.OpenAiHomeScreen
    }
}