package com.itsaky.androidide.dialogs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ProjectFileUtilsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        ProjectFileUtils.isDevBuildEnabled = true
    }

    private fun createSampleProject(name: String = "DemoApp", pkg: String = "com.example.demo"): File {
        val root = tempFolder.newFolder(name)
        File(root, "app/build.gradle.kts").apply {
            parentFile?.mkdirs()
            writeText("android { namespace = \"$pkg\" }")
        }
        File(root, "app/src/main/AndroidManifest.xml").apply {
            parentFile?.mkdirs()
            writeText(
                """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <application android:label="$name">
                    </application>
                </manifest>
                """.trimIndent()
            )
        }
        File(root, "app/src/main/java/${pkg.replace('.', '/')}/MainActivity.kt").apply {
            parentFile?.mkdirs()
            writeText(
                """
                package $pkg

                class MainActivity {
                    fun greet(): String {
                        return "Hello"
                    }
                }
                """.trimIndent()
            )
        }
        return root
    }

    @Test
    fun `scanProjectFiles correctly finds code files and ignores build directories`() {
        val projectRoot = tempFolder.newFolder("ScanLegacy")

        val srcMain = File(projectRoot, "app/src/main/java").apply { mkdirs() }
        File(srcMain, "MainActivity.kt").writeText("package com.example")

        val buildDir = File(projectRoot, "app/build/generated").apply { mkdirs() }
        File(buildDir, "Generated.kt").writeText("package com.generated")

        File(srcMain, "image.png").createNewFile()

        val scannedFiles = ProjectFileUtils.scanProjectFiles(projectRoot)

        assertEquals(1, scannedFiles.size)
        assertTrue(scannedFiles.contains("app/src/main/java/MainActivity.kt"))
        assertFalse(scannedFiles.contains("app/build/generated/Generated.kt"))
    }

    @Test
    fun `processFileChangesAndDeletions correctly writes and deletes files`() {
        val projectRoot = tempFolder.newFolder("WriteDeleteLegacy")
        val fileToWrite = "app/src/main/res/values/strings.xml"
        val fileToDelete = "app/src/main/java/OldActivity.kt"

        val oldFile = File(projectRoot, fileToDelete).apply { parentFile?.mkdirs(); createNewFile() }
        assertTrue(oldFile.exists())

        var successWrites = 0
        var successDeletes = 0

        ProjectFileUtils.processFileChangesAndDeletions(
            projectDir = projectRoot,
            filesToWrite = mapOf(fileToWrite to "<resources></resources>"),
            filesToDelete = listOf(fileToDelete),
            logAppender = {},
            onComplete = { writeSuccessCount, _, deleteSuccessCount, _ ->
                successWrites = writeSuccessCount
                successDeletes = deleteSuccessCount
            }
        )

        val newFile = File(projectRoot, fileToWrite)
        assertTrue(newFile.exists())
        assertEquals("<resources></resources>", newFile.readText())
        assertFalse(oldFile.exists())
        assertEquals(1, successWrites)
        assertEquals(1, successDeletes)
    }

    @Test
    fun `scanProjectFiles skips DevBridge metadata binaries and oversized files`() {
        val root = createSampleProject()
        File(root, "app/build/outputs/app.apk").apply { parentFile?.mkdirs(); writeText("bin") }
        File(root, ".gradle/cache.kts").apply { parentFile?.mkdirs(); writeText("cache") }
        File(root, ".appcoder/meta.json").apply { parentFile?.mkdirs(); writeText("{}") }
        File(root, ".version_source").writeText("DemoApp_v1")
        File(root, "local.properties").writeText("sdk.dir=/tmp")
        File(root, "app/src/main/java/com/example/demo/AppCoderDevBridge.kt").writeText("bridge")
        File(root, "app/src/main/java/com/example/demo/Huge.kt").writeText("a".repeat(101 * 1024))

        val scanned = ProjectFileUtils.scanProjectFiles(root)
        assertTrue(scanned.contains("app/build.gradle.kts"))
        assertTrue(scanned.contains("app/src/main/AndroidManifest.xml"))
        assertTrue(scanned.contains("app/src/main/java/com/example/demo/MainActivity.kt"))
        assertFalse(scanned.any { it.contains("AppCoderDevBridge.kt") })
        assertFalse(scanned.any { it.contains("Huge.kt") })
        assertFalse(scanned.any { it.contains("build/") || it.contains(".gradle/") || it.contains(".appcoder/") })
        assertFalse(scanned.contains("local.properties"))
        assertFalse(scanned.contains(".version_source"))
    }

    @Test
    fun `processFileChangesAndDeletions applies fuzzy indentation patches`() {
        val root = createSampleProject()
        val mainRel = "app/src/main/java/com/example/demo/MainActivity.kt"
        ProjectFileUtils.isDevBuildEnabled = false
        var stats = intArrayOf(0, 0, 0, 0)

        ProjectFileUtils.processFileChangesAndDeletions(
            projectDir = root,
            filesToWrite = emptyMap(),
            filesToPatch = mapOf(
                mainRel to listOf(
                    AiCodePatch(
                        search = "fun greet(): String {\nreturn \"Hello\"\n}",
                        replace = "    fun greet(): String {\n        return \"Hello AppCoder\"\n    }"
                    )
                )
            ),
            filesToDelete = emptyList(),
            logAppender = {}
        ) { wOk, wErr, dOk, dErr ->
            stats = intArrayOf(wOk, wErr, dOk, dErr)
        }

        assertEquals(1, stats[0])
        assertEquals(0, stats[1])
        assertTrue(File(root, mainRel).readText().contains("Hello AppCoder"))
    }

    @Test
    fun `configureDevBridgeInProject injects without duplication and strips cleanly`() {
        val root = createSampleProject("BridgeApp", "com.example.bridgeapp")
        val manifest = File(root, "app/src/main/AndroidManifest.xml")
        val bridgeFile = File(root, "app/src/main/java/com/example/bridgeapp/AppCoderDevBridge.kt")

        ProjectFileUtils.configureDevBridgeInProject(root, "BridgeApp", enableDevBridge = true)
        ProjectFileUtils.configureDevBridgeInProject(root, "BridgeApp", enableDevBridge = true)

        assertTrue(bridgeFile.exists())
        val manifestWithBridge = manifest.readText()
        assertEquals(1, Regex("APPCODER_DEV_BRIDGE_START").findAll(manifestWithBridge).count())
        assertTrue(manifestWithBridge.contains("com.example.bridgeapp.AppCoderInitProvider"))

        ProjectFileUtils.configureDevBridgeInProject(root, "BridgeApp", enableDevBridge = false)
        assertFalse(bridgeFile.exists())
        assertFalse(manifest.readText().contains("APPCODER_DEV_BRIDGE_START"))
    }

    @Test
    fun `extractRelevantCompilerErrors keeps compiler errors and drops Gradle noise`() {
        val raw = """
            > Task :app:compileDebugKotlin FAILED
            e: file:///app/src/main/java/com/example/MainActivity.kt:14:9 Unresolved reference: textView
            at org.gradle.internal.work.DefaultWorkerLeaseService.run(DefaultWorkerLeaseService.java:100)
            Deprecated Gradle features were used in this build.
            FAILURE: Build failed with an exception.
            Execution failed for task ':app:compileDebugKotlin'.
            BUILD FAILED in 12s
        """.trimIndent()

        val filtered = ProjectFileUtils.extractRelevantCompilerErrors(raw, maxChars = 1000)
        assertTrue(filtered.contains("Unresolved reference: textView"))
        assertTrue(filtered.contains("Execution failed for task"))
        assertFalse(filtered.contains("DefaultWorkerLeaseService"))
        assertFalse(filtered.contains("Deprecated Gradle features"))
    }

    @Test
    fun `saveProjectMeta preserves initial prompt and deduplicates consecutive history`() {
        val root = createSampleProject()
        ProjectFileUtils.saveProjectMeta(root, "DemoApp", "Initial prompt")
        ProjectFileUtils.saveProjectMeta(root, "DemoApp", "Initial prompt")
        ProjectFileUtils.saveProjectMeta(root, "DemoApp", "Add dark mode")

        val meta = ProjectFileUtils.loadProjectMeta(root)
        assertNotNull(meta)
        assertEquals("Initial prompt", meta!!.initialPrompt)
        assertEquals("Add dark mode", meta.lastPrompt)
        assertEquals(listOf("Initial prompt", "Add dark mode"), meta.history)
    }

    @Test
    fun `importProjectFromZip blocks Zip Slip path traversal`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../escaped.txt"))
            zos.write("malicious".toByteArray())
            zos.closeEntry()
        }

        val target = tempFolder.newFolder("ImportTarget")
        val ok = ProjectFileUtils.importProjectFromZip(
            ZipInputStream(ByteArrayInputStream(baos.toByteArray())),
            target
        )
        assertFalse(ok)
        assertFalse(File(target.parentFile, "escaped.txt").exists())
    }

    @Test
    fun `processFileChangesAndDeletions logs explicit Full Write vs Surgical Patch summary and preserves createdAtMs`() {
        val root = createSampleProject("LogSummaryApp", "com.example.logsummary")
        val mainRel = "app/src/main/java/com/example/logsummary/MainActivity.kt"
        val oldRel = "app/src/main/java/com/example/logsummary/Unused.kt"
        File(root, oldRel).writeText("class Unused")

        ProjectFileUtils.saveProjectMeta(root, "LogSummaryApp", "Prompt 1")
        val firstCreated = ProjectFileUtils.loadProjectMeta(root)!!.createdAtMs
        assertTrue(firstCreated > 0L)
        ProjectFileUtils.saveProjectMeta(root, "LogSummaryApp", "Prompt 2")
        assertEquals(firstCreated, ProjectFileUtils.loadProjectMeta(root)!!.createdAtMs)

        val logBuf = StringBuilder()
        ProjectFileUtils.isDevBuildEnabled = false
        ProjectFileUtils.processFileChangesAndDeletions(
            projectDir = root,
            filesToWrite = mapOf("app/src/main/java/com/example/logsummary/NewFile.kt" to "class NewFile"),
            filesToPatch = mapOf(mainRel to listOf(AiCodePatch("return \"Hello\"", "return \"Patched\""))),
            filesToDelete = listOf(oldRel),
            logAppender = { logBuf.append(it) },
            onComplete = { _, _, _, _ -> }
        )

        val log = logBuf.toString()
        assertTrue(log.contains("📋 Apply Summary (Full Write vs. Surgical Patch):"))
        assertTrue(log.contains("Surgical Patch (1):"))
        assertTrue(log.contains("Full Write (1):"))
        assertTrue(log.contains("Deleted (1):"))
    }
}