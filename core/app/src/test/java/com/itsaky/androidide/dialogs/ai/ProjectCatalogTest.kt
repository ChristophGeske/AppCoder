package com.itsaky.androidide.dialogs.ai

import com.itsaky.androidide.dialogs.ProjectFileUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractBaseProjectName_handlesVersionedAndNonVersionedNames() {
        assertEquals("Snake", ProjectCatalog.extractBaseProjectName("Snake_v1"))
        assertEquals("Snake", ProjectCatalog.extractBaseProjectName("Snake_v2.1"))
        assertEquals("my_video", ProjectCatalog.extractBaseProjectName("my_video"))
    }

    @Test
    fun listProjects_skipsHiddenWarmupDirGroupsVersionsAndFiltersSearch() {
        val base = tempFolder.newFolder("projects")
        File(base, ".appcoder_warmup/WarmupCacheApp").mkdirs()
        File(base, "Alpha").mkdirs()
        File(base, "Alpha_v1").mkdirs()
        File(base, "Alpha_v2").mkdirs()
        File(base, "BetaGame").mkdirs()

        val all = ProjectCatalog.listProjects(
            projectsBaseDir = base,
            hasTempFailed = { it == "BetaGame" },
            sortOrder = ProjectSortOrder.NAME
        )

        assertEquals(listOf("Alpha", "BetaGame"), all.map { it.name })
        assertEquals("_v2", all[0].latestVersion)
        assertEquals(2, all[0].versionCount)
        assertFalse(all[0].hasTempFailed)
        assertTrue(all[1].hasTempFailed)

        val filtered = ProjectCatalog.listProjects(base, query = "beta")
        assertEquals(listOf("BetaGame"), filtered.map { it.name })
    }

    @Test
    fun listProjects_sortsByLastModifiedCreatedAndName() {
        val base = tempFolder.newFolder("projects_sort")

        val zeta = File(base, "Zeta").apply { mkdirs() }
        val zetaMain = File(zeta, "Main.kt").apply { writeText("z") }
        ProjectFileUtils.saveProjectMeta(zeta, "Zeta", "desc")
        // Override meta createdAtMs to 1000 (oldest created), but touch Main.kt to newest modified
        File(zeta, ".appcoder/meta.json").writeText("""{"baseAppName":"Zeta","createdAtMs":1000}""")
        zeta.setLastModified(9_000L)
        zetaMain.setLastModified(9_000L)

        val alpha = File(base, "Alpha").apply { mkdirs() }
        val alphaMain = File(alpha, "Main.kt").apply { writeText("a") }
        File(alpha, ".appcoder").mkdirs()
        File(alpha, ".appcoder/meta.json").writeText("""{"baseAppName":"Alpha","createdAtMs":5000}""")
        alpha.setLastModified(5_000L)
        alphaMain.setLastModified(5_000L)
        File(alpha, ".appcoder/meta.json").setLastModified(5_000L)

        val byModified = ProjectCatalog.listProjects(base, sortOrder = ProjectSortOrder.LAST_MODIFIED)
        assertEquals(listOf("Zeta", "Alpha"), byModified.map { it.name })

        val byCreated = ProjectCatalog.listProjects(base, sortOrder = ProjectSortOrder.CREATED)
        assertEquals(listOf("Alpha", "Zeta"), byCreated.map { it.name })

        val byName = ProjectCatalog.listProjects(base, sortOrder = ProjectSortOrder.NAME)
        assertEquals(listOf("Alpha", "Zeta"), byName.map { it.name })
    }
}