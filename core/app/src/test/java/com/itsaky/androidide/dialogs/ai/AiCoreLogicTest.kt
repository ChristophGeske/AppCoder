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

import com.itsaky.androidide.dialogs.AutoFixStateManager
import com.itsaky.androidide.dialogs.GeminiHelper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCoreLogicTest {

    @After
    fun tearDown() {
        AutoFixStateManager.disableAutoFixMode()
        AutoFixStateManager.activeProjectName = null
    }

    @Test
    fun extractTextFromApiResponse_skipsGeminiThoughtPartsAndExtractsJson() {
        val response = JSONObject(
            """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "thought": true, "text": "internal reasoning..." },
                      { "text": "```json\n{\"filesToWrite\":[],\"filesToDelete\":[],\"hasMore\":false,\"conclusion\":\"OK\"}\n```" }
                    ]
                  }
                }
              ]
            }
            """.trimIndent()
        )
        val extracted = AiPayloadHelper.extractTextFromApiResponse(response)
        assertTrue(extracted.startsWith("{") && extracted.endsWith("}"))
        assertTrue(extracted.contains("\"conclusion\":\"OK\""))
    }

    @Test
    fun extractTextFromApiResponse_handlesOpenAiAndAnthropicShapes() {
        val openAi = JSONObject(
            """
            {
              "choices": [
                { "message": { "content": "<think>hmm</think>{\"conclusion\":\"openai\"}" } }
              ]
            }
            """.trimIndent()
        )
        assertEquals("""{"conclusion":"openai"}""", AiPayloadHelper.extractTextFromApiResponse(openAi))

        val anthropic = JSONObject(
            """
            {
              "content": [
                { "type": "text", "text": "{\"conclusion\":\"claude\"}" }
              ]
            }
            """.trimIndent()
        )
        assertEquals("""{"conclusion":"claude"}""", AiPayloadHelper.extractTextFromApiResponse(anthropic))
    }

    @Test
    fun parseFileModificationsResponse_supportsSnakeCaseAndPatches() {
        val json = """
            {
              "data": {
                "files_to_write": [
                  {
                    "file_path": "app/src/main/MainActivity.kt",
                    "fileContent": "",
                    "patches": [
                      { "search": "val a = 1", "replace": "val a = 2" }
                    ]
                  }
                ],
                "files_to_delete": ["Old.kt"],
                "remaining_files": ["Next.kt"],
                "summary": "Patched MainActivity"
              }
            }
        """.trimIndent()

        val mods = AiPayloadHelper.parseFileModificationsResponse(json)
        assertNotNull(mods)
        assertEquals(1, mods!!.filesToPatch["app/src/main/MainActivity.kt"]?.size)
        assertTrue(mods.filesToWrite.isEmpty())
        assertEquals(listOf("Old.kt"), mods.filesToDelete)
        assertTrue(mods.hasMore)
        assertEquals(listOf("Next.kt"), mods.remainingFiles)
        assertEquals("Patched MainActivity", mods.conclusion)
    }

    @Test
    fun aiModelCatalog_routesProvidersAndNormalizesLegacyIds() {
        assertEquals(GeminiHelper.DEFAULT_GEMINI_MODEL, AiModelCatalog.normalizeModelId("gemini-2.5-pro"))
        assertEquals("gemini-3.6-flash", AiModelCatalog.normalizeModelId("gemini-3.7-flash"))
        assertEquals(
            GeminiHelper.PROVIDER_ANTHROPIC,
            AiModelCatalog.resolveProviderForModel("claude-3-7-sonnet-latest", GeminiHelper.PROVIDER_GOOGLE)
        )
        assertEquals(
            GeminiHelper.PROVIDER_GROQ,
            AiModelCatalog.resolveProviderForModel("deepseek-r1-distill-llama-70b", GeminiHelper.PROVIDER_GOOGLE)
        )
        assertTrue(AiModelCatalog.isLikelyFreeModel(GeminiHelper.PROVIDER_GOOGLE, "gemini-3.8-flash"))
        assertFalse(AiModelCatalog.isLikelyFreeModel(GeminiHelper.PROVIDER_GOOGLE, "gemini-4-argon"))
    }

    @Test
    fun autoFixStateManager_respectsMaxAttemptsAndProjectScoping() {
        AutoFixStateManager.enableAutoFixMode("   ")
        assertFalse(AutoFixStateManager.canAttemptAutoFix())

        AutoFixStateManager.enableAutoFixMode("Build Snake")
        AutoFixStateManager.activeProjectName = "Snake"

        assertTrue(AutoFixStateManager.isAutoFixActiveForProject("Snake_v2"))
        assertFalse(AutoFixStateManager.isAutoFixActiveForProject("Tetris"))

        repeat(AutoFixStateManager.MAX_GLOBAL_AUTO_FIX_ATTEMPTS) {
            assertTrue(AutoFixStateManager.canAttemptAutoFix())
            assertTrue(AutoFixStateManager.consumeAttempt())
        }
        assertFalse(AutoFixStateManager.canAttemptAutoFix())
        assertFalse(AutoFixStateManager.consumeAttempt())
    }
}