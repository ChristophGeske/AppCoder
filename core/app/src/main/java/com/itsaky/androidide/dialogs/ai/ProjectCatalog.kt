package com.itsaky.androidide.dialogs.ai

import com.itsaky.androidide.dialogs.AppVersionStore
import com.itsaky.androidide.dialogs.ProjectFileUtils
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProjectSummary(
    val name: String,
    val latestVersion: String?,
    val versionCount: Int,
    val hasTempFailed: Boolean,
    val createdAtMs: Long,
    val lastModifiedMs: Long
)

object ProjectCatalog {

    private val VERSION_FOLDER_REGEX = Regex("""^(.+)_v(\d+(?:\.\d+)*)$""")
    private val SKIP_DIRS = setOf("build", ".gradle", ".git", ".idea", "generated", "obj", "bin", ".appcoder")

    fun extractBaseProjectName(folderName: String): String {
        val match = VERSION_FOLDER_REGEX.matchEntire(folderName)
        return match?.groupValues?.get(1) ?: folderName
    }

    fun listProjects(
        projectsBaseDir: File?,
        hasTempFailed: (String) -> Boolean = { false },
        query: String = "",
        sortOrder: ProjectSortOrder = ProjectSortOrder.LAST_MODIFIED
    ): List<ProjectSummary> {
        if (projectsBaseDir == null || !projectsBaseDir.exists() || !projectsBaseDir.isDirectory) {
            return emptyList()
        }

        val visibleDirs = projectsBaseDir.listFiles { file ->
            file.isDirectory && !file.name.startsWith(".")
        } ?: return emptyList()

        val groupedByBase = linkedMapOf<String, MutableList<File>>()
        for (dir in visibleDirs) {
            val baseName = extractBaseProjectName(dir.name).trim()
            if (baseName.isBlank()) continue
            groupedByBase.getOrPut(baseName) { mutableListOf() }.add(dir)
        }

        val trimmedQuery = query.trim()
        val summaries = groupedByBase.entries.mapNotNull { (baseName, dirs) ->
            if (trimmedQuery.isNotEmpty() && !baseName.contains(trimmedQuery, ignoreCase = true)) {
                return@mapNotNull null
            }

            val versions = AppVersionStore.findVersions(projectsBaseDir, baseName)
            val latestVer = versions.lastOrNull()?.let { "_v$it" }
            val workbenchDir = File(projectsBaseDir, baseName).takeIf { it.isDirectory }

            val metaCreated = workbenchDir?.let { ProjectFileUtils.loadProjectMeta(it)?.createdAtMs }
                ?.takeIf { it > 0L }

            var earliestCreated = Long.MAX_VALUE
            var latestModified = 0L

            for (dir in dirs) {
                val created = readCreationTimeMs(dir)
                if (created in 1L until earliestCreated) {
                    earliestCreated = created
                }
                val modified = computeLatestModifiedMs(dir)
                if (modified > latestModified) {
                    latestModified = modified
                }
            }

            val resolvedCreated = metaCreated
                ?: earliestCreated.takeIf { it != Long.MAX_VALUE }
                ?: latestModified

            ProjectSummary(
                name = baseName,
                latestVersion = latestVer,
                versionCount = versions.size,
                hasTempFailed = hasTempFailed(baseName),
                createdAtMs = resolvedCreated,
                lastModifiedMs = latestModified
            )
        }

        return when (sortOrder) {
            ProjectSortOrder.LAST_MODIFIED -> summaries.sortedWith(
                compareByDescending<ProjectSummary> { it.lastModifiedMs }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            ProjectSortOrder.CREATED -> summaries.sortedWith(
                compareByDescending<ProjectSummary> { it.createdAtMs }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            ProjectSortOrder.NAME -> summaries.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
    }

    fun formatTimestamp(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return "Unknown"
        val diffMs = nowMs - timestampMs
        return when {
            diffMs < 0L -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestampMs))
            diffMs < 60_000L -> "Just now"
            diffMs < 3_600_000L -> "${diffMs / 60_000L}m ago"
            diffMs < 86_400_000L -> "${diffMs / 3_600_000L}h ago"
            diffMs < 7L * 86_400_000L -> "${diffMs / 86_400_000L}d ago"
            else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestampMs))
        }
    }

    private fun readCreationTimeMs(dir: File): Long {
        val attrTime = runCatching {
            val attrs = Files.readAttributes(dir.toPath(), BasicFileAttributes::class.java)
            attrs.creationTime().toMillis()
        }.getOrDefault(0L)
        return if (attrTime > 0L) attrTime else dir.lastModified()
    }

    private fun computeLatestModifiedMs(root: File): Long {
        var latestFileMtime = 0L
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty()) {
            val (current, depth) = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name !in SKIP_DIRS && depth < 6) {
                        stack.add(child to depth + 1)
                    }
                } else if (!child.name.startsWith(".")) {
                    if (child.lastModified() > latestFileMtime) {
                        latestFileMtime = child.lastModified()
                    }
                }
            }
        }
        return if (latestFileMtime > 0L) latestFileMtime else root.lastModified()
    }
}