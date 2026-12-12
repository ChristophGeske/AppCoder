/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.itsaky.androidide.dialogs

import com.itsaky.androidide.dialogs.ai.ApkShareHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppVersionStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeWorkbench(baseDir: File, name: String, appId: String = "com.example.game"): File {
        val dir = File(baseDir, name).apply { mkdirs() }
        File(dir, "app/build.gradle.kts").apply {
            parentFile?.mkdirs()
            writeText("android { defaultConfig { applicationId = \"$appId\" } }")
        }
        File(dir, "app/src/main/Main.kt").apply {
            parentFile?.mkdirs()
            writeText("class Main")
        }
        File(dir, "build/output.apk").apply {
            parentFile?.mkdirs()
            writeText("skip-me")
        }
        return dir
    }

    @Test
    fun findVersions_sortsNumericallyAndSupportsBranches() {
        val base = tempFolder.newFolder("projects")
        listOf("Game_v10", "Game_v2", "Game_v1.2", "Game_v1", "Game_v1.1", "Other_v1").forEach {
            File(base, it).mkdirs()
        }

        val versions = AppVersionStore.findVersions(base, "Game")
        assertEquals(listOf("1", "1.1", "1.2", "2", "10"), versions)
    }

    @Test
    fun createSnapshot_linearAndBranched_skipsBuildDirsAndCleansMarkers() {
        val base = tempFolder.newFolder("projects_snap")
        val wb = makeWorkbench(base, "Snake")
        AppVersionStore.markUnverified(wb)

        // Linear _v1
        val v1 = AppVersionStore.commitVerifiedVersion(wb)
        assertEquals("Snake_v1", v1.name)
        assertTrue(File(v1, "app/src/main/Main.kt").exists())
        assertFalse(File(v1, "build/output.apk").exists())
        assertFalse(File(v1, AppVersionStore.UNVERIFIED_FILE).exists())
        assertEquals(AppVersionStore.WorkbenchState.CLEAN, AppVersionStore.workbenchState(wb))

        // Linear _v2
        val v2 = AppVersionStore.createSnapshot(wb)
        assertEquals("Snake_v2", v2.name)

        // Branch from _v1 -> _v1.1, then _v1.2
        File(wb, AppVersionStore.VERSION_SOURCE_FILE).writeText("Snake_v1")
        val v11 = AppVersionStore.createSnapshot(wb)
        assertEquals("Snake_v1.1", v11.name)
        assertFalse(File(wb, AppVersionStore.VERSION_SOURCE_FILE).exists())

        File(wb, AppVersionStore.VERSION_SOURCE_FILE).writeText("_v1")
        val v12 = AppVersionStore.createSnapshot(wb)
        assertEquals("Snake_v1.2", v12.name)
    }

    @Test
    fun workbenchState_detectsPreviousSessionToken() {
        val base = tempFolder.newFolder("projects_session")
        val wb = makeWorkbench(base, "Calc")

        assertEquals(AppVersionStore.WorkbenchState.CLEAN, AppVersionStore.workbenchState(wb))

        AppVersionStore.markUnverified(wb)
        assertEquals(AppVersionStore.WorkbenchState.UNVERIFIED_THIS_SESSION, AppVersionStore.workbenchState(wb))

        File(wb, AppVersionStore.UNVERIFIED_FILE).writeText("dead-process-uuid")
        assertEquals(AppVersionStore.WorkbenchState.UNVERIFIED_PREVIOUS_SESSION, AppVersionStore.workbenchState(wb))
    }

    @Test
    fun onInstallSucceeded_commitsOnlyMatchingPackageWithUnverifiedChanges() {
        val base = tempFolder.newFolder("projects_install")
        val wb = makeWorkbench(base, "Tetris", appId = "com.example.tetris")
        AppVersionStore.markUnverified(wb)
        AppVersionStore.registerPendingBuild(wb)

        // Wrong package must be ignored
        assertNull(AppVersionStore.onInstallSucceeded("com.other.app"))
        assertTrue(File(wb, AppVersionStore.UNVERIFIED_FILE).exists())

        // Matching package commits _v1
        val committed = AppVersionStore.onInstallSucceeded("com.example.tetris")
        assertNotNull(committed)
        assertEquals("Tetris_v1", committed!!.name)

        // Second install without edits must not create _v2
        AppVersionStore.registerPendingBuild(wb)
        assertNull(AppVersionStore.onInstallSucceeded("com.example.tetris"))
    }

    @Test
    fun apkShareHelper_cachesAndRetrievesCleanApkOnlyForVerifiedVersions() {
        val base = tempFolder.newFolder("projects_apk")
        val v1Dir = File(base, "Snake_v1").apply { mkdirs() }
        val builtApk = File(tempFolder.root, "app-debug.apk").apply { writeBytes(ByteArray(2048) { 1 }) }

        val cached = ApkShareHelper.cacheShareableApk(builtApk, base, "Snake", "_v1")
        assertTrue(cached.absolutePath.startsWith(v1Dir.absolutePath))
        assertEquals(cached, ApkShareHelper.getCachedShareableApk(base, "Snake", "_v1"))

        // Non-verified slots must never return cached APKs
        assertNull(ApkShareHelper.getCachedShareableApk(base, "Snake", "_temp_failed"))
    }
}