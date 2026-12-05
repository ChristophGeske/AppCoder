package com.itsaky.androidide.dialogs.ai

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import com.blankj.utilcode.util.UriUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

object ApkShareHelper {

    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val CACHE_DIR_NAME = ".shareable_apk"

    private fun safeFileName(appName: String, versionKey: String?): String {
        val base = appName.trim().replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "AppCoderApp" }
        val ver = versionKey?.trim()?.replace(Regex("[^A-Za-z0-9_-]"), "")?.takeIf { it.isNotBlank() }
        return if (ver != null) "${base}_${ver}_shareable.apk" else "${base}_shareable.apk"
    }

    /**
     * Returns a previously built clean (no-Dev-Bridge) APK for a verified version, if present.
     */
    fun getCachedShareableApk(projectsBaseDir: File?, appName: String, versionKey: String): File? {
        if (projectsBaseDir == null || appName.isBlank() || !versionKey.startsWith("_v")) return null
        val verDir = File(projectsBaseDir, "${appName}${versionKey}")
        val cached = File(File(verDir, CACHE_DIR_NAME), safeFileName(appName, versionKey))
        return cached.takeIf { it.exists() && it.isFile && it.length() > 0L }
    }

    /**
     * Copies a freshly compiled clean APK into the version's cache folder so future shares are instant.
     */
    fun cacheShareableApk(
        builtApk: File,
        projectsBaseDir: File?,
        appName: String,
        versionKey: String?
    ): File {
        if (projectsBaseDir == null || appName.isBlank() || versionKey.isNullOrBlank() || !versionKey.startsWith("_v")) {
            return builtApk
        }
        return try {
            val verDir = File(projectsBaseDir, "${appName}${versionKey}")
            if (!verDir.exists()) return builtApk
            val cacheDir = File(verDir, CACHE_DIR_NAME).apply { mkdirs() }
            val target = File(cacheDir, safeFileName(appName, versionKey))
            builtApk.copyTo(target, overwrite = true)
            target
        } catch (_: Exception) {
            builtApk
        }
    }

    /**
     * Exports the APK to Downloads/AppCoder/ using MediaStore on Android 10+ (no extra permissions needed).
     * Returns Pair(contentUri, humanReadableLocation) or null on failure.
     */
    fun saveApkToDownloads(
        context: Context,
        apkFile: File,
        appName: String,
        versionKey: String?
    ): Pair<Uri, String>? {
        val fileName = safeFileName(appName, versionKey)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME_TYPE)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AppCoder")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    apkFile.inputStream().use { input -> input.copyTo(out) }
                } ?: return null

                val finishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, finishValues, null, null)
                uri to "Downloads/AppCoder/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "AppCoder"
                ).apply { mkdirs() }
                val dest = File(downloadsDir, fileName)
                apkFile.copyTo(dest, overwrite = true)
                UriUtils.file2Uri(dest) to dest.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Opens the Android Sharesheet (WhatsApp, Telegram, Quick Share, Drive, etc.) with a content:// URI.
     */
    fun shareApk(
        context: Context,
        apkFile: File,
        appName: String,
        versionKey: String?
    ) {
        val exported = saveApkToDownloads(context, apkFile, appName, versionKey)
        val shareUri = exported?.first ?: runCatching { UriUtils.file2Uri(apkFile) }.getOrNull()
        if (shareUri == null) {
            Toast.makeText(context, "Could not prepare APK for sharing.", Toast.LENGTH_LONG).show()
            return
        }

        val fileName = safeFileName(appName, versionKey)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = APK_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, "$appName APK")
            putExtra(Intent.EXTRA_TITLE, fileName)
            clipData = ClipData.newRawUri(fileName, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val chooser = Intent.createChooser(sendIntent, "Share $fileName").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    /**
     * Clean dialog shown once a shareable (no-Dev-Bridge) APK is ready.
     */
    fun showShareReadyDialog(
        context: Context,
        apkFile: File,
        appName: String,
        versionKey: String?
    ) {
        val sizeMb = String.format(java.util.Locale.US, "%.1f MB", apkFile.length() / (1024.0 * 1024.0))
        val verSuffix = versionKey?.let { " ($it)" } ?: ""

        MaterialAlertDialogBuilder(context)
            .setTitle("📤 Shareable APK Ready")
            .setMessage(
                "Clean APK for '$appName'$verSuffix is ready ($sizeMb).\n\n" +
                        "• No Dev Bridge: The floating 'AI Fix' button and AppCoder hooks were removed so it runs cleanly on any friend's Android phone.\n" +
                        "• Sending tip: Works directly with WhatsApp, Telegram, Quick Share, and Google Drive. (Note: Gmail blocks raw .apk attachments — use WhatsApp or Drive instead.)\n" +
                        "• Installing on a friend's phone: They simply tap the received file and allow 'Install unknown apps' once."
            )
            .setPositiveButton("📤 Share APK") { _, _ ->
                shareApk(context, apkFile, appName, versionKey)
            }
            .setNeutralButton("💾 Save to Downloads") { _, _ ->
                val saved = saveApkToDownloads(context, apkFile, appName, versionKey)
                val msg = if (saved != null) {
                    "Saved to ${saved.second}"
                } else {
                    "Failed to save APK to Downloads."
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}