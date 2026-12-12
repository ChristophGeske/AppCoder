package com.itsaky.androidide.dialogs.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.itsaky.androidide.R
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

object AppCoderUpdateManager {

    const val RELEASES_API_URL = "https://api.github.com/repos/ChristophGeske/AppCoder/releases?per_page=10"
    const val RELEASES_WEB_URL = "https://github.com/ChristophGeske/AppCoder/releases"
    private const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours

    private val mainHandler = Handler(Looper.getMainLooper())

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun getInstalledVersionName(context: Context): String {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.trim().orEmpty()
        }.getOrDefault("2.0.0")
    }

    fun hasCachedUpdateAvailable(context: Context, settings: AppCoderSettingsStore): Boolean {
        val installed = getInstalledVersionName(context)
        val cachedTag = settings.cachedLatestReleaseTag
        return cachedTag.isNotBlank() && AppCoderUpdateChecker.isRemoteVersionNewer(installed, cachedTag)
    }

    fun getCachedLatestRelease(settings: AppCoderSettingsStore): AppReleaseInfo? {
        val tag = settings.cachedLatestReleaseTag
        if (tag.isBlank()) return null
        return AppReleaseInfo(
            tagName = tag,
            title = settings.cachedLatestReleaseTitle.ifBlank { tag },
            releaseNotes = settings.cachedLatestReleaseNotes,
            htmlUrl = settings.cachedLatestReleaseUrl.ifBlank { RELEASES_WEB_URL },
            isPreRelease = tag.contains("alpha", ignoreCase = true) || tag.contains("beta", ignoreCase = true),
            assets = AppCoderUpdateChecker.deserializeAssets(settings.cachedLatestReleaseAssetsJson)
        )
    }

    private fun cacheRelease(settings: AppCoderSettingsStore, release: AppReleaseInfo) {
        settings.cachedLatestReleaseTag = release.tagName
        settings.cachedLatestReleaseTitle = release.title
        settings.cachedLatestReleaseNotes = release.releaseNotes
        settings.cachedLatestReleaseUrl = release.htmlUrl.ifBlank { RELEASES_WEB_URL }
        settings.cachedLatestReleaseAssetsJson = AppCoderUpdateChecker.serializeAssets(release.assets)
        settings.lastUpdateCheckTimeMs = System.currentTimeMillis()
    }

    /**
     * Checks if the user just reopened AppCoder after installing a newer version, and shows
     * the release notes for the newly installed version once.
     */
    fun checkAndShowPostUpdateWhatsNew(activity: Activity, settings: AppCoderSettingsStore) {
        val installed = getInstalledVersionName(activity)
        if (installed.isBlank()) return

        val pendingVer = settings.pendingWhatsNewVersion
        val pendingNotes = settings.pendingWhatsNewNotes
        if (pendingVer.isNotBlank() &&
            (AppCoderUpdateChecker.versionsMatch(installed, pendingVer) ||
                    AppCoderUpdateChecker.isRemoteVersionNewer(pendingVer, installed))
        ) {
            settings.lastSeenAppVersion = installed
            settings.pendingWhatsNewVersion = ""
            settings.pendingWhatsNewNotes = ""
            if (pendingNotes.isNotBlank()) {
                settings.lastInstalledReleaseNotes = pendingNotes
            }
            showWhatsNewDialog(
                context = activity,
                versionLabel = pendingVer,
                notes = pendingNotes.ifBlank { settings.lastInstalledReleaseNotes }
            )
            return
        }

        val lastSeen = settings.lastSeenAppVersion
        if (lastSeen.isBlank()) {
            settings.lastSeenAppVersion = installed
            return
        }

        if (AppCoderUpdateChecker.isRemoteVersionNewer(lastSeen, installed)) {
            settings.lastSeenAppVersion = installed
            val cachedMatch = getCachedLatestRelease(settings)
                ?.takeIf { AppCoderUpdateChecker.versionsMatch(it.tagName, installed) }

            if (cachedMatch != null && cachedMatch.releaseNotes.isNotBlank()) {
                settings.lastInstalledReleaseNotes = cachedMatch.releaseNotes
                showWhatsNewDialog(activity, cachedMatch.tagName, cachedMatch.releaseNotes)
            } else {
                fetchReleases(settings, forceRefresh = true) { releases ->
                    if (activity.isFinishing || activity.isDestroyed) return@fetchReleases
                    val matched = AppCoderUpdateChecker.findReleaseForVersion(releases, installed)
                        ?: AppCoderUpdateChecker.pickLatestRelease(releases)
                    val notes = matched?.releaseNotes.orEmpty()
                    if (notes.isNotBlank()) {
                        settings.lastInstalledReleaseNotes = notes
                        showWhatsNewDialog(activity, matched?.tagName ?: installed, notes)
                    }
                }
            }
        }
    }

    /**
     * Silently checks GitHub for updates (throttled to every 6 hours) and prompts the user
     * if a newer release is available and hasn't been skipped.
     */
    fun checkInBackgroundAndPromptIfNewer(
        activity: Activity,
        settings: AppCoderSettingsStore,
        onBadgeUpdated: (hasUpdate: Boolean) -> Unit
    ) {
        val installed = getInstalledVersionName(activity)
        onBadgeUpdated(hasCachedUpdateAvailable(activity, settings))

        val elapsed = System.currentTimeMillis() - settings.lastUpdateCheckTimeMs
        if (elapsed in 0 until AUTO_CHECK_INTERVAL_MS) {
            val cached = getCachedLatestRelease(settings)
            if (cached != null &&
                AppCoderUpdateChecker.isRemoteVersionNewer(installed, cached.tagName) &&
                settings.skippedUpdateTag != cached.tagName &&
                settings.lastPromptedUpdateTag != cached.tagName
            ) {
                settings.lastPromptedUpdateTag = cached.tagName
                showUpdateAvailablePopup(activity, settings, installed, cached)
            }
            return
        }

        fetchReleases(settings, forceRefresh = true) { releases ->
            if (activity.isFinishing || activity.isDestroyed) return@fetchReleases
            val latest = AppCoderUpdateChecker.pickLatestRelease(releases) ?: return@fetchReleases
            val hasUpdate = AppCoderUpdateChecker.isRemoteVersionNewer(installed, latest.tagName)
            onBadgeUpdated(hasUpdate)

            if (hasUpdate &&
                settings.skippedUpdateTag != latest.tagName &&
                settings.lastPromptedUpdateTag != latest.tagName
            ) {
                settings.lastPromptedUpdateTag = latest.tagName
                showUpdateAvailablePopup(activity, settings, installed, latest)
            }
        }
    }

    /**
     * Dedicated "Software Updates" screen opened from ⚙ Settings.
     * Shows installed version, latest improvements/release notes, and an "Updates Available"
     * button whenever a newer release exists online.
     */
    fun showSoftwareUpdatesDialog(
        context: Context,
        settings: AppCoderSettingsStore,
        onBadgeUpdated: (hasUpdate: Boolean) -> Unit = {}
    ) {
        val installed = getInstalledVersionName(context)
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }

        val statusView = TextView(context).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
        }
        root.addView(statusView)

        val actionBtn = MaterialButton(context).apply {
            isAllCaps = false
            minHeight = dp(46)
            cornerRadius = dp(12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
                bottomMargin = dp(12)
            }
        }
        root.addView(actionBtn)

        val notesHeader = TextView(context).apply {
            text = "LATEST IMPROVEMENTS & RELEASE NOTES"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(notesHeader)

        val notesView = TextView(context).apply {
            textSize = 13f
            setLineSpacing(0f, 1.15f)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
            setTextIsSelectable(true)
        }
        root.addView(notesView)

        val scroll = ScrollView(context).apply { addView(root) }

        var latestRelease: AppReleaseInfo? = getCachedLatestRelease(settings)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("Software Updates")
            .setView(scroll)
            .setNeutralButton("GitHub Releases") { _, _ ->
                openInBrowser(context, latestRelease?.htmlUrl ?: RELEASES_WEB_URL)
            }
            .setNegativeButton("Close", null)
            .create()

        fun renderState(checking: Boolean, errorMsg: String? = null) {
            val rel = latestRelease
            val updateAvailable = rel != null && AppCoderUpdateChecker.isRemoteVersionNewer(installed, rel.tagName)
            onBadgeUpdated(updateAvailable)

            statusView.text = when {
                checking -> "Installed: v${installed.removePrefix("v")}\n⏳ Checking GitHub for updates..."
                errorMsg != null -> "Installed: v${installed.removePrefix("v")}\n⚠️ $errorMsg"
                updateAvailable -> "Installed: v${installed.removePrefix("v")}\n✨ New version online: ${rel!!.tagName}"
                rel != null -> "Installed: v${installed.removePrefix("v")}\n✓ You are up to date (Latest: ${rel.tagName})"
                else -> "Installed: v${installed.removePrefix("v")}\nTap below to check GitHub Releases."
            }

            if (updateAvailable && rel != null) {
                actionBtn.isEnabled = !checking
                actionBtn.text = "⬇ Updates Available — Install ${rel.tagName}"
                actionBtn.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.appcoder_primary)
                )
                actionBtn.setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_primary))
                actionBtn.setOnClickListener {
                    dialog.dismiss()
                    downloadAndInstallApk(context, settings, rel)
                }
            } else {
                actionBtn.isEnabled = !checking
                actionBtn.text = if (checking) "Checking..." else "↻ Check for Updates"
                actionBtn.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.appcoder_secondary)
                )
                actionBtn.setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
                actionBtn.setOnClickListener {
                    renderState(checking = true)
                    fetchReleases(settings, forceRefresh = true) { releases ->
                        if (!dialog.isShowing) return@fetchReleases
                        val picked = AppCoderUpdateChecker.pickLatestRelease(releases)
                        if (picked != null) {
                            latestRelease = picked
                            renderState(checking = false)
                        } else {
                            renderState(checking = false, errorMsg = "Could not reach GitHub Releases. Check internet connection.")
                        }
                    }
                }
            }

            val displayNotes = when {
                updateAvailable && !rel?.releaseNotes.isNullOrBlank() ->
                    "What's new in ${rel!!.tagName}:\n\n${rel.releaseNotes}"
                !settings.lastInstalledReleaseNotes.isBlank() ->
                    settings.lastInstalledReleaseNotes
                !rel?.releaseNotes.isNullOrBlank() ->
                    "Release notes (${rel!!.tagName}):\n\n${rel.releaseNotes}"
                else ->
                    "No release notes loaded yet."
            }
            notesView.text = displayNotes
        }

        renderState(checking = true)
        dialog.show()

        fetchReleases(settings, forceRefresh = true) { releases ->
            if (!dialog.isShowing) return@fetchReleases
            val picked = AppCoderUpdateChecker.pickLatestRelease(releases)
            if (picked != null) {
                latestRelease = picked
                val installedMatch = AppCoderUpdateChecker.findReleaseForVersion(releases, installed)
                if (installedMatch != null && installedMatch.releaseNotes.isNotBlank()) {
                    settings.lastInstalledReleaseNotes = installedMatch.releaseNotes
                }
                renderState(checking = false)
            } else {
                renderState(checking = false, errorMsg = "Offline — showing cached info.")
            }
        }
    }

    private fun showUpdateAvailablePopup(
        context: Context,
        settings: AppCoderSettingsStore,
        installedVersion: String,
        release: AppReleaseInfo
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val body = TextView(context).apply {
            text = "A new AppCoder release is available on GitHub.\n" +
                    "Installed: v${installedVersion.removePrefix("v")}  →  Latest: ${release.tagName}\n\n" +
                    release.releaseNotes.ifBlank { "Includes bug fixes and improvements." }
            textSize = 13f
            setLineSpacing(0f, 1.15f)
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val scroll = ScrollView(context).apply { addView(body) }

        MaterialAlertDialogBuilder(context)
            .setTitle("⬇ AppCoder Update Available (${release.tagName})")
            .setView(scroll)
            .setPositiveButton("Download & Install") { _, _ ->
                downloadAndInstallApk(context, settings, release)
            }
            .setNeutralButton("Skip Version") { _, _ ->
                settings.skippedUpdateTag = release.tagName
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun showWhatsNewDialog(context: Context, versionLabel: String, notes: String) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val body = TextView(context).apply {
            text = notes.ifBlank { "AppCoder was updated successfully." }
            textSize = 13f
            setLineSpacing(0f, 1.15f)
            setPadding(dp(20), dp(12), dp(20), dp(8))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(context).apply { addView(body) }

        MaterialAlertDialogBuilder(context)
            .setTitle("✨ What's New in $versionLabel")
            .setView(scroll)
            .setPositiveButton("Awesome", null)
            .show()
    }

    private fun fetchReleases(
        settings: AppCoderSettingsStore,
        forceRefresh: Boolean,
        onResult: (List<AppReleaseInfo>) -> Unit
    ) {
        if (!forceRefresh) {
            val cached = getCachedLatestRelease(settings)
            if (cached != null) {
                mainHandler.post { onResult(listOf(cached)) }
                return
            }
        }

        val req = Request.Builder()
            .url(RELEASES_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AppCoder-Android")
            .get()
            .build()

        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { onResult(emptyList()) }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string()
                response.body?.close()
                if (!response.isSuccessful || body.isNullOrBlank()) {
                    mainHandler.post { onResult(emptyList()) }
                    return
                }
                val parsed = AppCoderUpdateChecker.parseReleases(body)
                AppCoderUpdateChecker.pickLatestRelease(parsed)?.let { cacheRelease(settings, it) }
                mainHandler.post { onResult(parsed) }
            }
        })
    }

    fun downloadAndInstallApk(
        context: Context,
        settings: AppCoderSettingsStore,
        release: AppReleaseInfo
    ) {
        val asset = AppCoderUpdateChecker.selectBestApkAsset(
            release.assets,
            Build.SUPPORTED_ABIS?.toList().orEmpty()
        )
        if (asset == null) {
            Toast.makeText(context, "No matching APK found in release — opening GitHub page.", Toast.LENGTH_LONG).show()
            openInBrowser(context, release.htmlUrl.ifBlank { RELEASES_WEB_URL })
            return
        }

        // Check unknown-sources permission first on Android 8+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(context)
                .setTitle("Allow App Updates")
                .setMessage("Enable 'Allow from this source' once so AppCoder can install its own update APK.")
                .setPositiveButton("Open Setting") { _, _ ->
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    runCatching { context.startActivity(intent) }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }

        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        val progressLabel = TextView(context).apply {
            text = "Downloading ${asset.name}..."
            textSize = 13f
        }
        val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = asset.sizeBytes <= 0L
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        box.addView(progressLabel)
        box.addView(progressBar)

        var activeCall: Call? = null
        val progressDialog = MaterialAlertDialogBuilder(context)
            .setTitle("Updating to ${release.tagName}")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancel") { d, _ ->
                activeCall?.cancel()
                d.dismiss()
            }
            .create()
        progressDialog.show()

        val req = Request.Builder()
            .url(asset.downloadUrl)
            .header("User-Agent", "AppCoder-Android")
            .get()
            .build()

        val call = downloadClient.newCall(req)
        activeCall = call

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                mainHandler.post {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body
                if (!response.isSuccessful || body == null) {
                    body?.close()
                    mainHandler.post {
                        if (progressDialog.isShowing) progressDialog.dismiss()
                        Toast.makeText(context, "Download failed (HTTP ${response.code}).", Toast.LENGTH_LONG).show()
                    }
                    return
                }

                try {
                    val updatesDir = File(context.cacheDir, "appcoder_updates").apply { mkdirs() }
                    updatesDir.listFiles()?.forEach { it.delete() }
                    val outFile = File(updatesDir, asset.name)

                    val totalBytes = body.contentLength().takeIf { it > 0L } ?: asset.sizeBytes
                    var downloaded = 0L
                    var lastUiUpdate = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(outFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                if (call.isCanceled()) {
                                    outFile.delete()
                                    return
                                }
                                output.write(buf, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdate >= 120L) {
                                    lastUiUpdate = now
                                    val dlMb = downloaded / (1024.0 * 1024.0)
                                    val totMb = totalBytes / (1024.0 * 1024.0)
                                    val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                                    mainHandler.post {
                                        if (totalBytes > 0L) {
                                            progressBar.isIndeterminate = false
                                            progressBar.progress = pct
                                            progressLabel.text = String.format(
                                                Locale.US,
                                                "Downloading %s — %.1f / %.1f MB (%d%%)",
                                                asset.name, dlMb, totMb, pct
                                            )
                                        } else {
                                            progressLabel.text = String.format(
                                                Locale.US,
                                                "Downloading %s — %.1f MB",
                                                asset.name, dlMb
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Save pending release notes so they display immediately after reopening the updated app
                    settings.pendingWhatsNewVersion = release.tagName
                    settings.pendingWhatsNewNotes = release.releaseNotes
                    if (release.releaseNotes.isNotBlank()) {
                        settings.lastInstalledReleaseNotes = release.releaseNotes
                    }

                    mainHandler.post {
                        if (progressDialog.isShowing) progressDialog.dismiss()
                        launchApkInstaller(context, outFile)
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        if (progressDialog.isShowing) progressDialog.dismiss()
                        Toast.makeText(context, "Could not save update APK: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                } finally {
                    body.close()
                }
            }
        })
    }

    private fun launchApkInstaller(context: Context, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.providers.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
        } catch (e: Exception) {
            Toast.makeText(context, "Could not launch installer: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openInBrowser(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}