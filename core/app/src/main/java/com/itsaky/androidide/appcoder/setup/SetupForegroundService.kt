package com.itsaky.androidide.appcoder.setup

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.blankj.utilcode.util.ResourceUtils
import com.blankj.utilcode.util.ZipUtils
import com.itsaky.androidide.R
import com.itsaky.androidide.app.configuration.IJdkDistributionProvider
import com.itsaky.androidide.dialogs.FileEditorActivity
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.GradleCacheWarmupLauncher
import com.itsaky.androidide.dialogs.ai.OnboardingToolchainValidator
import com.itsaky.androidide.managers.ToolsManager
import com.itsaky.androidide.preferences.internal.GeneralPreferences
import com.itsaky.androidide.tooling.api.LogSenderConfig.PROPERTY_LOGSENDER_ENABLED
import com.itsaky.androidide.utils.Environment
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SetupForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("SetupForegroundService"))
    private var warmupJob: Job? = null
    private var verifyJob: Job? = null
    private var step1WatcherJob: Job? = null
    private var activeProcess: Process? = null

    @Volatile
    private var currentProgressPercent: Int = 5

    private val idesetupFinishedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_IDESETUP_FINISHED) return
            val exitStatus = intent.getIntExtra("extra_exit_status", -1)
            appendTrace("Broadcast received: ACTION_IDESETUP_FINISHED (exitStatus=$exitStatus)")
            updateOngoingNotification("Step 1/2 complete — verifying SDK & starting build cache...", 50)
            verifyToolchainAndStartWarmupInBackground()
        }
    }

    override fun onCreate() {
        super.onCreate()
        appendTrace("Service onCreate() — registering idesetup receiver")
        ContextCompat.registerReceiver(
            this,
            idesetupFinishedReceiver,
            IntentFilter(ACTION_IDESETUP_FINISHED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun appendTrace(message: String) {
        Log.i(TAG, message)
        runCatching {
            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            File(filesDir, "setup_bg_trace.log").appendText("[$ts] $message\n")
        }
    }

    companion object {
        private const val TAG = "SetupForegroundService"
        private const val ONGOING_CHANNEL_ID = "appcoder_background_setup"
        private const val COMPLETE_CHANNEL_ID = "appcoder_setup_complete_alerts_v2"
        private const val ONGOING_NOTIFICATION_ID = 4410
        private const val COMPLETE_NOTIFICATION_ID = 4412
        private const val MAX_WAKELOCK_MS = 30L * 60L * 1000L
        private const val MAX_WARMUP_BUILD_MS = 18L * 60L * 1000L

        private const val ACTION_START_OR_UPDATE = "com.itsaky.androidide.action.SETUP_BG_START"
        private const val ACTION_IDESETUP_FINISHED = "com.itsaky.androidide.action.SETUP_BG_IDESETUP_DONE"
        private const val ACTION_RUN_HEADLESS_WARMUP = "com.itsaky.androidide.action.SETUP_BG_HEADLESS_WARMUP"
        private const val ACTION_COMPLETE = "com.itsaky.androidide.action.SETUP_BG_COMPLETE"
        private const val ACTION_STOP = "com.itsaky.androidide.action.SETUP_BG_STOP"
        private const val EXTRA_STATUS = "extra_status"
        private const val EXTRA_PROJECTS_DIR = "extra_projects_dir"
        private const val EXTRA_WATCH_IDESETUP = "extra_watch_idesetup"
        private const val IDESETUP_SENTINEL_NAME = ".idesetup_done"

        private val _isWarmupRunningLive = MutableLiveData(false)
        val isWarmupRunningLive: LiveData<Boolean> get() = _isWarmupRunningLive

        @Volatile
        var isWarmupRunning: Boolean = false
            private set

        private fun setWarmupRunning(running: Boolean) {
            isWarmupRunning = running
            _isWarmupRunningLive.postValue(running)
        }

        fun startOrUpdate(
            context: Context,
            statusText: String,
            watchIdesetupCompletion: Boolean = false
        ) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SetupForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_STATUS, statusText)
                putExtra(EXTRA_WATCH_IDESETUP, watchIdesetupCompletion)
            }
            runCatching { ContextCompat.startForegroundService(appCtx, intent) }
        }

        fun onIdesetupTerminalFinished(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SetupForegroundService::class.java).apply {
                action = ACTION_IDESETUP_FINISHED
            }
            runCatching { ContextCompat.startForegroundService(appCtx, intent) }
        }

        fun startHeadlessGradleWarmup(context: Context, projectsBaseDirPath: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SetupForegroundService::class.java).apply {
                action = ACTION_RUN_HEADLESS_WARMUP
                putExtra(EXTRA_PROJECTS_DIR, projectsBaseDirPath)
            }
            runCatching { ContextCompat.startForegroundService(appCtx, intent) }
        }

        fun completeWithNotification(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, SetupForegroundService::class.java).apply {
                action = ACTION_COMPLETE
            }
            runCatching { appCtx.startService(intent) }
                .onFailure { postSetupCompleteNotification(appCtx) }
        }

        fun stop(context: Context) {
            setWarmupRunning(false)
            val appCtx = context.applicationContext
            runCatching { appCtx.stopService(Intent(appCtx, SetupForegroundService::class.java)) }
        }

        fun postSetupCompleteNotification(context: Context) {
            if (!hasNotificationPermission(context)) return

            ensureChannels(context)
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

            val notification = NotificationCompat.Builder(context, COMPLETE_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("✅ AppCoder Setup Complete")
                .setContentText("SDK & build cache ready! Tap to describe and build your app.")
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "Android SDK, JDK 17, and the initial Gradle build cache are ready. Tap to open AppCoder and start building your app."
                    )
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(COMPLETE_NOTIFICATION_ID, notification)
        }

        private fun postWarmupFailedNotification(context: Context, title: String, shortReason: String) {
            if (!hasNotificationPermission(context)) return

            ensureChannels(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val openIntent = FileEditorActivity.newIntent(
                context,
                Environment.PROJECTS_DIR.absolutePath
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                COMPLETE_NOTIFICATION_ID + 1,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, COMPLETE_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(shortReason)
                .setStyle(NotificationCompat.BigTextStyle().bigText(shortReason))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(COMPLETE_NOTIFICATION_ID, notification)
        }

        private fun hasNotificationPermission(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        }

        private fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                val ongoingChannel = NotificationChannel(
                    ONGOING_CHANNEL_ID,
                    "AppCoder Setup Progress",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress while initial SDK & build-cache setup runs in the background."
                }
                nm.createNotificationChannel(ongoingChannel)

                val completeChannel = NotificationChannel(
                    COMPLETE_CHANNEL_ID,
                    "AppCoder Setup Ready Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Pop-up alert when AppCoder finishes initial setup and is ready to build."
                    enableVibration(true)
                    enableLights(true)
                }
                nm.createNotificationChannel(completeChannel)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_COMPLETE -> {
                finishAndNotifySuccess()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                cancelActiveWarmup()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_IDESETUP_FINISHED -> {
                promoteForeground("Step 1/2 complete — verifying SDK & starting build cache...", 50)
                verifyToolchainAndStartWarmupInBackground()
                return START_STICKY
            }
            ACTION_RUN_HEADLESS_WARMUP -> {
                promoteForeground(
                    "Step 2/2: Pre-warming Gradle build cache in the background (~3–5 min).",
                    50
                )
                launchHeadlessWarmupBuild()
                return START_STICKY
            }
            else -> {
                val watchStep1 = intent?.getBooleanExtra(EXTRA_WATCH_IDESETUP, false) == true
                if (watchStep1) currentProgressPercent = 5
                val status = intent?.getStringExtra(EXTRA_STATUS)
                    ?: "Setting up Android SDK & build cache. You can switch apps — we'll notify you when ready."
                promoteForeground(status, currentProgressPercent)
                if (watchStep1) {
                    startStep1SentinelWatcher()
                }
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        appendTrace("Service onDestroy()")
        runCatching { unregisterReceiver(idesetupFinishedReceiver) }
        cancelActiveWarmup()
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startStep1SentinelWatcher() {
        step1WatcherJob?.cancel()
        val sentinelFile = File(filesDir, IDESETUP_SENTINEL_NAME)
        appendTrace("Started background Step 1/2 sentinel watcher (${sentinelFile.name})")

        step1WatcherJob = serviceScope.launch {
            var lastReportedPct = -1
            while (isActive) {
                if (sentinelFile.exists()) {
                    delay(300L)
                    val exitCode = runCatching { sentinelFile.readText().trim() }.getOrDefault("?")
                    runCatching { sentinelFile.delete() }
                    appendTrace("Background sentinel detected! idesetup exited with code=$exitCode")
                    updateOngoingNotification("Step 1/2 complete — verifying SDK & starting build cache...", 50)
                    verifyToolchainAndStartWarmupInBackground()
                    break
                }

                val (step1Pct, step1Msg) = computeStep1ProgressFromDisk()
                if (step1Pct != lastReportedPct) {
                    lastReportedPct = step1Pct
                    updateOngoingNotification(step1Msg, step1Pct)
                }
                delay(2000L)
            }
        }
    }

    private fun computeStep1ProgressFromDisk(): Pair<Int, String> {
        val usrDir = File(filesDir, "usr")
        val androidHome = Environment.ANDROID_HOME
        val hasShell = File(usrDir, "bin/bash").isFile || File(usrDir, "bin/apt").isFile
        val hasJdk = resolveJavaHome(emptyMap()) != null
        val hasTools = File(androidHome, "platform-tools").isDirectory || File(androidHome, "cmdline-tools").isDirectory
        val hasPlatform34 = File(androidHome, "platforms/android-34").isDirectory
        val hasBuildTools = File(androidHome, "build-tools").listFiles()?.isNotEmpty() == true

        return when {
            hasJdk && hasPlatform34 && hasBuildTools ->
                46 to "Step 1/2: Finalizing Android SDK 34 & JDK 17..."
            hasJdk && hasPlatform34 ->
                38 to "Step 1/2: Installing Android Build Tools..."
            hasJdk && hasTools ->
                30 to "Step 1/2: Downloading Android SDK Platform 34..."
            hasJdk ->
                22 to "Step 1/2: JDK 17 installed — setting up Android SDK..."
            hasShell ->
                12 to "Step 1/2: Installing JDK 17 & base tools..."
            else ->
                5 to "Step 1/2: Starting JDK 17 & Android SDK setup..."
        }
    }

    private fun verifyToolchainAndStartWarmupInBackground() {
        step1WatcherJob?.cancel()
        step1WatcherJob = null
        if (isWarmupRunning || warmupJob?.isActive == true || verifyJob?.isActive == true) return
        val settings = AppCoderSettingsStore(this)

        verifyJob = serviceScope.launch {
            Log.i(TAG, "idesetup finished — verifying JDK & SDK in background...")
            runCatching { IJdkDistributionProvider.getInstance().loadDistributions() }
            val installedJdks = runCatching {
                IJdkDistributionProvider.getInstance().installedDistributions.size
            }.getOrDefault(0)
            val fallbackJdkCount = if (installedJdks > 0) installedJdks else if (resolveJavaHome(emptyMap()) != null) 1 else 0

            val toolchain = OnboardingToolchainValidator.inspect(
                installedJdkCount = fallbackJdkCount,
                androidHome = Environment.ANDROID_HOME
            )
            appendTrace("Toolchain check: complete=${toolchain.isComplete}, jdks=$fallbackJdkCount, missing=${toolchain.missingComponents}")

            if (!toolchain.isComplete) {
                Log.w(TAG, "idesetup exited with incomplete toolchain: ${toolchain.missingComponents}")
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                postWarmupFailedNotification(
                    this@SetupForegroundService,
                    "⚠️ AppCoder Setup Incomplete",
                    "Missing: ${toolchain.missingComponents.joinToString(", ")}. Tap to open AppCoder and retry."
                )
                stopSelf()
                return@launch
            }

            val cacheDir = GradleCacheWarmupLauncher.resolveDefaultGradleCacheDir(Environment.ANDROID_HOME)
            val needsWarmup = GradleCacheWarmupLauncher.shouldAutoStartWarmup(
                settings = settings,
                projectsBaseDir = Environment.PROJECTS_DIR,
                hasStoragePermission = true,
                gradleCacheDir = cacheDir
            )
            appendTrace("Warmup decision: needsWarmup=$needsWarmup (cacheWarmedUp=${settings.gradleCacheWarmedUp}, autoTriggered=${settings.autoWarmupTriggeredOnce})")

            if (needsWarmup) {
                settings.autoWarmupTriggeredOnce = true
                launchHeadlessWarmupBuild()
            } else {
                GeneralPreferences.isFirstBuild = false
                finishAndNotifySuccess()
            }
        }
    }

    private fun promoteForeground(statusText: String, progressPercent: Int) {
        acquireWakeLockIfNeeded()
        ensureChannels(this)
        currentProgressPercent = progressPercent.coerceIn(0, 100)
        val notification = buildOngoingNotification(statusText, currentProgressPercent)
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

    private fun updateOngoingNotification(statusText: String, progressPercent: Int) {
        val nextPct = progressPercent.coerceIn(currentProgressPercent, 100)
        currentProgressPercent = nextPct
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(ONGOING_NOTIFICATION_ID, buildOngoingNotification(statusText, nextPct))
    }

    private fun buildOngoingNotification(statusText: String, progressPercent: Int): Notification {
        val clamped = progressPercent.coerceIn(0, 100)
        val openIntent = (packageManager.getLaunchIntentForPackage(packageName)
            ?: FileEditorActivity.newIntent(this, Environment.PROJECTS_DIR.absolutePath)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val pi = PendingIntent.getActivity(
            this,
            ONGOING_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, ONGOING_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("⚙️ AppCoder Setup ($clamped%)")
            .setContentText(statusText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, clamped, false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    private fun launchHeadlessWarmupBuild() {
        if (warmupJob?.isActive == true) return
        val settings = AppCoderSettingsStore(this)
        setWarmupRunning(true)

        warmupJob = serviceScope.launch {
            val internalWarmupParent = File(filesDir, "appcoder_warmup_tmp").apply { mkdirs() }
            val warmupRoot = File(internalWarmupParent, ".appcoder_warmup")
            val liveLogFile = File(filesDir, "last_warmup_build.log")
            val recentLogLines = ArrayDeque<String>()

            try {
                updateOngoingNotification("Step 2/2: Preparing throwaway cache project...", 52)
                val projectDir = GradleCacheWarmupLauncher.prepareWarmupProjectSync(
                    context = this@SetupForegroundService,
                    projectsBaseDir = internalWarmupParent
                )

                ensureGradleWrapperPresent(projectDir)
                val gradlew = File(projectDir, "gradlew")
                gradlew.setExecutable(true, false)

                val envMap = buildExecutionEnvironment()
                val shellBin = resolveShellBinary()
                val gradleUserHome = envMap["GRADLE_USER_HOME"]?.let { File(it) }
                    ?: Environment.ANDROID_HOME.parentFile?.let { File(it, ".gradle") }

                // Target the exact tasks that populate Gradle, Kotlin, AAPT2 & AndroidX dex transforms
                // without wasting time on debug signing or packaging a throwaway APK.
                val cmd = mutableListOf(
                    shellBin,
                    gradlew.absolutePath,
                    ":app:processDebugResources",
                    ":app:mergeExtDexDebug",
                    ":app:compileDebugKotlin",
                    "--no-daemon",
                    "--console=plain",
                    "--parallel",
                    "-Dorg.gradle.caching=true",
                    "-Dorg.gradle.vfs.watch=false",
                    "-Dkotlin.daemon.enabled=false",
                    "-Pkotlin.compiler.execution.strategy=in-process",
                    "-x", "lint",
                    "-x", "test"
                )
                if (Environment.INIT_SCRIPT.isFile) {
                    cmd.add("--init-script")
                    cmd.add(Environment.INIT_SCRIPT.absolutePath)
                }
                if (Environment.AAPT2.isFile) {
                    cmd.add("-Pandroid.aapt2FromMavenOverride=${Environment.AAPT2.absolutePath}")
                }
                cmd.add("-P${PROPERTY_LOGSENDER_ENABLED}=false")

                runCatching { liveLogFile.writeText("") }
                updateOngoingNotification("Step 2/2: Starting Gradle & downloading dependencies...", 55)
                appendTrace("Starting headless warmup build: ${cmd.joinToString(" ")}")

                // Redirect stdout/stderr to a file instead of a pipe so child daemons (e.g. aapt2)
                // can NEVER hold an open pipe FD and hang waitFor/readLine after Gradle exits.
                val pb = ProcessBuilder(cmd).apply {
                    directory(projectDir)
                    redirectErrorStream(true)
                    redirectOutput(liveLogFile)
                    environment().clear()
                    environment().putAll(envMap)
                }

                val process = pb.start()
                activeProcess = process

                val startedAtMs = System.currentTimeMillis()
                var fileOffset = 0L
                var sawFirstTask = false
                var timedOut = false
                var lastNotifiedPct = currentProgressPercent
                var lastNotifiedText = ""

                fun consumeNewLogLines() {
                    if (!liveLogFile.isFile) return
                    val length = liveLogFile.length()
                    if (length <= fileOffset) return
                    runCatching {
                        RandomAccessFile(liveLogFile, "r").use { raf ->
                            raf.seek(fileOffset)
                            val chunk = ByteArray((length - fileOffset).toInt().coerceAtMost(256 * 1024))
                            val read = raf.read(chunk)
                            if (read > 0) {
                                fileOffset += read
                                String(chunk, 0, read, Charsets.UTF_8).lineSequence().forEach { raw ->
                                    val line = raw.trim()
                                    if (line.isNotEmpty()) {
                                        if (recentLogLines.size >= 40) recentLogLines.removeFirst()
                                        recentLogLines.addLast(line)
                                        val mapped = mapGradleLineToProgress(line)
                                        if (mapped != null) {
                                            if (line.startsWith("> Task ")) sawFirstTask = true
                                            val (pct, label) = mapped
                                            if (pct > lastNotifiedPct || (pct == lastNotifiedPct && label != lastNotifiedText)) {
                                                lastNotifiedPct = pct
                                                lastNotifiedText = label
                                                updateOngoingNotification(label, pct)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                while (isActive && process.isAlive) {
                    consumeNewLogLines()

                    // Before tasks start, track real Maven artifact groups arriving in .gradle/caches/modules-2/files-2.1
                    if (!sawFirstTask && gradleUserHome != null) {
                        val mavenGroups = File(gradleUserHome, "caches/modules-2/files-2.1").list()?.size ?: 0
                        val hasWrapperDist = File(gradleUserHome, "wrapper/dists").list()?.isNotEmpty() == true
                        val dlPct = when {
                            mavenGroups > 0 -> (58 + (mavenGroups * 13) / 45).coerceIn(58, 71)
                            hasWrapperDist -> 57
                            else -> 55
                        }
                        if (dlPct > lastNotifiedPct) {
                            lastNotifiedPct = dlPct
                            lastNotifiedText = if (mavenGroups > 0) {
                                "Step 2/2: Downloading Android & Kotlin libraries ($mavenGroups cached)..."
                            } else {
                                "Step 2/2: Downloading Gradle build tools..."
                            }
                            updateOngoingNotification(lastNotifiedText, dlPct)
                        }
                    }

                    if (System.currentTimeMillis() - startedAtMs > MAX_WARMUP_BUILD_MS) {
                        timedOut = true
                        appendTrace("Headless warmup exceeded ${MAX_WARMUP_BUILD_MS / 60000} min timeout; terminating.")
                        runCatching { process.destroyForcibly() }
                        break
                    }
                    delay(1200L)
                }

                val exitCode = if (timedOut) -1 else process.waitFor()
                activeProcess = null
                consumeNewLogLines()
                val elapsedSec = (System.currentTimeMillis() - startedAtMs) / 1000L
                appendTrace("Headless warmup finished: exitCode=$exitCode elapsed=${elapsedSec}s timedOut=$timedOut")

                runCatching { warmupRoot.deleteRecursively() }

                val cacheDir = GradleCacheWarmupLauncher.resolveDefaultGradleCacheDir(Environment.ANDROID_HOME)
                if (exitCode == 0 || GradleCacheWarmupLauncher.hasPopulatedGradleCache(cacheDir)) {
                    settings.gradleCacheWarmedUp = true
                    settings.gradleCacheWarmupDismissed = true
                    settings.gradleCacheWarmupCancelledByUser = false
                    settings.autoWarmupTriggeredOnce = true
                    GeneralPreferences.isFirstBuild = false
                    updateOngoingNotification("Setup complete!", 100)
                    finishAndNotifySuccess()
                } else {
                    val lastError = recentLogLines.lastOrNull {
                        it.contains("FAILURE", ignoreCase = true) ||
                                it.contains("ERROR", ignoreCase = true) ||
                                it.contains("Exception", ignoreCase = true)
                    } ?: recentLogLines.lastOrNull() ?: if (timedOut) "timed out" else "exit code $exitCode"

                    setWarmupRunning(false)
                    settings.autoWarmupTriggeredOnce = false
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    postWarmupFailedNotification(
                        this@SetupForegroundService,
                        "⚠️ Initial Cache Warm-Up Interrupted",
                        "SDK is ready, but background cache build stopped: ${lastError.take(120)}"
                    )
                    stopSelf()
                }
            } catch (e: CancellationException) {
                runCatching { activeProcess?.destroyForcibly() }
                activeProcess = null
                runCatching { warmupRoot.deleteRecursively() }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Headless warmup build error", e)
                appendTrace("Headless warmup exception: ${e.message}")
                runCatching { warmupRoot.deleteRecursively() }
                setWarmupRunning(false)
                settings.autoWarmupTriggeredOnce = false
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                postWarmupFailedNotification(
                    this@SetupForegroundService,
                    "⚠️ Initial Cache Warm-Up Interrupted",
                    "SDK is ready, but background cache build hit an error: ${(e.message ?: "unexpected error").take(120)}"
                )
                stopSelf()
            }
        }
    }

    private fun mapGradleLineToProgress(line: String): Pair<Int, String>? {
        return when {
            line.startsWith("Downloading ") ->
                56 to "Step 2/2: Downloading Gradle distribution..."
            line.startsWith("Unzipping ") ->
                58 to "Step 2/2: Extracting Gradle distribution..."
            line.startsWith("> Task :app:generateDebugResources") || line.startsWith("> Task :app:preBuild") ->
                74 to "Step 2/2: Preparing Android resources..."
            line.startsWith("> Task :app:mergeDebugResources") ->
                77 to "Step 2/2: Caching AndroidX resources..."
            line.startsWith("> Task :app:parseDebugLocalResources") ->
                79 to "Step 2/2: Parsing local resources..."
            line.startsWith("> Task :app:checkDebugAarMetadata") ->
                81 to "Step 2/2: Checking Android library metadata..."
            line.startsWith("> Task :app:processDebugMainManifest") || line.startsWith("> Task :app:processDebugManifest") ->
                83 to "Step 2/2: Processing Android manifest..."
            line.startsWith("> Task :app:desugarDebugFileDependencies") ->
                86 to "Step 2/2: Desugaring Android libraries..."
            line.startsWith("> Task :app:mergeExtDexDebug") ->
                90 to "Step 2/2: Pre-dexing AndroidX libraries (biggest speedup)..."
            line.startsWith("> Task :app:processDebugResources") ->
                93 to "Step 2/2: Caching AAPT2 resource compiler..."
            line.startsWith("> Task :app:compileDebugKotlin") ->
                96 to "Step 2/2: Warming up Kotlin compiler..."
            line.startsWith("BUILD SUCCESSFUL") ->
                99 to "Step 2/2: Cleaning up temporary project..."
            else -> null
        }
    }

    private fun buildExecutionEnvironment(): HashMap<String, String> {
        val shellEnv = TermuxShellEnvironment().getEnvironment(this, false)
        val envMap = HashMap<String, String>(shellEnv)

        val usrDir = File(filesDir, "usr")
        val usrBin = File(usrDir, "bin").absolutePath
        val usrLib = File(usrDir, "lib").absolutePath

        envMap["PREFIX"] = usrDir.absolutePath
        val existingLd = envMap["LD_LIBRARY_PATH"].orEmpty()
        envMap["LD_LIBRARY_PATH"] = if (existingLd.contains(usrLib)) existingLd else listOf(usrLib, existingLd).filter { it.isNotBlank() }.joinToString(":")

        val androidHome = Environment.ANDROID_HOME
        envMap["ANDROID_HOME"] = androidHome.absolutePath
        envMap["ANDROID_SDK_ROOT"] = androidHome.absolutePath
        androidHome.parentFile?.let { homeDir ->
            envMap["HOME"] = homeDir.absolutePath
            envMap["GRADLE_USER_HOME"] = File(homeDir, ".gradle").absolutePath
        }

        val pathParts = mutableListOf<String>()
        val javaHome = resolveJavaHome(envMap)
        if (javaHome != null) {
            envMap["JAVA_HOME"] = javaHome.absolutePath
            pathParts.add(File(javaHome, "bin").absolutePath)
        }
        pathParts.add(usrBin)
        envMap["PATH"]?.takeIf { it.isNotBlank() }?.let { pathParts.add(it) }
        envMap["PATH"] = pathParts.distinct().joinToString(":")

        Environment.mkdirIfNotExits(Environment.TMP_DIR)
        envMap["TMPDIR"] = Environment.TMP_DIR.absolutePath
        return envMap
    }

    private fun resolveShellBinary(): String {
        val usrDir = File(filesDir, "usr")
        val candidates = listOf(
            File(usrDir, "bin/bash"),
            File(usrDir, "bin/sh")
        )
        return candidates.firstOrNull { it.isFile && it.canExecute() }?.absolutePath ?: "/system/bin/sh"
    }

    private fun ensureGradleWrapperPresent(projectDir: File) {
        val gradlew = File(projectDir, "gradlew")
        val jar = File(projectDir, "gradle/wrapper/gradle-wrapper.jar")
        val props = File(projectDir, "gradle/wrapper/gradle-wrapper.properties")
        if (gradlew.isFile && jar.isFile && props.isFile) return

        Environment.mkdirIfNotExits(Environment.TMP_DIR)
        val extracted = File(Environment.TMP_DIR, "gradle-wrapper.zip")
        if (ResourceUtils.copyFileFromAssets(ToolsManager.getCommonAsset("gradle-wrapper.zip"), extracted.absolutePath)) {
            runCatching { ZipUtils.unzipFile(extracted, projectDir) }
        }
    }

    private fun resolveJavaHome(envMap: Map<String, String>): File? {
        envMap["JAVA_HOME"]?.takeIf { it.isNotBlank() }?.let { raw ->
            val f = File(raw)
            if (File(f, "bin/java").isFile) return f
        }

        val usrDir = File(filesDir, "usr")
        val candidates = listOf(
            File(usrDir, "opt/openjdk"),
            File(usrDir, "lib/jvm/java-17-openjdk"),
            File(usrDir, "lib/jvm/openjdk-17")
        )
        for (c in candidates) {
            if (File(c, "bin/java").isFile) return c
        }

        val jvmParent = File(usrDir, "lib/jvm")
        if (jvmParent.isDirectory) {
            jvmParent.listFiles()?.firstOrNull { it.isDirectory && File(it, "bin/java").isFile }?.let {
                return it
            }
        }
        return null
    }

    private fun finishAndNotifySuccess() {
        appendTrace("Setup complete! Posting high-priority notification and stopping foreground service.")
        setWarmupRunning(false)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ONGOING_NOTIFICATION_ID)
        postSetupCompleteNotification(this)
        stopSelf()
    }

    private fun cancelActiveWarmup() {
        setWarmupRunning(false)
        runCatching { activeProcess?.destroyForcibly() }
        activeProcess = null
        step1WatcherJob?.cancel()
        step1WatcherJob = null
        verifyJob?.cancel()
        verifyJob = null
        warmupJob?.cancel()
        warmupJob = null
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