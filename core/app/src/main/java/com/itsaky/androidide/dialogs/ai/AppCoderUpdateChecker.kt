package com.itsaky.androidide.dialogs.ai

import org.json.JSONArray
import org.json.JSONObject

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

data class AppReleaseInfo(
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val isPreRelease: Boolean,
    val assets: List<ReleaseAsset>
)

object AppCoderUpdateChecker {

    private data class ParsedVersion(
        val numbers: List<Int>,
        val stageRank: Int,      // alpha=1, beta=2, rc=3, stable=4
        val stageNumber: Int
    ) : Comparable<ParsedVersion> {
        override fun compareTo(other: ParsedVersion): Int {
            val maxLen = maxOf(numbers.size, other.numbers.size)
            for (i in 0 until maxLen) {
                val a = numbers.getOrElse(i) { 0 }
                val b = other.numbers.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            if (stageRank != other.stageRank) return stageRank.compareTo(other.stageRank)
            return stageNumber.compareTo(other.stageNumber)
        }
    }

    private fun parseVersion(raw: String): ParsedVersion {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+")
            .lowercase()

        val coreMatch = Regex("""^(\d+(?:\.\d+)*)(.*)$""").find(cleaned)
        val numbers = coreMatch?.groupValues?.get(1)
            ?.split('.')
            ?.mapNotNull { it.toIntOrNull() }
            ?.ifEmpty { listOf(0) }
            ?: listOf(0)

        val suffix = coreMatch?.groupValues?.get(2)
            ?.trimStart('-', '_', '.', ' ')
            .orEmpty()

        val (stageRank, stageNum) = when {
            suffix.isBlank() -> 4 to 0
            suffix.startsWith("rc") -> 3 to (Regex("""\d+""").find(suffix)?.value?.toIntOrNull() ?: 0)
            suffix.startsWith("beta") -> 2 to (Regex("""\d+""").find(suffix)?.value?.toIntOrNull() ?: 0)
            suffix.startsWith("alpha") -> 1 to (Regex("""\d+""").find(suffix)?.value?.toIntOrNull() ?: 0)
            suffix.startsWith("dev") || suffix.startsWith("snapshot") -> 0 to (Regex("""\d+""").find(suffix)?.value?.toIntOrNull() ?: 0)
            else -> 4 to 0
        }

        return ParsedVersion(numbers, stageRank, stageNum)
    }

    /**
     * Returns true if [remoteTag] is strictly newer than [currentVersion].
     * Examples:
     * - "2.0.0_alpha" vs "v2.0.0" -> true
     * - "2.0.0_alpha" vs "v2.0.0-alpha" -> false
     * - "2.0.0_alpha" vs "v2.0.0_alpha2" -> true
     * - "2.0.0" vs "v2.0.1" -> true
     */
    fun isRemoteVersionNewer(currentVersion: String, remoteTag: String): Boolean {
        if (remoteTag.isBlank()) return false
        if (currentVersion.isBlank()) return true
        return parseVersion(remoteTag) > parseVersion(currentVersion)
    }

    fun versionsMatch(v1: String, v2: String): Boolean {
        if (v1.isBlank() || v2.isBlank()) return false
        return parseVersion(v1) == parseVersion(v2)
    }

    fun parseReleases(jsonBody: String): List<AppReleaseInfo> {
        return runCatching {
            val arr = JSONArray(jsonBody)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (obj.optBoolean("draft", false)) continue
                    val tag = obj.optString("tag_name", "").trim()
                    if (tag.isBlank()) continue

                    val title = obj.optString("name", "").trim().ifBlank { tag }
                    val body = obj.optString("body", "").trim()
                    val htmlUrl = obj.optString("html_url", "").trim()
                    val isPre = obj.optBoolean("prerelease", false)

                    val assets = mutableListOf<ReleaseAsset>()
                    val assetsArr = obj.optJSONArray("assets")
                    if (assetsArr != null) {
                        for (a in 0 until assetsArr.length()) {
                            val aObj = assetsArr.optJSONObject(a) ?: continue
                            val name = aObj.optString("name", "").trim()
                            val url = aObj.optString("browser_download_url", "").trim()
                            val size = aObj.optLong("size", 0L)
                            if (name.isNotBlank() && url.isNotBlank()) {
                                assets.add(ReleaseAsset(name, url, size))
                            }
                        }
                    }

                    add(
                        AppReleaseInfo(
                            tagName = tag,
                            title = title,
                            releaseNotes = body,
                            htmlUrl = htmlUrl,
                            isPreRelease = isPre,
                            assets = assets
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Picks the newest published (non-draft) release from GitHub.
     * Supports both stable releases and pre-releases (like v2.0.0_alpha -> v2.0.0).
     */
    fun pickLatestRelease(releases: List<AppReleaseInfo>): AppReleaseInfo? {
        if (releases.isEmpty()) return null
        val withApk = releases.filter { rel -> rel.assets.any { it.name.endsWith(".apk", ignoreCase = true) } }
        val pool = withApk.ifEmpty { releases }
        return pool.maxWithOrNull { a, b -> parseVersion(a.tagName).compareTo(parseVersion(b.tagName)) }
    }

    fun findReleaseForVersion(releases: List<AppReleaseInfo>, installedVersion: String): AppReleaseInfo? {
        return releases.firstOrNull { versionsMatch(it.tagName, installedVersion) }
    }

    /**
     * Picks the best APK matching the phone's CPU ABIs (prefers release over dev for the same ABI,
     * then universal APK, then first available APK).
     */
    fun selectBestApkAsset(assets: List<ReleaseAsset>, supportedAbis: List<String>): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null

        for (abi in supportedAbis) {
            val lowerAbi = abi.lowercase()
            val matches = apks.filter { it.name.lowercase().contains(lowerAbi) }
            if (matches.isNotEmpty()) {
                return matches.firstOrNull { it.name.lowercase().contains("release") } ?: matches.first()
            }
        }

        val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        val universal = apks.firstOrNull { apk ->
            val lower = apk.name.lowercase()
            knownAbis.none { lower.contains(it) }
        }
        return universal ?: apks.first()
    }

    fun serializeAssets(assets: List<ReleaseAsset>): String {
        val arr = JSONArray()
        for (a in assets) {
            arr.put(
                JSONObject().apply {
                    put("name", a.name)
                    put("url", a.downloadUrl)
                    put("size", a.sizeBytes)
                }
            )
        }
        return arr.toString()
    }

    fun deserializeAssets(json: String): List<ReleaseAsset> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "")
                    val url = obj.optString("url", "")
                    val size = obj.optLong("size", 0L)
                    if (name.isNotBlank() && url.isNotBlank()) {
                        add(ReleaseAsset(name, url, size))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}