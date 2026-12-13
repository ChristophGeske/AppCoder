package com.itsaky.androidide.appcoder.icons

import java.io.File

object AppIconPromptGuide {

    fun renderForPrompt(
        existingProjectAssets: List<String>,
        isModifyingExistingProject: Boolean
    ): String {
        val drawableImages = existingProjectAssets.filter { path ->
            path.startsWith("app/src/main/res/drawable", ignoreCase = true) &&
                    !path.endsWith("ic_launcher_foreground.xml", ignoreCase = true) &&
                    !path.endsWith("ic_launcher_background.xml", ignoreCase = true)
        }

        return buildString {
            appendLine("APP LOGO / LAUNCHER ICON DESIGN (EDITABLE ANDROID VECTOR XML):")
            if (drawableImages.isNotEmpty()) {
                appendLine("- User-imported drawable assets currently in project: ${drawableImages.joinToString(", ")}")
                appendLine("- IF the user's description indicates one of these imported images is the app logo/icon: use that drawable directly as `@drawable/<name>` inside `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` (with a matching `ic_launcher_background.xml`). Do NOT overwrite their imported image.")
                appendLine("- OTHERWISE (no image is designated as the app logo): design a custom vector logo as described below.")
            } else {
                appendLine("- No user logo image was provided. Design a clean, modern, app-specific launcher logo in editable Android Vector XML.")
            }

            if (isModifyingExistingProject) {
                appendLine("- When modifying an existing app: keep its existing custom logo unless the user asks to create or change the logo/icon, or the project still uses the default template icon.")
            }

            appendLine("- Required files for a custom vector logo (output via normal `filesToWrite` / `===FILE: ...===`):")
            appendLine("  1. `app/src/main/res/drawable/ic_launcher_background.xml` — `<vector>` (`108dp x 108dp`, `viewportWidth=\"108\"`, `viewportHeight=\"108\"`) with a rich theme-matching background.")
            appendLine("  2. `app/src/main/res/drawable/ic_launcher_foreground.xml` — `<vector>` (`108dp x 108dp`, `viewportWidth=\"108\"`, `viewportHeight=\"108\"`) with crisp geometric `<path>` artwork centered inside the `21..87` safe zone (66x66 center) so circular/squircle launchers never clip it.")
            appendLine("  3. `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` and `app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml` linking `@drawable/ic_launcher_background` and `@drawable/ic_launcher_foreground`.")
            appendLine("- STRICT ANDROID VECTOR RULES: Use ONLY Android `<vector>`, `<group>`, `<path android:pathData=\"...\" android:fillColor=\"#RRGGBB\"/>`, and `<clip-path>` with `xmlns:android=\"http://schemas.android.com/apk/res/android\"`. NEVER use web SVG tags (`<svg>`, `<circle>`, `<rect>`, `<polygon>`, `<line>`, `<defs>`).")
        }
    }

    /**
     * Ensures an AI-generated vector logo in `res/drawable/` is never shadowed by the
     * template's `res/drawable-v24/ic_launcher_foreground.xml` and that adaptive icon
     * XML wrappers in `res/mipmap-anydpi-v26/` point to the custom drawables.
     */
    fun syncAdaptiveLauncherIcons(projectDir: File) {
        val resDir = File(projectDir, "app/src/main/res")
        if (!resDir.isDirectory) return

        val customForeground = File(resDir, "drawable/ic_launcher_foreground.xml")
        val customBackground = File(resDir, "drawable/ic_launcher_background.xml")
        if (!customForeground.isFile && !customBackground.isFile) return

        // Remove template drawable-v24 override that would otherwise shadow res/drawable/ on Android 7+
        if (customForeground.isFile) {
            val legacyV24Foreground = File(resDir, "drawable-v24/ic_launcher_foreground.xml")
            if (legacyV24Foreground.isFile) {
                runCatching { legacyV24Foreground.delete() }
            }
        }
        if (customBackground.isFile) {
            val legacyV24Background = File(resDir, "drawable-v24/ic_launcher_background.xml")
            if (legacyV24Background.isFile) {
                runCatching { legacyV24Background.delete() }
            }
        }

        // If the AI wrote drawable/ic_launcher_foreground.xml (or background) without writing
        // mipmap-anydpi-v26/ic_launcher*.xml, auto-generate/update the adaptive-icon wrappers.
        val bgRef = if (customBackground.isFile) "@drawable/ic_launcher_background" else "@color/ic_launcher_background"
        val fgRef = "@drawable/ic_launcher_foreground"
        val adaptiveXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
                <background android:drawable="$bgRef" />
                <foreground android:drawable="$fgRef" />
            </adaptive-icon>
        """.trimIndent() + "\n"

        val anyDpiDir = File(resDir, "mipmap-anydpi-v26")
        if (customForeground.isFile) {
            anyDpiDir.mkdirs()
            val icLauncher = File(anyDpiDir, "ic_launcher.xml")
            val icLauncherRound = File(anyDpiDir, "ic_launcher_round.xml")

            if (!icLauncher.isFile || (customBackground.isFile && icLauncher.readText().contains("@color/ic_launcher_background"))) {
                runCatching { icLauncher.writeText(adaptiveXml) }
            }
            if (!icLauncherRound.isFile || (customBackground.isFile && icLauncherRound.readText().contains("@color/ic_launcher_background"))) {
                runCatching { icLauncherRound.writeText(adaptiveXml) }
            }
        }
    }
}