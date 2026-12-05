package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

enum class HintKey(val id: String) {
    DEV_BRIDGE_FIX("dev_bridge_fix"),
    DEV_BRIDGE_CRASH("dev_bridge_crash"),
    BROWSER_HANDOFF("browser_handoff"),
    MULTI_BATCH("multi_batch"),
    MODIFY_VERSION("modify_version"),
    ERROR_BOX("error_box"),
    BUILD_FAILED_GUIDE("build_failed_guide")
}

/**
 * Clean, contextual guidance popups for complex steps.
 * Each hint can be muted individually with "Don't show again" and re-enabled in Advanced Settings.
 */
object AppCoderHintDialog {

    /**
     * Shows the hint dialog if the user hasn't muted [key].
     * Returns true if the dialog was displayed, or false if it was skipped because the user muted it.
     */
    fun showIfEnabled(
        context: Context,
        settings: AppCoderSettingsStore,
        key: HintKey,
        title: String,
        message: String,
        positiveButtonText: String = "Got it",
        onPositive: (() -> Unit)? = null
    ): Boolean {
        if (settings.isHintDismissed(key.id)) {
            return false
        }

        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(4))
        }

        val bodyView = TextView(context).apply {
            text = message
            textSize = 14f
            setLineSpacing(0f, 1.15f)
        }
        container.addView(bodyView)

        val muteCheckbox = CheckBox(context).apply {
            text = "Don't show this hint again (re-enable anytime in ⚙ Settings)"
            textSize = 12f
            setPadding(dp(4), dp(14), dp(4), dp(4))
        }
        container.addView(muteCheckbox)

        val scroll = ScrollView(context).apply { addView(container) }

        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(scroll)
            .setCancelable(false)
            .setPositiveButton(positiveButtonText) { dialog, _ ->
                if (muteCheckbox.isChecked) {
                    settings.setHintDismissed(key.id, true)
                }
                dialog.dismiss()
                onPositive?.invoke()
            }
            .show()

        return true
    }
}