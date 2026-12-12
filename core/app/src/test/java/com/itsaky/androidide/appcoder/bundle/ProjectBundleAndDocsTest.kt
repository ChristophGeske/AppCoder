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
}