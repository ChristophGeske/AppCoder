package com.itsaky.androidide.appcoder.docs

import com.itsaky.androidide.dialogs.ProjectFileUtils
import java.io.File

enum class ArchitectureTopic(
    val id: String,
    val title: String,
    val summary: String
) {
    UI_SCREENS(
        id = "ui_screens",
        title = "Tree 1: UI, Screens & Navigation",
        summary = "Activities, Fragments, Adapters, Views, XML layouts, menus, and themes"
    ),
    CORE_LOGIC(
        id = "core_logic",
        title = "Tree 2: Core Logic, State & Engines",
        summary = "Game/business rules, state machines, ViewModels, controllers, and models"
    ),
    DATA_ASSETS(
        id = "data_assets",
        title = "Tree 3: Data, Storage, Network & Assets",
        summary = "Persistence stores, parsers, API helpers, drawables, raw audio, and assets/"
    ),
    CONFIG_TESTS(
        id = "config_tests",
        title = "Tree 4: App Config, Manifest & Safety-Net Tests",
        summary = "AndroidManifest.xml, build.gradle.kts, strings.xml, and JUnit unit tests"
    )
}

data class TreeFileLeaf(
    val relativePath: String,
    val branchName: String,
    val lineCount: Int,
    val roleHint: String
)

data class TopicTree(
    val topic: ArchitectureTopic,
    val branches: Map<String, List<TreeFileLeaf>>
) {
    val totalFiles: Int
        get() = branches.values.sumOf { it.size }
}

object MultiTreeArchitectureBuilder {

    const val DOCS_FILE_NAME = "APPCODER_DOCS.md"
    const val DIRECT_FULL_SNAPSHOT_MAX_FILES = 5
    const val DIRECT_FULL_SNAPSHOT_MAX_CHARS = 16_000

    private val DECLARATION_REGEX = Regex(
        """^\s*(?:public\s+|private\s+|internal\s+|open\s+|abstract\s+|sealed\s+|data\s+|enum\s+)*(?:class|object|interface|fun)\s+([A-Za-z0-9_]+)""",
        RegexOption.MULTILINE
    )

    fun buildTopicTrees(projectDir: File): List<TopicTree> {
        val allPaths = ProjectFileUtils.scanProjectFiles(projectDir)
            .filterNot { it == DOCS_FILE_NAME || it.startsWith(".") }

        val grouped = linkedMapOf<ArchitectureTopic, MutableMap<String, MutableList<TreeFileLeaf>>>()
        ArchitectureTopic.entries.forEach { grouped[it] = linkedMapOf() }

        for (relPath in allPaths) {
            val file = File(projectDir, relPath)
            if (!file.isFile) continue
            val topic = classifyTopic(relPath)
            val branch = resolveBranchName(relPath, topic)
            val leaf = inspectLeaf(file, relPath, branch)
            grouped.getValue(topic).getOrPut(branch) { mutableListOf() }.add(leaf)
        }

        return ArchitectureTopic.entries.map { topic ->
            val sortedBranches = grouped.getValue(topic)
                .mapValues { (_, leaves) -> leaves.sortedBy { it.relativePath } }
            TopicTree(topic = topic, branches = sortedBranches)
        }
    }

    fun writeDocsFile(projectDir: File, appName: String, appDescription: String): File {
        val docsFile = File(projectDir, DOCS_FILE_NAME)
        val content = renderFullDocsMarkdown(projectDir, appName, appDescription)
        runCatching { docsFile.writeText(content) }
        return docsFile
    }

    fun renderFullDocsMarkdown(projectDir: File, appName: String, appDescription: String): String {
        val trees = buildTopicTrees(projectDir)
        return buildString {
            appendLine("# $appName — Multi-Tree Architecture Map (`$DOCS_FILE_NAME`)")
            appendLine()
            if (appDescription.isNotBlank()) {
                appendLine("## App Goal")
                appendLine(appDescription.trim())
                appendLine()
            }
            appendLine("## How to Navigate This Project (Breadth-First -> Depth-First)")
            appendLine("1. Scan the **4 Topic Tree Roots** below to pick only the domain tree(s) relevant to your task.")
            appendLine("2. Follow matching sub-branches down to the exact leaf files.")
            appendLine("3. Request ONLY those leaf files via `===TOOL: request_files | files=path1,path2===` instead of loading the entire codebase.")
            appendLine()

            for (tree in trees) {
                appendLine("### ${tree.topic.title} (${tree.totalFiles} file(s))")
                appendLine("> ${tree.topic.summary}")
                if (tree.branches.isEmpty()) {
                    appendLine("- *(No files in this tree yet)*")
                } else {
                    for ((branch, leaves) in tree.branches) {
                        appendLine("- **Branch: `$branch`**")
                        for (leaf in leaves) {
                            appendLine("  - `${leaf.relativePath}` (${leaf.lineCount} lines) —${leaf.roleHint}")
                        }
                    }
                }
                appendLine()
            }
        }
    }

    /**
     * Renders a compact Multi-Tree index suitable for LLM prompts so the model can
     * select relevant topic trees and drill down to specific files in O(log N) context.
     */
    fun renderCompactTreeIndexForPrompt(projectDir: File): String {
        val trees = buildTopicTrees(projectDir)
        return buildString {
            appendLine("MULTI-TREE ARCHITECTURE MAP (Breadth-First Topic Roots -> Depth-First Leaf Files):")
            appendLine("Pick ONLY the relevant Topic Tree(s) and Branch(es) below. If a needed file's full source is not shown below, call ===TOOL: request_files | files=path1,path2=== first.")
            for (tree in trees) {
                if (tree.totalFiles == 0) continue
                appendLine("* ${tree.topic.title} [${tree.topic.summary}]")
                for ((branch, leaves) in tree.branches) {
                    appendLine("  └─ $branch/")
                    for (leaf in leaves) {
                        appendLine("     • ${leaf.relativePath} (${leaf.lineCount}L:${leaf.roleHint})")
                    }
                }
            }
        }
    }

