package com.itsaky.androidide.dialogs.ai

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppCoderPermissionFlowTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun nextStep_skipsDismissedOptionalButNeverSkipsUngrantedRequiredPermissions() {
        val ungranted = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = false,
            hasInstallUnknownApps = false,
            hasNotifications = false,
            hasOverlay = false
        )
        val dismissed = mutableSetOf<String>()

        // 1. Optional: Notifications -> can be dismissed
        assertEquals(StartupPermissionStep.NOTIFICATIONS, StartupPermissionPlanner.nextStep(ungranted, dismissed))
        dismissed.add(StartupPermissionStep.NOTIFICATIONS.id)

        // 2. Optional: Overlay -> can be dismissed
        assertEquals(StartupPermissionStep.OVERLAY, StartupPermissionPlanner.nextStep(ungranted, dismissed))
        dismissed.add(StartupPermissionStep.OVERLAY.id)

        // 3. Required: Install APKs -> MUST still be requested even if passed in dismissed
        dismissed.add(StartupPermissionStep.INSTALL_APKS.id)
        assertEquals(StartupPermissionStep.INSTALL_APKS, StartupPermissionPlanner.nextStep(ungranted, dismissed))

        // 4. Once Install APKs is granted, Storage is required and MUST NOT be skipped
        val withInstall = ungranted.copy(hasInstallUnknownApps = true)
        dismissed.add(StartupPermissionStep.STORAGE.id)
        assertEquals(StartupPermissionStep.STORAGE, StartupPermissionPlanner.nextStep(withInstall, dismissed))

        // 5. Once Storage is granted too, permission flow completes cleanly
        val allRequiredGranted = withInstall.copy(hasStorage = true)
        assertNull(StartupPermissionPlanner.nextStep(allRequiredGranted, dismissed))
        assertTrue(allRequiredGranted.hasAllRequiredPermissions())
    }

    @Test
    fun nextStep_skipsAlreadyGrantedAndNotificationsBelowAndroid13() {
        val snapshot = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.S, // Android 12 (no POST_NOTIFICATIONS runtime permission)
            hasStorage = true,
            hasInstallUnknownApps = false,
            hasNotifications = false,
            hasOverlay = false
        )

        val first = StartupPermissionPlanner.nextStep(snapshot, emptySet())
        assertEquals(StartupPermissionStep.OVERLAY, first)

        val second = StartupPermissionPlanner.nextStep(snapshot, setOf(StartupPermissionStep.OVERLAY.id))
        assertEquals(StartupPermissionStep.INSTALL_APKS, second)
    }

    @Test
    fun shouldAutoStartWarmup_triggersOnceForFreshInstallAndSkipsExistingUsers() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        val emptyProjectsDir = tempFolder.newFolder("fresh_projects")

        // Blocked if storage permission was not granted
        assertFalse(GradleCacheWarmupLauncher.shouldAutoStartWarmup(store, emptyProjectsDir, hasStoragePermission = false))

        // Allowed for a brand-new user with storage granted
        assertTrue(GradleCacheWarmupLauncher.shouldAutoStartWarmup(store, emptyProjectsDir, hasStoragePermission = true))

        // Once triggered once, must never auto-loop again
        store.autoWarmupTriggeredOnce = true
        assertFalse(GradleCacheWarmupLauncher.shouldAutoStartWarmup(store, emptyProjectsDir, hasStoragePermission = true))

        // Existing user with projects on disk must be marked warmed up and never auto-triggered
        val existingStore = AppCoderSettingsStore(InMemorySharedPreferences())
        val existingProjectsDir = tempFolder.newFolder("existing_projects")
        File(existingProjectsDir, "MyTetris").mkdirs()

        assertFalse(GradleCacheWarmupLauncher.shouldAutoStartWarmup(existingStore, existingProjectsDir, hasStoragePermission = true))
        assertTrue(existingStore.gradleCacheWarmedUp)
    }
}