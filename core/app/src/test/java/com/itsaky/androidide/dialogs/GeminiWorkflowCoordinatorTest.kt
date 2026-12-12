package com.itsaky.androidide.dialogs

import android.content.Context
import com.itsaky.androidide.dialogs.ai.BatchSizePreset
import com.itsaky.androidide.services.AiForegroundService
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit4.MockKRule
import io.mockk.justRun
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.SocketTimeoutException

class GeminiWorkflowCoordinatorTest {

    @get:Rule
    val mockkRule = MockKRule(this)

    @get:Rule
    val tempFolder = TemporaryFolder()

    @MockK
    private lateinit var mockGeminiHelper: GeminiHelper

    @MockK(relaxUnitFun = true)
    private lateinit var mockBridge: ViewModelFileEditorBridge

    @MockK
    private lateinit var mockContext: Context

    private lateinit var projectDir: File
    private lateinit var coordinator: GeminiWorkflowCoordinator
    private var steppedDownPreset: BatchSizePreset? = null

    @Before
    fun setUp() {
        mockkObject(AiForegroundService.Companion)
        justRun { AiForegroundService.start(any(), any()) }
        justRun { AiForegroundService.stop(any()) }

        projectDir = tempFolder.newFolder("TestApp")
        File(projectDir, "app/src/main/java/com/example/MainActivity.kt").apply {
            parentFile?.mkdirs()
            writeText("package com.example\nclass MainActivity")
        }

        every { mockGeminiHelper.currentProvider } returns GeminiHelper.PROVIDER_GOOGLE
        every { mockGeminiHelper.currentModelIdentifier } returns GeminiHelper.DEFAULT_GEMINI_MODEL
        every { mockGeminiHelper.getFileModificationsSchema() } returns """{"type":"object"}"""
        every { mockBridge.getContextBridge() } returns mockContext
        every { mockBridge.currentProjectDirBridge = any() } returns Unit
        every { mockBridge.currentProjectDirBridge } returns projectDir

        val uiBlock = slot<() -> Unit>()
        every { mockBridge.runOnUiThreadBridge(capture(uiBlock)) } answers {
            uiBlock.captured.invoke()
        }

        steppedDownPreset = null
        coordinator = GeminiWorkflowCoordinator(
            geminiHelper = mockGeminiHelper,
            directLogAppender = { },
            bridge = mockBridge,
            batchPresetProvider = { BatchSizePreset.ONE_SHOT },
            onBatchPresetSteppedDown = { steppedDownPreset = it }
        )
    }

    @After
    fun tearDown() {
        unmockkObject(AiForegroundService.Companion)
    }

    @Test
    fun `startModificationFlow scans existing files and requests Batch 1 code modifications`() {
        justRun {
            mockGeminiHelper.sendApiRequest(
                contents = any(),
                callback = any(),
                modelIdentifierOverride = isNull(),
                responseSchemaJson = any(),
                responseMimeTypeOverride = any(),
                onErrorOverride = any()
            )
        }

        coordinator.startModificationFlow("TestApp", "Add a button", projectDir)

        verify {
            AiForegroundService.start(mockContext, any())
            mockBridge.updateStateBridge(AiWorkflowState.GENERATING_CODE)
            mockGeminiHelper.sendApiRequest(
                contents = any(),
                callback = any(),
                modelIdentifierOverride = isNull(),
                responseSchemaJson = """{"type":"object"}""",
                responseMimeTypeOverride = "application/json",
                onErrorOverride = any()
            )
        }
    }

    @Test
    fun `startModificationFlow steps down batch preset from ONE_SHOT to LARGE on timeout`() {
        val errorSlot = slot<(String, Exception?) -> Unit>()
        var callCount = 0
        every {
            mockGeminiHelper.sendApiRequest(
                contents = any(),
                callback = any(),
                modelIdentifierOverride = isNull(),
                responseSchemaJson = any(),
                responseMimeTypeOverride = any(),
                onErrorOverride = capture(errorSlot)
            )
        } answers {
            callCount++
            if (callCount == 1) {
                errorSlot.captured.invoke("API Network Error: timeout", SocketTimeoutException("read timed out"))
            }
        }

        coordinator.startModificationFlow("TestApp", "Build Tetris", projectDir)

        assertEquals(BatchSizePreset.LARGE, steppedDownPreset)
        assertEquals(2, callCount)
    }
}