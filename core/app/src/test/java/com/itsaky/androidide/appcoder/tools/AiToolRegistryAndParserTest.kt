package com.itsaky.androidide.appcoder.tools

import com.itsaky.androidide.dialogs.ai.BrowserAiBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolRegistryAndParserTest {

    @Test
    fun parseMarkerTools_supportsUnifiedToolSyntaxAndPreservesUrlQueryParams() {
        val reply = """
            ===APPCODER_START===
            ===TOOL: download_asset | target=app/src/main/res/drawable/banner.png | url=https://cdn.example.com/img?w=512&h=256===
            ===TOOL: request_user_assets | target=app/src/main/res/drawable | multiple=false | includeImages=true | prompt=Pick your logo===
            ===HAS_MORE: false===
            ===APPCODER_END===
        """.trimIndent()

        assertEquals(BrowserAiBridge.PastedContentKind.APP_CODE, BrowserAiBridge.detectPastedContentKind(reply))

        val result = BrowserAiBridge.parseBrowserResponse(reply)
        assertTrue(result is BrowserAiBridge.ParseResult.Success)
        val mods = (result as BrowserAiBridge.ParseResult.Success).modifications

        assertEquals(2, mods.toolCalls.size)
        assertEquals(1, mods.assetsToDownload.size)
        assertEquals("https://cdn.example.com/img?w=512&h=256", mods.assetsToDownload.first().url)

        assertNotNull(mods.requestUserAssets)
        assertFalse(mods.requestUserAssets!!.allowMultiple)
        assertTrue(mods.requestUserAssets!!.includeImagesForModel)
        assertEquals("Pick your logo", mods.requestUserAssets!!.prompt)
    }

    @Test
    fun promptRenderer_includesLocationsToolsAndToggleableAutoTestGuide() {
        val promptWithTests = BrowserAiBridge.buildBrowserPrompt(
            appName = "ScoreKeeper",
            appDescription = "Track scores",
            packageName = "com.example.scorekeeper",
            existingProjectDir = null,
            autoTestEnabled = true
        )
        assertTrue(promptWithTests.contains("AVAILABLE PROJECT LOCATIONS (RESOURCES):"))
        assertTrue(promptWithTests.contains("R.drawable.<name>"))
        assertTrue(promptWithTests.contains("R.raw.<name>"))
        assertTrue(promptWithTests.contains("===TOOL: download_asset"))
        assertTrue(promptWithTests.contains("AppLogicTest.kt"))

        // Pasting AppCoder's own prompt back must still be detected as OWN_PROMPT
        assertEquals(
            BrowserAiBridge.PastedContentKind.OWN_PROMPT,
            BrowserAiBridge.detectPastedContentKind(promptWithTests)
        )

        val promptWithoutTests = BrowserAiBridge.buildBrowserPrompt(
            appName = "ScoreKeeper",
            appDescription = "Track scores",
            packageName = "com.example.scorekeeper",
            existingProjectDir = null,
            autoTestEnabled = false
        )
        assertFalse(promptWithoutTests.contains("AppLogicTest.kt"))
    }
}