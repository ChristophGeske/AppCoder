package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * First-launch onboarding dialog that explains Browser Subscription Mode vs. API Mode
 * and pre-selects sensible defaults (all customizable later in Advanced Settings).
 */
object AiOnboardingDialog {

    private const val ID_MODE_BROWSER = 5001
    private const val ID_MODE_API = 5002
    private const val ID_PROVIDER_BASE = 6000

    fun showIfNeeded(
        context: Context,
        settings: AppCoderSettingsStore,
        onApplied: () -> Unit
    ) {
        if (!settings.onboardingCompleted) {
            show(context, settings, isFirstLaunch = true, onApplied = onApplied)
        }
    }

    fun show(
        context: Context,
        settings: AppCoderSettingsStore,
        isFirstLaunch: Boolean = false,
        onApplied: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }

        val intro = TextView(context).apply {
            text = "How do you want AppCoder to generate your apps? Your choice pre-selects the best defaults—you can customize everything anytime in Advanced Settings."
            textSize = 14f
        }
        root.addView(intro)

        val modeGroup = RadioGroup(context).apply {
            setPadding(0, dp(12), 0, dp(4))
        }

        val rbBrowser = RadioButton(context).apply {
            id = ID_MODE_BROWSER
            text = "Browser Subscription (Best Results / No API Billing)\n" +
                    "• Use your existing Gemini, Google AI Studio, ChatGPT, or Claude subscription in the phone browser.\n" +
                    "• Stronger frontier & thinking models with no extra API cost.\n" +
                    "• Trade-off: manual copy-paste into AppCoder, and browser models may occasionally mess up JSON formatting."
            textSize = 13f
            setPadding(dp(6), dp(8), dp(4), dp(10))
            isChecked = settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION
        }

        val rbApi = RadioButton(context).apply {
            id = ID_MODE_API
            text = "API Mode (Automated / Less Copy-Paste)\n" +
                    "• Connect directly via API keys.\n" +
                    "• Free API tiers are available (usually less powerful models), or pay-as-you-go stronger models (more expensive).\n" +
                    "• Trade-off: higher cost for top models, but automated workflow, less manual work, and higher format reliability."
            textSize = 13f
            setPadding(dp(6), dp(8), dp(4), dp(8))
            isChecked = settings.executionMode == ExecutionMode.API
        }

        modeGroup.addView(rbBrowser)
        modeGroup.addView(rbApi)
        root.addView(modeGroup)

        // Browser subscription sub-options
        val browserSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), 0, dp(4))
        }
        val browserTitle = TextView(context).apply {
            text = "Which browser subscription do you want to start with?"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        }
        browserSection.addView(browserTitle)

        val providerGroup = RadioGroup(context)
        BrowserProvider.entries.forEachIndexed { idx, provider ->
            providerGroup.addView(RadioButton(context).apply {
                id = ID_PROVIDER_BASE + idx
                text = provider.displayName
                textSize = 13f
                isChecked = provider == settings.browserProvider
            })
        }
        browserSection.addView(providerGroup)
        root.addView(browserSection)

        // API mode sub-option
        val apiSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), 0, dp(4))
        }
        val cbFreeApiOnly = CheckBox(context).apply {
            text = "Start with Free API providers & models only (Google / Groq)"
            textSize = 13f
            isChecked = settings.freeProvidersOnly
        }
        apiSection.addView(cbFreeApiOnly)
        root.addView(apiSection)

        fun syncVisibility(checkedModeId: Int) {
            val isBrowser = checkedModeId != ID_MODE_API
            browserSection.visibility = if (isBrowser) View.VISIBLE else View.GONE
            apiSection.visibility = if (isBrowser) View.GONE else View.VISIBLE
        }
        syncVisibility(modeGroup.checkedRadioButtonId)

        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            syncVisibility(checkedId)
        }

        val scroll = ScrollView(context).apply {
            addView(root)
        }

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle("Welcome to AppCoder Setup")
            .setView(scroll)
            .setCancelable(!isFirstLaunch)
            .setPositiveButton("Apply & Continue") { _, _ ->
                val chosenMode = if (modeGroup.checkedRadioButtonId == ID_MODE_API) {
                    ExecutionMode.API
                } else {
                    ExecutionMode.BROWSER_SUBSCRIPTION
                }
                val chosenProviderIdx = (providerGroup.checkedRadioButtonId - ID_PROVIDER_BASE)
                    .coerceIn(0, BrowserProvider.entries.lastIndex)
                settings.applyOnboardingChoice(
                    mode = chosenMode,
                    preferredBrowser = BrowserProvider.entries[chosenProviderIdx],
                    preferFreeApiOnly = cbFreeApiOnly.isChecked
                )
                onApplied()
            }

        if (!isFirstLaunch) {
            builder.setNegativeButton(android.R.string.cancel, null)
        }

        builder.show()
    }
}