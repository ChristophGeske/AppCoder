package com.itsaky.androidide.appcoder.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.util.Locale

data class DeviceTargetProfile(
    val deviceModel: String,
    val androidRelease: String,
    val sdkInt: Int,
    val primaryAbi: String,
    val totalRamGb: Double?,
    val screenResolution: String,
    val densityDpi: Int
)

object DeviceTargetInfoProvider {

    fun captureProfile(context: Context): DeviceTargetProfile {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val fullModel = when {
            manufacturer.isBlank() -> model.ifBlank { "Android Device" }
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "${manufacturer.replaceFirstChar { it.uppercase(Locale.US) }} $model"
        }

        val ramGb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            if (am != null) {
                am.getMemoryInfo(memInfo)
                memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
            } else null
        }.getOrNull()

        val dm = context.resources.displayMetrics
        val resolution = "${dm.widthPixels}x${dm.heightPixels}px"
        val abi = Build.SUPPORTED_ABIS?.firstOrNull().orEmpty().ifBlank { "arm64-v8a" }

        return DeviceTargetProfile(
            deviceModel = fullModel,
            androidRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { "14" },
            sdkInt = Build.VERSION.SDK_INT,
            primaryAbi = abi,
            totalRamGb = ramGb,
            screenResolution = resolution,
            densityDpi = dm.densityDpi
        )
    }

    fun formatPromptContext(profile: DeviceTargetProfile): String {
        val ramPart = profile.totalRamGb?.let {
            String.format(Locale.US, ", %.1f GB RAM", it)
        }.orEmpty()

        return buildString {
            appendLine("TARGET DEVICE & ANDROID OS (Optimize code & Gradle settings for this phone):")
            appendLine("- Device: ${profile.deviceModel} (${profile.primaryAbi}$ramPart, ${profile.screenResolution} @ ${profile.densityDpi}dpi)")
            appendLine("- Installed Android OS: Android ${profile.androidRelease} (API ${profile.sdkInt})")
            appendLine("- Optimization & Compatibility Rule: Adapt APIs, permissions, and UI layout to run reliably and smoothly on Android ${profile.androidRelease} (API ${profile.sdkInt}). You may raise `minSdk` in `app/build.gradle(.kts)` (e.g., to API 26–${profile.sdkInt}) when doing so avoids legacy workarounds or improves stability and performance.")
        }.trimEnd()
    }

    fun buildPromptContext(context: Context): String =
        formatPromptContext(captureProfile(context))
}