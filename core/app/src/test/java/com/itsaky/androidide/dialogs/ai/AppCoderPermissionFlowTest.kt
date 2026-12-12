package com.itsaky.androidide.dialogs.ai

import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCoderPermissionFlowTest {

    @Test
    fun permissionSnapshot_distinguishesRequiredFromOptionalPermissions() {
        val requiredOnly = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = true,
            hasInstallUnknownApps = true,
            hasNotifications = false
        )
        assertTrue(requiredOnly.hasAllRequiredPermissions())
        assertFalse(requiredOnly.hasAllPermissionsIncludingOptional())

        val allGranted = requiredOnly.copy(hasNotifications = true)
        assertTrue(allGranted.hasAllRequiredPermissions())
        assertTrue(allGranted.hasAllPermissionsIncludingOptional())
    }

    @Test
    fun planner_doesNotTriggerUnsolicitedStartupPopups() {
        val ungranted = PermissionSnapshot(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            hasStorage = false,
            hasInstallUnknownApps = false,
            hasNotifications = false
        )
        assertNull(StartupPermissionPlanner.nextStep(ungranted, emptySet()))
    }
}