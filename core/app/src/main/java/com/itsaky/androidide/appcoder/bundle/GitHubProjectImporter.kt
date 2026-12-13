package com.itsaky.androidide.appcoder.bundle

import com.itsaky.androidide.appcoder.docs.MultiTreeArchitectureBuilder
import com.itsaky.androidide.dialogs.ProjectFileUtils
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

data class GitHubRepoInfo(
    val fullName: String,
    val name: String,
    val owner: String,
    val description: String,
    val stars: Int,
    val language: String,
    val defaultBranch: String,
    val htmlUrl: String
)

object GitHubProjectImporter {

    private const val API_BASE = "https://api.github.com"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private val SKIPPED_DIRS = setOf(".git", ".gradle", "build", ".idea", ".cxx")
    private val DIRECT_REPO_REGEX = Regex(
        """^(?:https?://(?:www\.)?github\.com/)?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git|/.*)?$"""
    )

    fun searchRepositories(rawQuery: String): List<GitHubRepoInfo> {
        val trimmed = rawQuery.trim()
        require(trimmed.isNotBlank()) { "Enter a search keyword or GitHub URL." }

        val directMatch = DIRECT_REPO_REGEX.matchEntire(trimmed)
        if (directMatch != null && !trimmed.contains(' ')) {
            val owner = directMatch.groupValues[1]
            val repo = directMatch.groupValues[2]
            val single = runCatching { fetchSingleRepository(owner, repo) }.getOrNull()
            if (single != null) return listOf(single)
        }

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "$API_BASE/search/repositories?q=$encoded&sort=stars&order=desc&per_page=15"
        val body = httpGetString(url)
        return parseSearchResponseJson(body)
    }

    fun fetchSingleRepository(owner: String, repo: String): GitHubRepoInfo {
        val body = httpGetString("$API_BASE/repos/$owner/$repo")
        return parseRepoJson(JSONObject(body))
    }

    fun parseSearchResponseJson(jsonText: String): List<GitHubRepoInfo> {
        val root = JSONObject(jsonText)
        val items = root.optJSONArray("items") ?: return emptyList()
        val result = ArrayList<GitHubRepoInfo>(items.length())
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            result.add(parseRepoJson(obj))
        }
        return result
    }

    private fun parseRepoJson(obj: JSONObject): GitHubRepoInfo {
        val fullName = obj.optString("full_name", "")
        val name = obj.optString("name", fullName.substringAfter('/'))
        val ownerObj = obj.optJSONObject("owner")
        val owner = ownerObj?.optString("login", fullName.substringBefore('/'))
            ?: fullName.substringBefore('/')
        val desc = obj.optString("description", "").let { if (it == "null") "" else it }
        val lang = obj.optString("language", "").let { if (it == "null") "" else it }
        return GitHubRepoInfo(
            fullName = fullName,
            name = name,
            owner = owner,
            description = desc,
            stars = obj.optInt("stargazers_count", 0),
            language = lang,
            defaultBranch = obj.optString("default_branch", "main").ifBlank { "main" },
            htmlUrl = obj.optString("html_url", "https://github.com/$fullName")
        )
    }

    fun downloadAndImportRepository(
        repo: GitHubRepoInfo,
        projectsBaseDir: File,
        overrideAppName: String? = null
    ): ImportedBundleResult {
        val zipUrl = "$API_BASE/repos/${repo.fullName}/zipball/${repo.defaultBranch}"
        val conn = openConnectionWithRedirects(zipUrl)
        try {
            val code = conn.responseCode
            require(code in 200..299) {
                "GitHub download failed (HTTP $code) for ${repo.fullName}."
            }
            return conn.inputStream.use { rawStream ->
                extractGitHubZipStream(
                    zipStream = ZipInputStream(BufferedInputStream(rawStream)),
                    repo = repo,
                    projectsBaseDir = projectsBaseDir,
                    overrideAppName = overrideAppName
                )
            }
        } finally {
            conn.disconnect()
        }
    }

    fun extractGitHubZipStream(
        zipStream: ZipInputStream,
        repo: GitHubRepoInfo,
        projectsBaseDir: File,
        overrideAppName: String? = null
    ): ImportedBundleResult {
        val resolvedAppName = ProjectBundleCodec.sanitizeAppName(
            overrideAppName?.takeIf { it.isNotBlank() } ?: repo.name
        )
        val targetProjectDir = File(projectsBaseDir, resolvedAppName)
        if (!targetProjectDir.exists()) targetProjectDir.mkdirs()

        var extractedCount = 0
        var hadDocs = false

        var entry = zipStream.nextEntry
        while (entry != null) {
            val rawEntryPath = entry.name.replace('\\', '/')
            // GitHub zipballs wrap everything inside "<owner>-<repo>-<sha>/..."
            val strippedPath = rawEntryPath.substringAfter('/', missingDelimiterValue = "")
            if (strippedPath.isNotBlank() && !entry.isDirectory) {
                val segments = strippedPath.split('/')
                val isSafe = segments.none { it.isBlank() || it == ".." || it in SKIPPED_DIRS }
                if (isSafe) {
                    val outFile = File(targetProjectDir, strippedPath)
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { out ->
                        zipStream.copyTo(out)
                    }
                    extractedCount++
                    if (strippedPath == MultiTreeArchitectureBuilder.DOCS_FILE_NAME) {
                        hadDocs = true
                    }
                }
            }
            zipStream.closeEntry()
            entry = zipStream.nextEntry
        }

        require(extractedCount > 0) {
            "The GitHub repository '${repo.fullName}' contained no importable files."
        }

        val description = repo.description.ifBlank {
            "Imported from GitHub (${repo.fullName})"
        }
        if (!hadDocs) {
            MultiTreeArchitectureBuilder.writeDocsFile(targetProjectDir, resolvedAppName, description)
        }
        ProjectFileUtils.saveProjectMeta(targetProjectDir, resolvedAppName, description)

        return ImportedBundleResult(
            appName = resolvedAppName,
            appDescription = description,
            projectDir = targetProjectDir,
            importedFileCount = extractedCount,
            hadDocsFile = hadDocs
        )
    }

    private fun httpGetString(urlString: String): String {
        val conn = openConnectionWithRedirects(urlString)
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val apiMsg = runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty()
                throw IllegalStateException(
                    if (apiMsg.isNotBlank()) "GitHub API ($code): $apiMsg" else "GitHub request failed (HTTP $code)"
                )
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionWithRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AppCoder-Android")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (!location.isNullOrBlank()) {
                    currentUrl = URL(URL(currentUrl), location).toString()
                    return@repeat
                }
            }
            return conn
        }
        throw IllegalStateException("Too many redirects while contacting GitHub.")
    }
}