    private fun classifyTopic(relPath: String): ArchitectureTopic {
        val lower = relPath.lowercase()
        return when {
            lower.contains("/test/") ||
                    lower.contains("/androidtest/") ||
                    lower.endsWith("androidmanifest.xml") ||
                    lower.contains("build.gradle") ||
                    lower.endsWith("settings.gradle.kts") ||
                    lower.endsWith("settings.gradle") ||
                    lower.endsWith("proguard-rules.pro") ||
                    lower.contains("/res/values/") -> ArchitectureTopic.CONFIG_TESTS

            lower.contains("/res/drawable") ||
                    lower.contains("/res/mipmap") ||
                    lower.contains("/res/raw/") ||
                    lower.startsWith("app/src/main/assets/") ||
                    lower.contains("store") ||
                    lower.contains("repository") ||
                    lower.contains("storage") ||
                    lower.contains("database") ||
                    lower.contains("parser") ||
                    lower.contains("network") ||
                    lower.contains("api") ||
                    lower.contains("asset") -> ArchitectureTopic.DATA_ASSETS

            lower.contains("/res/layout/") ||
                    lower.contains("/res/menu/") ||
                    lower.contains("/res/navigation/") ||
                    lower.contains("/res/anim/") ||
                    lower.endsWith("activity.kt") ||
                    lower.endsWith("activity.java") ||
                    lower.endsWith("fragment.kt") ||
                    lower.endsWith("fragment.java") ||
                    lower.endsWith("adapter.kt") ||
                    lower.endsWith("view.kt") ||
                    lower.endsWith("dialog.kt") ||
                    lower.contains("/ui/") -> ArchitectureTopic.UI_SCREENS

            else -> ArchitectureTopic.CORE_LOGIC
        }
    }

    private fun resolveBranchName(relPath: String, topic: ArchitectureTopic): String {
        val lower = relPath.lowercase()
        return when (topic) {
            ArchitectureTopic.UI_SCREENS -> when {
                lower.contains("/res/layout/") -> "res/layout (XML Screens)"
                lower.contains("/res/") -> "res/ui (Menus, Navigation & Animations)"
                lower.endsWith("activity.kt") || lower.endsWith("activity.java") -> "activities"
                lower.endsWith("fragment.kt") || lower.endsWith("fragment.java") -> "fragments"
                lower.endsWith("adapter.kt") -> "adapters"
                else -> "views & dialogs"
            }
            ArchitectureTopic.CORE_LOGIC -> when {
                lower.contains("viewmodel") -> "viewmodels"
                lower.contains("controller") || lower.contains("manager") || lower.contains("coordinator") -> "controllers & managers"
                lower.contains("engine") || lower.contains("game") || lower.contains("logic") -> "domain & engines"
                else -> "models & state"
            }
            ArchitectureTopic.DATA_ASSETS -> when {
                lower.contains("/res/drawable") || lower.contains("/res/mipmap") -> "res/drawable (Images & Icons)"
                lower.contains("/res/raw/") -> "res/raw (Audio & Media)"
                lower.startsWith("app/src/main/assets/") -> "assets (Data Files)"
                else -> "storage, parsers & repositories"
            }
            ArchitectureTopic.CONFIG_TESTS -> when {
                lower.contains("/test/") || lower.contains("/androidtest/") -> "unit-tests (Safety Net)"
                lower.endsWith("androidmanifest.xml") -> "manifest"
                lower.contains("gradle") -> "gradle-build"
                else -> "resources-values"
            }
        }
    }

    private fun inspectLeaf(file: File, relPath: String, branch: String): TreeFileLeaf {
        val lower = relPath.lowercase()
        if (!lower.endsWith(".kt") && !lower.endsWith(".java") && !lower.endsWith(".xml") && !lower.endsWith(".kts")) {
            return TreeFileLeaf(relPath, branch, lineCount = 0, roleHint = "binary/asset resource")
        }

        val text = runCatching { file.readText() }.getOrDefault("")
        val lineCount = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1

        val roleHint = when {
            lower.endsWith(".kt") || lower.endsWith(".java") -> {
                val symbols = DECLARATION_REGEX.findAll(text)
                    .map { it.groupValues[1] }
                    .distinct()
                    .take(4)
                    .toList()
                if (symbols.isNotEmpty()) symbols.joinToString(", ") else "Kotlin/Java source"
            }
            lower.contains("/res/layout/") -> {
                val ids = Regex("""android:id="@\+id/([A-Za-z0-9_]+)"""").findAll(text)
                    .map { it.groupValues[1] }
                    .distinct()
                    .take(4)
                    .toList()
                if (ids.isNotEmpty()) "views: ${ids.joinToString(", ")}" else "XML layout"
            }
            lower.endsWith("androidmanifest.xml") -> "App permissions, activities & services"
            lower.contains("build.gradle") -> "SDK versions & dependencies"
            else -> "Project resource/config"
        }

        return TreeFileLeaf(
            relativePath = relPath,
            branchName = branch,
            lineCount = lineCount,
            roleHint = roleHint
        )
    }
}