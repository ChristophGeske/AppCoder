package com.itsaky.androidide.dialogs.ai

import java.io.File

import java.util.Locale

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

    const val MIN_RECOMMENDED_FREE_BYTES: Long = 4L * 1024L * 1024L * 1024L // 4 GB
    private const val BYTES_PER_GB: Double = 1024.0 * 1024.0 * 1024.0

    fun formatIncompleteSetupMessage(
        missingComponents: List<String>,
        usableBytes: Long
    ): String {
        val missingList = missingComponents.joinToString("\n• ", prefix = "• ")
        val storageNote = if (usableBytes in 0L until MIN_RECOMMENDED_FREE_BYTES) {
            val freeGb = String.format(Locale.US, "%.1f", usableBytes / BYTES_PER_GB)
            "Low free storage detected ($freeGb GB available; at least 4 GB recommended). Free up space, ensure a stable Wi-Fi connection, keep the terminal screen open, and tap Retry Setup."
        } else {
            "Ensure a stable Wi-Fi connection, keep the terminal screen open until setup exits, and tap Retry Setup."
        }
        return "Some required Android build tools did not finish installing:\n\n$missingList\n\n$storageNote"
    }
}

data class OnboardingFlowState(
    val isDeviceBlocked: Boolean = false,
    val isPromptCurrentlyOpen: Boolean = false,
    val isTerminalRunning: Boolean = false,
    val isLoadingToolchain: Boolean = false,
    val hasLaunchedNextScreen: Boolean = false,
    val userPausedRequiredPrompt: Boolean = false,
    val hasAutoLaunchedTerminal: Boolean = false,
    val permissionSnapshot: PermissionSnapshot,
    val dismissedOptionalPermissions: Set<String> = emptySet(),
    val isPermissionsStepConfirmed: Boolean = false,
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
        isPermissionsStepConfirmed: Boolean
    ): Boolean {
        return snapshot.hasAllPermissionsIncludingOptional() ||
                (snapshot.hasAllRequiredPermissions() && isPermissionsStepConfirmed)
    }

    fun decideNextAction(state: OnboardingFlowState): OnboardingAction {
        if (state.isDeviceBlocked ||
            state.hasLaunchedNextScreen ||
            state.isTerminalRunning ||
            state.isLoadingToolchain ||
            state.isPromptCurrentlyOpen
        ) {
            return OnboardingAction.Wait
        }

        // 1. Never launch setup or builds if any required permission is missing
        if (!state.permissionSnapshot.hasAllRequiredPermissions()) {
            return OnboardingAction.Wait
        }

        // 2. Only auto-continue when ALL 3 permissions (including optional Notifications) are granted,
        //    OR when the user explicitly tapped the checkmark with the 2 required permissions granted.
        val canProceedPastPermissions =
            state.permissionSnapshot.hasAllPermissionsIncludingOptional() ||
                    state.isPermissionsStepConfirmed
        if (!canProceedPastPermissions) {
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