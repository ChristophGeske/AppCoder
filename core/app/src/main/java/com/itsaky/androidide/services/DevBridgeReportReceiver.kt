/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.itsaky.androidide.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.itsaky.androidide.R
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.utils.Environment

class DevBridgeReportReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_DEV_BRIDGE_REPORT = "com.itsaky.androidide.ACTION_DEV_BRIDGE_REPORT"
        const val CRASH_CHANNEL_ID = "appcoder_dev_bridge_crash"
        const val CRASH_NOTIFICATION_ID = 4402

        private const val MAX_APP_NAME_CHARS = 80
        private const val MAX_STACK_CHARS = 3500
        private const val MAX_LOGCAT_CHARS = 2500

        fun cancelCrashNotification(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(CRASH_NOTIFICATION_ID)
            } catch (_: Throwable) {}
        }

        internal fun sanitizeAppName(raw: String?): String {
            return raw.orEmpty()
                .replace(Regex("[\\r\\n/\\\\]"), "")
                .trim()
                .take(MAX_APP_NAME_CHARS)
                .ifBlank { "Your App" }
        }

        internal fun formatCrashReport(appName: String, rawStack: String?, rawLogcat: String?): String {
            val safeStack = rawStack.orEmpty().trim().take(MAX_STACK_CHARS)
            val safeLogcat = rawLogcat.orEmpty().trim().takeLast(MAX_LOGCAT_CHARS)
            return buildString {
                append("Runtime crash in $appName:\n\n")
                append("=== CRASH STACK TRACE ===\n")
                append(safeStack.ifBlank { "Unhandled runtime exception (empty stack trace)" })
                if (safeLogcat.isNotBlank()) {
                    append("\n\n=== RECENT LOGCAT ===\n")
                    append(safeLogcat)
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_DEV_BRIDGE_REPORT) return
        val isCrash = intent.getBooleanExtra("EXTRA_IS_RUNTIME_CRASH", false)
        if (!isCrash) return

        val appName = sanitizeAppName(intent.getStringExtra("EXTRA_PREFILL_APP_NAME"))
        val rawStack = intent.getStringExtra("EXTRA_RUNTIME_CRASH_STACK")
        val rawLogcat = intent.getStringExtra("EXTRA_RUNTIME_LOGCAT")
        val crashReport = formatCrashReport(appName, rawStack, rawLogcat)
        val headline = rawStack.orEmpty().lines().firstOrNull { it.isNotBlank() }?.take(100)
            ?: "App crashed at runtime"

        val settings = AppCoderSettingsStore(context)
        settings.lastAppName = appName
        settings.markTempFailedVersion(appName, crashReport)

        val openAiIntent = FileEditorActivity.newIntent(
            context,
            Environment.PROJECTS_DIR.absolutePath
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(FileEditorActivity.EXTRA_PREFILL_APP_NAME, appName)
            putExtra(FileEditorActivity.EXTRA_PREFILL_ERROR_TEXT, crashReport)
            putExtra("EXTRA_FROM_DEV_BRIDGE", true)
            putExtra("EXTRA_IS_RUNTIME_CRASH", true)
            putExtra("EXTRA_RUNTIME_CRASH_STACK", rawStack.orEmpty().take(MAX_STACK_CHARS))
            putExtra("EXTRA_RUNTIME_LOGCAT", rawLogcat.orEmpty().takeLast(MAX_LOGCAT_CHARS))
        }

        showCrashNotification(context, appName, headline, openAiIntent)

        // If overlay permission is granted (or Android < 10), jump straight to Fix Error even from background
        val canLaunchDirectly = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                Settings.canDrawOverlays(context)
        if (canLaunchDirectly) {
            runCatching { context.startActivity(openAiIntent) }
        }
    }

    private fun showCrashNotification(
        context: Context,
        appName: String,
        headline: String,
        openAiIntent: Intent
    ) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CRASH_CHANNEL_ID,
                    "AppCoder Runtime Crashes",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Captures crashes from generated apps even when background launch is blocked."
                    enableVibration(true)
                }
                nm.createNotificationChannel(channel)
            }

            val pendingIntent = PendingIntent.getActivity(
                context,
                CRASH_NOTIFICATION_ID,
                openAiIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CRASH_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("💥 $appName crashed — Tap to AI Fix")
                .setContentText(headline)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$headline\n\nSaved to AppCoder's Error Box."))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(CRASH_NOTIFICATION_ID, notification)
        } catch (_: Throwable) {}
    }
}