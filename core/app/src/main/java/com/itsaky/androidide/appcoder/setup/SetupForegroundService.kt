package com.itsaky.androidide.appcoder.setup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.itsaky.androidide.R
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.utils.Environment

class SetupForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        private const val CHANNEL_ID = "appcoder_background_setup"
        private const val ONGOING_NOTIFICATION_ID = 4410
        private const val COMPLETE_NOTIFICATION_ID = 4411
        private const val MAX_WAKELOCK_MS = 25L * 60L * 1000L

        private const val ACTION_START_OR_UPDATE = "com.itsaky.androidide.action.SETUP_BG_START"
        private const val ACTION_COMPLETE = "com.itsaky.androidide.action.SETUP_BG_COMPLETE"
        private const val ACTION_STOP = "com.itsaky.androidide.action.SETUP_BG_STOP"
        private const val EXTRA_STATUS = "extra_status"

        fun startOrUpdate(context: Context, statusText: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SetupForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_STATUS, statusText)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun completeWithNotification(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SetupForegroundService::class.java).apply {
                action = ACTION_COMPLETE
            }
            runCatching {
                appCtx.startService(intent)
            }.onFailure {
                postSetupCompleteNotification(appCtx)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, SetupForegroundService::class.java))
            }
        }

        fun postSetupCompleteNotification(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            ensureChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val openIntent = FileEditorActivity.newIntent(
                context,
                Environment.PROJECTS_DIR.absolutePath
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                COMPLETE_NOTIFICATION_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("✅ AppCoder Setup Complete")
                .setContentText("Toolchain & build cache ready! Tap to describe and build your app.")
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "Android SDK, JDK 17, and the initial Gradle build cache are ready. Tap to open AppCoder and start building your app."
                    )
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(COMPLETE_NOTIFICATION_ID, notification)
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "AppCoder Setup & Cache",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Keeps initial SDK & build-cache setup running in the background."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_COMPLETE -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                postSetupCompleteNotification(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val status = intent?.getStringExtra(EXTRA_STATUS)
                    ?: "Setting up Android SDK & build cache (~10 min). You can switch apps — we'll notify you when ready."
                acquireWakeLockIfNeeded()
                ensureChannel(this)
                val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("⚙️ AppCoder Initial Setup Running")
                    .setContentText(status)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(status))
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(
                        this,
                        ONGOING_NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(ONGOING_NOTIFICATION_ID, notification)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLockIfNeeded() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AppCoder:InitialSetup").apply {
                setReferenceCounted(false)
                acquire(MAX_WAKELOCK_MS)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }
}