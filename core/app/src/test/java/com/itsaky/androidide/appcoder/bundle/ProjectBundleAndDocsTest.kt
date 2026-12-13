package com.itsaky.androidide.appcoder.bundle

import com.itsaky.androidide.appcoder.docs.ArchitectureTopic
import com.itsaky.androidide.appcoder.docs.MultiTreeArchitectureBuilder
import com.itsaky.androidide.dialogs.ai.BrowserAiBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectBundleAndDocsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun multiTreeBuilder_classifiesFilesIntoTopicTreesAndGeneratesDocs() {
        val projectDir = tempFolder.newFolder("SpaceShooter")
        File(projectDir, "app/src/main/java/com/example/space/MainActivity.kt").apply {
            parentFile?.mkdirs()
            writeText("class MainActivity { fun onCreate() {} }")
        }
        File(projectDir, "app/src/main/java/com/example/space/PhysicsEngine.kt").apply {
            parentFile?.mkdirs()
            writeText("class PhysicsEngine { fun step() {} }")
        }
        File(projectDir, "app/src/main/java/com/example/space/ScoreStore.kt").apply {
            parentFile?.mkdirs()
            writeText("class ScoreStore { fun save() {} }")
        }
        File(projectDir, "app/src/test/java/com/example/space/AppLogicTest.kt").apply {
            parentFile?.mkdirs()
            writeText("class AppLogicTest { fun testScore() {} }")
        }

        val trees = MultiTreeArchitectureBuilder.buildTopicTrees(projectDir)
        assertEquals(1, trees.first { it.topic == ArchitectureTopic.UI_SCREENS }.totalFiles)
        assertEquals(1, trees.first { it.topic == ArchitectureTopic.CORE_LOGIC }.totalFiles)
        assertEquals(1, trees.first { it.topic == ArchitectureTopic.DATA_ASSETS }.totalFiles)
        assertEquals(1, trees.first { it.topic == ArchitectureTopic.CONFIG_TESTS }.totalFiles)

        val docsFile = MultiTreeArchitectureBuilder.writeDocsFile(projectDir, "SpaceShooter", "Retro arcade shooter")
        assertTrue(docsFile.exists())
        val docsText = docsFile.readText()
        assertTrue(docsText.contains("Tree 1: UI, Screens & Navigation"))
        assertTrue(docsText.contains("PhysicsEngine.kt"))
    }

    @Test
    fun bundleExportAndImport_roundTripsCodeAndDocsViaTextAndFolder() {
        val sourceProject = tempFolder.newFolder("FriendApp")
        File(sourceProject, "app/src/main/java/com/example/friend/MainActivity.kt").apply {
            parentFile?.mkdirs()
            writeText("package com.example.friend\nclass MainActivity")
        }
        File(sourceProject, "app/src/main/AndroidManifest.xml").apply {
            parentFile?.mkdirs()
            writeText("<manifest package=\"com.example.friend\"/>")
        }

        // 1. Export to shareable .txt bundle
        val exportedTxt = ProjectBundleCodec.exportProjectToText(
            projectDir = sourceProject,
            appName = "FriendApp",
            appDescription = "Shared puzzle app"
        )
        assertTrue(exportedTxt.contains(ProjectBundleCodec.BUNDLE_HEADER))
        assertTrue(exportedTxt.contains(MultiTreeArchitectureBuilder.DOCS_FILE_NAME))

        // 2. Import from .txt bundle into a fresh projects directory
        val receiverProjectsDir = tempFolder.newFolder("receiver_projects")
        val importedFromTxt = ProjectBundleCodec.importFromBundleText(exportedTxt, receiverProjectsDir)
        assertEquals("FriendApp", importedFromTxt.appName)
        assertEquals("Shared puzzle app", importedFromTxt.appDescription)
        assertTrue(importedFromTxt.hadDocsFile)
        assertTrue(File(importedFromTxt.projectDir, "app/src/main/java/com/example/friend/MainActivity.kt").isFile)

        // 3. Import from folder picker directory
        val importedFromFolder = ProjectBundleCodec.importFromDirectory(
            sourceDir = sourceProject,
            projectsBaseDir = receiverProjectsDir,
            overrideAppName = "FriendAppFolderCopy"
        )
        assertEquals("FriendAppFolderCopy", importedFromFolder.appName)
        assertTrue(File(importedFromFolder.projectDir, MultiTreeArchitectureBuilder.DOCS_FILE_NAME).isFile)
    }

    @Test
    fun githubImporter_parsesSearchJsonAndExtractsZipArchive() {
        val sampleJson = """
            {
              "items": [
                {
                  "full_name": "octocat/Hello-Android",
                  "name": "Hello-Android",
                  "owner": { "login": "octocat" },
                  "description": "Sample Kotlin Android app",
                  "stargazers_count": 420,
                  "language": "Kotlin",
                  "default_branch": "main",
                  "html_url": "https://github.com/octocat/Hello-Android"
                }
              ]
            }
        """.trimIndent()

        val repos = GitHubProjectImporter.parseSearchResponseJson(sampleJson)
        org.junit.Assert.assertEquals(1, repos.size)
        org.junit.Assert.assertEquals("octocat/Hello-Android", repos[0].fullName)
        org.junit.Assert.assertEquals(420, repos[0].stars)

        // Build an in-memory GitHub-style zipball with top-level wrapper folder
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("octocat-Hello-Android-abc1234/app/src/main/java/Main.kt"))
            zos.write("class Main".toByteArray())
            zos.closeEntry()
        }

        val projectsDir = tempFolder.newFolder("gh_projects")
        val imported = GitHubProjectImporter.extractGitHubZipStream(
            zipStream = java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(baos.toByteArray())),
            repo = repos[0],
            projectsBaseDir = projectsDir
        )
        org.junit.Assert.assertEquals("Hello-Android", imported.appName)
        org.junit.Assert.assertEquals(1, imported.importedFileCount)
        org.junit.Assert.assertTrue(File(imported.projectDir, "app/src/main/java/Main.kt").isFile)
    }

    @Test
    fun deviceTargetInfoProvider_formatsDeviceAndSdkGuidance() {
        val profile = com.itsaky.androidide.appcoder.device.DeviceTargetProfile(
            deviceModel = "Samsung SM-S918B",
            androidRelease = "14",
            sdkInt = 34,
            primaryAbi = "arm64-v8a",
            totalRamGb = 8.0,
            screenResolution = "1080x2400px",
            densityDpi = 420
        )
        val promptBlock = com.itsaky.androidide.appcoder.device.DeviceTargetInfoProvider.formatPromptContext(profile)
        org.junit.Assert.assertTrue(promptBlock.contains("Samsung SM-S918B"))
        org.junit.Assert.assertTrue(promptBlock.contains("Android 14 (API 34)"))
        org.junit.Assert.assertTrue(promptBlock.contains("minSdk"))
    }

    @Test
    fun appIconSync_removesLegacyV24OverrideAndWiresAdaptiveWrappers() {
        val projectDir = tempFolder.newFolder("LogoApp")
        val legacyV24 = File(projectDir, "app/src/main/res/drawable-v24/ic_launcher_foreground.xml").apply {
            parentFile?.mkdirs()
            writeText("<vector/>")
        }
        File(projectDir, "app/src/main/res/drawable/ic_launcher_foreground.xml").apply {
            parentFile?.mkdirs()
            writeText(
                """
                <vector xmlns:android="http://schemas.android.com/apk/res/android"
                    android:width="108dp" android:height="108dp"
                    android:viewportWidth="108" android:viewportHeight="108">
                    <path android:fillColor="#FF5722" android:pathData="M24,24h60v60h-60z"/>
                </vector>
                """.trimIndent()
            )
        }
        File(projectDir, "app/src/main/res/drawable/ic_launcher_background.xml").apply {
            parentFile?.mkdirs()
            writeText(
                """
                <vector xmlns:android="http://schemas.android.com/apk/res/android"
                    android:width="108dp" android:height="108dp"
                    android:viewportWidth="108" android:viewportHeight="108">
                    <path android:fillColor="#1A1A2E" android:pathData="M0,0h108v108h-108z"/>
                </vector>
                """.trimIndent()
            )
        }

        com.itsaky.androidide.appcoder.icons.AppIconPromptGuide.syncAdaptiveLauncherIcons(projectDir)

        org.junit.Assert.assertFalse(legacyV24.exists())
        val adaptive = File(projectDir, "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml")
        org.junit.Assert.assertTrue(adaptive.isFile)
        org.junit.Assert.assertTrue(adaptive.readText().contains("@drawable/ic_launcher_background"))
        org.junit.Assert.assertTrue(
            com.itsaky.androidide.dialogs.ai.PreBuildStaticValidator.validate(projectDir).isValid
        )
    }

    @Test
    fun preBuildValidator_rejectsWebSvgTagsInsideVectorDrawable() {
        val projectDir = tempFolder.newFolder("BadVectorApp")
        File(projectDir, "app/src/main/res/drawable/ic_launcher_foreground.xml").apply {
            parentFile?.mkdirs()
            writeText(
                """
                <vector xmlns:android="http://schemas.android.com/apk/res/android"
                    android:width="108dp" android:height="108dp"
                    android:viewportWidth="108" android:viewportHeight="108">
                    <circle cx="54" cy="54" r="30"/>
                </vector>
                """.trimIndent()
            )
        }

        val result = com.itsaky.androidide.dialogs.ai.PreBuildStaticValidator.validate(projectDir)
        org.junit.Assert.assertFalse(result.isValid)
        org.junit.Assert.assertTrue(result.formatErrorReport().contains("<circle>"))
    }

}