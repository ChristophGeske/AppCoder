
package com.itsaky.androidide.dialogs.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BrowserAiBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectPastedContentKind_blocksOwnPrompt() {
        val prompt = BrowserAiBridge.buildBrowserPrompt(
            appName = "SnakeGame",
            appDescription = "Build a snake game",
            packageName = "com.example.snakegame",
            existingProjectDir = null,
            batchPreset = BatchSizePreset.ONE_SHOT
        )
        assertEquals(
            BrowserAiBridge.PastedContentKind.OWN_PROMPT,
            BrowserAiBridge.detectPastedContentKind(prompt)
        )
    }

    @Test
    fun detectPastedContentKind_skipsPromptTemplateAndDetectsRealErrorFixInFullChatCopy() {
        val fullChat = """
            ${BrowserAiBridge.buildThreadErrorFixPrompt("Snake", "com.example.snake", "Unresolved reference: foo")}

            Sure! Here is the fixed file:
            ```text
            ===APPCODER_START===
            ===TYPE: ERROR_FIX===
            ===FILE: app/src/main/java/com/example/snake/MainActivity.kt===
            package com.example.snake
            class MainActivity
            ===END_FILE===
            ===HAS_MORE: false===
            ===REMAINING_FILES: ===
            ===CONCLUSION===
            Fixed the unresolved reference.
            ===END_CONCLUSION===
            ===APPCODER_END===
            ```
        """.trimIndent()

        assertEquals(
            BrowserAiBridge.PastedContentKind.ERROR_FIX,
            BrowserAiBridge.detectPastedContentKind(fullChat)
        )

        val result = BrowserAiBridge.parseBrowserResponse(fullChat, BatchSizePreset.ONE_SHOT)
        assertTrue(result is BrowserAiBridge.ParseResult.Success)
        val mods = (result as BrowserAiBridge.ParseResult.Success).modifications
        assertEquals(1, mods.filesToWrite.size)
        assertTrue(mods.filesToWrite.containsKey("app/src/main/java/com/example/snake/MainActivity.kt"))
        assertEquals("Fixed the unresolved reference.", mods.conclusion)
    }

    @Test
    fun detectPastedContentKind_detectsCompilerErrorsAndCrashTraces() {
        assertEquals(
            BrowserAiBridge.PastedContentKind.COMPILER_ERROR,
            BrowserAiBridge.detectPastedContentKind("e: file:///src/MainActivity.kt:12:5 Unresolved reference: binding")
        )
        assertEquals(
            BrowserAiBridge.PastedContentKind.COMPILER_ERROR,
            BrowserAiBridge.detectPastedContentKind("FAILURE: Build failed with an exception.")
        )
        assertEquals(
            BrowserAiBridge.PastedContentKind.COMPILER_ERROR,
            BrowserAiBridge.detectPastedContentKind("=== CRASH STACK TRACE ===\njava.lang.NullPointerException")
        )
    }

    @Test
    fun parseBrowserResponse_parsesFilesPatchesDeletesAndMultiBatch() {
        val raw = """
            ===APPCODER_START===
            ===TYPE: APP_CODE===
            ===FILE: app/src/main/java/com/example/demo/MainActivity.kt===
            ```kotlin
            package com.example.demo
            class MainActivity
            ```
            ===END_FILE===
            ===PATCH: app/src/main/res/values/strings.xml===
            ===SEARCH===
            <string name="app_name">Old</string>
            ===REPLACE===
            <string name="app_name">New</string>
            ===END_REPLACE===
            ===END_PATCH===
            ===DELETE: app/src/main/java/com/example/demo/Unused.kt===
            ===HAS_MORE: true===
            ===REMAINING_FILES: app/src/main/res/layout/activity_main.xml, app/src/main/java/com/example/demo/GameView.kt===
            ===CONCLUSION===
            Added MainActivity and updated strings.
            ===END_CONCLUSION===
            ===APPCODER_END===
        """.trimIndent()

        val result = BrowserAiBridge.parseBrowserResponse(raw, BatchSizePreset.MEDIUM)
        assertTrue(result is BrowserAiBridge.ParseResult.Success)
        val mods = (result as BrowserAiBridge.ParseResult.Success).modifications

        assertEquals(
            "package com.example.demo\nclass MainActivity",
            mods.filesToWrite["app/src/main/java/com/example/demo/MainActivity.kt"]
        )
        assertEquals(1, mods.filesToPatch["app/src/main/res/values/strings.xml"]?.size)
        assertEquals(listOf("app/src/main/java/com/example/demo/Unused.kt"), mods.filesToDelete)
        assertTrue(mods.hasMore)
        assertEquals(
            listOf(
                "app/src/main/res/layout/activity_main.xml",
                "app/src/main/java/com/example/demo/GameView.kt"
            ),
            mods.remainingFiles
        )
    }

    @Test
    fun parseBrowserResponse_detectsCutOffMidFile() {
        val truncated = """
            ===APPCODER_START===
            ===FILE: app/src/main/java/com/example/demo/MainActivity.kt===
            package com.example.demo
            class MainActivity {
                fun incomplete() {
        """.trimIndent()

        val result = BrowserAiBridge.parseBrowserResponse(truncated, BatchSizePreset.ONE_SHOT)
        assertTrue(result is BrowserAiBridge.ParseResult.Failure)
        assertEquals("Output Was Cut Off Mid-File", (result as BrowserAiBridge.ParseResult.Failure).userTitle)
    }

    @Test
    fun parseBrowserResponse_rejectsPastedOwnPrompt() {
        val ownPrompt = BrowserAiBridge.buildBrowserPrompt(
            appName = "Test",
            appDescription = "Demo",
            packageName = "com.example.test",
            existingProjectDir = null
        )
        val result = BrowserAiBridge.parseBrowserResponse(ownPrompt)
        assertTrue(result is BrowserAiBridge.ParseResult.Failure)
        assertEquals("You Pasted AppCoder's Own Prompt", (result as BrowserAiBridge.ParseResult.Failure).userTitle)
    }

    @Test
    fun parseBrowserResponse_supportsHtmlEscapedLegacyMarkers() {
        val htmlEscaped = """
            &lt;&lt;&lt;APPCODER_START&gt;&gt;&gt;
            &lt;&lt;&lt;FILE: app/src/main/res/values/strings.xml&gt;&gt;&gt;
            <resources><string name="app_name">Test</string></resources>
            &lt;&lt;&lt;END_FILE&gt;&gt;&gt;
            &lt;&lt;&lt;HAS_MORE: false&gt;&gt;&gt;
            &lt;&lt;&lt;APPCODER_END&gt;&gt;&gt;
        """.trimIndent()

        val result = BrowserAiBridge.parseBrowserResponse(htmlEscaped)
        assertTrue(result is BrowserAiBridge.ParseResult.Success)
        val mods = (result as BrowserAiBridge.ParseResult.Success).modifications
        assertTrue(mods.filesToWrite.containsKey("app/src/main/res/values/strings.xml"))
    }

    @Test
    fun parseBrowserResponse_parsesJsonFallbackWithThinkTagsAndMarkdownFence() {
        val jsonReply = """
            <think>Planning the Kotlin code...</think>
            ```json
            {
              "filesToWrite": [
                {
                  "filePath": "app/src/main/java/com/example/demo/MainActivity.kt",
                  "fileContent": "package com.example.demo\nclass MainActivity"
                }
              ],
              "filesToDelete": [],
              "hasMore": false,
              "remainingFiles": [],
              "conclusion": "Done"
            }
            ```
        """.trimIndent()

        val result = BrowserAiBridge.parseBrowserResponse(jsonReply)
        assertTrue(result is BrowserAiBridge.ParseResult.Success)
        val mods = (result as BrowserAiBridge.ParseResult.Success).modifications
        assertEquals("Done", mods.conclusion)
        assertFalse(mods.hasMore)
    }

    @Test
    fun sanitizePackageName_fixesLeadingDigitsAndInvalidChars() {
        assertEquals("com.example.app123game", BrowserAiBridge.sanitizePackageName("com.example.123-game!", "123"))
        assertEquals("com.example.app99bottles", BrowserAiBridge.sanitizePackageName("invalid", "99 Bottles!"))
    }

    @Test
    fun ensureAndroid14LogSenderPermissions_isIdempotent() {
        val projectDir = tempFolder.newFolder("PermApp")
        val manifest = File(projectDir, "app/src/main/AndroidManifest.xml").apply {
            parentFile?.mkdirs()
            writeText(
                """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <application android:label="PermApp" />
                </manifest>
                """.trimIndent()
            )
        }

        BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)
        val afterFirst = manifest.readText()
        assertTrue(afterFirst.contains("android.permission.FOREGROUND_SERVICE"))
        assertTrue(afterFirst.contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC"))

        BrowserAiBridge.ensureAndroid14LogSenderPermissions(projectDir)
        val afterSecond = manifest.readText()
        assertEquals(afterFirst, afterSecond)
    }

    @Test
    fun buildBrowserPrompt_enforcesSdk34AndDevBridgeRules() {
        val prompt = BrowserAiBridge.buildBrowserPrompt(
            appName = "Tetris",
            appDescription = "Simple Tetris",
            packageName = "com.example.tetris",
            existingProjectDir = null,
            batchPreset = BatchSizePreset.ONE_SHOT
        )
        assertTrue(prompt.contains("compileSdk 34"))
        assertTrue(prompt.contains("NEVER set compileSdk above 34"))
        assertTrue(prompt.contains("AppCoderDevBridge.kt"))
        assertTrue(prompt.contains("ONE-SHOT MODE"))
    }
}