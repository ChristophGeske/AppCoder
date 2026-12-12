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

package com.itsaky.androidide.dialogs.ai

import com.itsaky.androidide.services.DevBridgeReportReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppCoderSettingsStoreTest {

    private lateinit var store: AppCoderSettingsStore

    @Before
    fun setUp() {
        store = AppCoderSettingsStore(InMemorySharedPreferences())
    }

    @Test
    fun defaults_matchV2Constraints() {
        assertEquals(ExecutionMode.BROWSER_SUBSCRIPTION, store.executionMode)
        assertEquals(BatchSizePreset.ONE_SHOT, store.batchSizePreset)
        assertTrue(store.devBuildEnabled)
    }

    @Test
    fun externalChatHandoff_persistsAndConsumesOnce() {
        store.markExternalChatHandoff("Snake", AppCoderSettingsStore.VERSION_DRAFT)
        assertTrue(store.isAwaitingCodePaste("Snake", AppCoderSettingsStore.VERSION_DRAFT))
        assertEquals("Snake", store.consumePendingExternalChatReturnApp())
        assertNull(store.consumePendingExternalChatReturnApp())

        store.clearExternalChatHandoff("Snake", AppCoderSettingsStore.VERSION_DRAFT)
        assertFalse(store.isAwaitingCodePaste("Snake", AppCoderSettingsStore.VERSION_DRAFT))
    }

    @Test
    fun prepareForErrorFixPaste_archivesPreviousClearsActiveAndSetsFlags() {
        val ver = AppCoderSettingsStore.VERSION_TEMP_FAILED
        store.setVersionPastedResponse("Snake", ver, "old code")
        store.prepareForErrorFixPaste("Snake", ver)

        assertEquals("", store.getVersionState("Snake", ver).pastedResponse)
        assertEquals("old code", store.getPreviousPastedResponse("Snake", ver))
        assertTrue(store.isAwaitingErrorFix("Snake", ver))
        assertTrue(store.isAwaitingCodePaste("Snake", ver))
    }

    @Test
    fun tempFailedAndPromoteToVerified_migratesAndClearsTransientFlags() {
        store.setVersionDescription("Tetris", AppCoderSettingsStore.VERSION_DRAFT, "Build Tetris")
        store.markTempFailedVersion("Tetris", "Unresolved reference: score")

        assertTrue(store.hasTempFailedVersion("Tetris"))
        assertEquals(AppCoderSettingsStore.VERSION_TEMP_FAILED, store.getLastSelectedVersion("Tetris"))

        store.prepareForErrorFixPaste("Tetris", AppCoderSettingsStore.VERSION_TEMP_FAILED)
        store.setVersionPastedResponse("Tetris", AppCoderSettingsStore.VERSION_TEMP_FAILED, "fixed code")
        store.promoteDraftToVerifiedVersion("Tetris", "_v1")

        assertFalse(store.hasTempFailedVersion("Tetris"))
        assertEquals("_v1", store.getLastSelectedVersion("Tetris"))
        assertEquals("Build Tetris", store.getVersionState("Tetris", "_v1").description)
        assertEquals("fixed code", store.getVersionState("Tetris", "_v1").pastedResponse)
        assertFalse(store.isAwaitingErrorFix("Tetris", AppCoderSettingsStore.VERSION_TEMP_FAILED))
        assertFalse(store.isAwaitingCodePaste("Tetris", AppCoderSettingsStore.VERSION_TEMP_FAILED))
    }

    @Test
    fun batchState_roundTripsAndCapsOutputSize() {
        store.saveBatchState(
            "BigApp",
            AppCoderSettingsStore.VERSION_DRAFT,
            PersistedBatchState(1, 2, listOf("MainActivity.kt"), listOf("GameView.kt"), listOf("x".repeat(50_000)))
        )
        val loaded = store.getBatchState("BigApp", AppCoderSettingsStore.VERSION_DRAFT)
        assertNotNull(loaded)
        assertEquals(40_000, loaded!!.batchOutputs.first().length)
    }

    @Test
    fun devBridgeReceiver_sanitizesAndCapsOversizedPayloads() {
        assertEquals("MyApp", DevBridgeReportReceiver.sanitizeAppName("My/App\n"))
        val report = DevBridgeReportReceiver.formatCrashReport("MyApp", "S".repeat(10_000), "L".repeat(10_000))
        assertTrue(report.length < 6500)
        assertTrue(report.contains("=== CRASH STACK TRACE ==="))
        assertTrue(report.contains("=== RECENT LOGCAT ==="))
    }

    @Test
    fun cacheWarmupAndProjectSortOrder_persistCleanly() {
        assertFalse(store.gradleCacheWarmedUp)
        assertFalse(store.gradleCacheWarmupDismissed)
        assertEquals(ProjectSortOrder.LAST_MODIFIED, store.projectSortOrder)

        store.gradleCacheWarmedUp = true
        store.gradleCacheWarmupDismissed = true
        store.projectSortOrder = ProjectSortOrder.CREATED

        assertTrue(store.gradleCacheWarmedUp)
        assertTrue(store.gradleCacheWarmupDismissed)
        assertEquals(ProjectSortOrder.CREATED, store.projectSortOrder)
    }
}